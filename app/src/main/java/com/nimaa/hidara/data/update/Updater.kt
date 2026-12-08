package com.nimaa.hidara.data.update

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nimaa.hidara.BuildConfig
import com.nimaa.hidara.HidaraApp
import com.nimaa.hidara.MainActivity
import com.nimaa.hidara.R
import com.nimaa.hidara.data.Settings
import com.nimaa.hidara.graph
import com.nimaa.hidara.player.PlaybackService
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** A published version, as the update feed (android.json) describes it. */
data class Release(
    val versionCode: Int,
    val versionName: String,
    val date: String,
    /** The APK's address: absolute, or relative to the feed it came from. */
    val apk: String,
    val size: Long,
    val sha256: String,
    val minSdk: Int,
    val notes: List<Change>,
    /** Published as a beta (the website and the app say so). */
    val beta: Boolean = false,
) {
    val label: String get() = versionLabel(versionName, beta)
}

/** "0.4.1 beta" for beta builds, "0.4.1" otherwise. */
fun versionLabel(name: String, beta: Boolean): String = if (beta) "$name beta" else name

/** This install's version, as people see it. */
val currentVersionLabel: String get() = versionLabel(BuildConfig.VERSION_NAME, BuildConfig.BETA)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data class Ready(val release: Release) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release?) : UpdateState
}

/**
 * Keeps the website APK up to date, like the desktop app's updater: the newest
 * version is checked on hidara's own update server (GitHub as the fallback), downloaded
 * on Wi-Fi, checked (size, SHA-256, and signed with the same key as this install), and
 * installed with Android's PackageInstaller.
 *
 * On Android 12 and later, once the person has allowed hidara to install apps, updates
 * install quietly while hidara is closed and nothing is playing. Otherwise hidara says
 * so in a notification and on Home, and Android asks before installing.
 *
 * App store builds (the play flavor) never update themselves: [enabled] is false.
 */
class Updater(
    private val app: Application,
    private val http: OkHttpClient,
    private val settings: Settings,
    private val scope: CoroutineScope,
    /** The owner's switch, which the feed carries (see AppHold) */
    private val onHold: (kotlinx.serialization.json.JsonElement?) -> Unit = {},
) {
    val enabled = BuildConfig.SELF_UPDATE && !BuildConfig.STAGING

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state

    private val store = app.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val _checkedAt = MutableStateFlow(store.getLong(CHECKED_AT, 0L).takeIf { it > 0 })

    /** When the feed was last read successfully. */
    val checkedAt: StateFlow<Long?> = _checkedAt

    private val lock = Mutex()
    private val folder get() = File(app.noBackupFilesDir, "update").apply { mkdirs() }

    private fun apkFile(release: Release) = File(folder, "hidara-${release.versionCode}.apk")

    private var started = false

    /** An update waiting for the person to allow hidara to install apps. */
    private var awaitingPermission: Release? = null

    /** Called when hidara opens; does its work once per process. */
    fun start() {
        if (!enabled || started) return
        started = true
        // Closed: every 15 minutes, the shortest Android allows (UPDATE replaces the old 12-hour one)
        val periodic = PeriodicWorkRequestBuilder<UpdateWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, periodic)
        // Open, or playing in the background: every 5 minutes, so a new version reaches people quickly
        scope.launch {
            settings.ready.first { it }
            while (true) {
                delay(CHECK_EVERY_MS)
                runCatching {
                    when {
                        HidaraApp.visible.value -> foreground()
                        PlaybackService.playing -> background()
                    }
                }
            }
        }
        // Opening hidara checks too, at most every few hours. Leaving it with an update
        // ready installs it a few quiet minutes later, as the desktop app does.
        scope.launch {
            restore()
            HidaraApp.visible.collect { visible ->
                if (visible) {
                    val last = _checkedAt.value ?: 0L
                    val found = _state.value
                    val waiting = awaitingPermission
                    when {
                        // Back from Android's "Install unknown apps" screen: carry on with the update
                        waiting != null -> {
                            awaitingPermission = null
                            if (app.packageManager.canRequestPackageInstalls()) install(waiting)
                        }
                        System.currentTimeMillis() - last > CHECK_EVERY_MS -> launch { foreground() }
                        found is UpdateState.Available && settings.prefs.value.autoUpdate && !metered() ->
                            launch { download(found.release) }
                    }
                } else if (_state.value is UpdateState.Ready && settings.prefs.value.autoUpdate) {
                    soon(3)
                }
            }
        }
    }

    /**
     * What the last check found, so a version found or downloaded earlier (by the
     * background check, or before hidara was closed) shows as soon as hidara opens.
     */
    private suspend fun restore() = lock.withLock {
        if (_state.value != UpdateState.Idle) return@withLock
        val text = store.getString(FEED, null) ?: return@withLock
        val release = runCatching { parse(text, store.getString(FEED_FROM, null) ?: FEEDS.first()) }.getOrNull()
        if (release == null || release.versionCode <= BuildConfig.VERSION_CODE) return@withLock
        _state.value = if (verified(release)) UpdateState.Ready(release) else UpdateState.Available(release)
    }

    /** Runs [UpdateWorker] once, [minutes] from now. */
    private fun soon(minutes: Long) {
        val work = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setInitialDelay(minutes, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK_SOON, ExistingWorkPolicy.REPLACE, work)
    }

    /** The feeds, in the order they're tried. Debug builds can point at a test feed on the PC. */
    private fun feeds(): List<String> {
        val test = if (BuildConfig.DEBUG) File(app.filesDir, "debug-update-feed").takeIf { it.exists() }?.readText()?.trim() else null
        return test?.ifBlank { null }?.let(::listOf) ?: FEEDS
    }

    /**
     * Reads the feed. Returns the newer version when there is one, null when this is the
     * newest (or none is published yet). Throws when no feed could be reached.
     */
    private suspend fun fetch(): Release? = withContext(Dispatchers.IO) {
        var problem: Exception? = null
        var nothingPublished = false
        for (feed in feeds()) {
            try {
                val request = Request.Builder().url(feed).header("Cache-Control", "no-cache").build()
                val text = http.newCall(request).execute().use { response ->
                    if (response.code == 404) {
                        nothingPublished = true
                        null
                    } else {
                        if (!response.isSuccessful) throw IOException("${response.code} from $feed")
                        response.body.string()
                    }
                } ?: continue
                runCatching { (Json.parseToJsonElement(text) as JsonObject)["hold"] }.getOrNull()?.let(onHold)
                val release = parse(text, feed)
                _checkedAt.value = System.currentTimeMillis().also {
                    store.edit {
                        putLong(CHECKED_AT, it)
                        putString(FEED, text)
                        putString(FEED_FROM, feed)
                    }
                }
                return@withContext release.takeIf {
                    it.versionCode > BuildConfig.VERSION_CODE && it.minSdk <= Build.VERSION.SDK_INT
                }
            } catch (e: Exception) {
                Log.w(TAG, "update feed $feed: $e")
                problem = e
            }
        }
        if (nothingPublished) {
            _checkedAt.value = System.currentTimeMillis().also { store.edit { putLong(CHECKED_AT, it) } }
            return@withContext null
        }
        throw problem ?: IOException("No update feed")
    }

    /** "Check for updates": reads the feed and says what it found. */
    suspend fun check(): Release? = lock.withLock { checkLocked() }

    private suspend fun checkLocked(): Release? {
        if (!enabled) return null
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return current()
        _state.value = UpdateState.Checking
        return try {
            val release = fetch()
            _state.value = when {
                release == null -> UpdateState.UpToDate.also {
                    clearOld(keep = null)
                    store.edit {
                        remove(FEED)
                        remove(FEED_FROM)
                    }
                }
                verified(release) -> UpdateState.Ready(release)
                else -> UpdateState.Available(release)
            }
            release
        } catch (e: Exception) {
            _state.value = UpdateState.Failed(app.getString(R.string.update_offline), null)
            null
        }
    }

    private fun current(): Release? = when (val s = _state.value) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.Ready -> s.release
        is UpdateState.Installing -> s.release
        is UpdateState.Failed -> s.release
        else -> null
    }

    /** Opening hidara: check, and fetch the new version on Wi-Fi so it's ready to install. */
    private suspend fun foreground() {
        val release = check() ?: return
        if (settings.prefs.value.autoUpdate && !metered() && _state.value is UpdateState.Available) download(release)
    }

    /** The background check (every 12 hours, and after leaving the app with an update ready). */
    suspend fun background() {
        if (!enabled) return
        settings.ready.first { it }
        val release = check() ?: return
        val auto = settings.prefs.value.autoUpdate
        if (_state.value is UpdateState.Available) {
            if (!auto || metered()) return notify(release, ready = false)
            if (!download(release)) return
        }
        if (_state.value !is UpdateState.Ready) return
        if (auto && canInstallQuietly() && !HidaraApp.visible.value && !PlaybackService.playing) {
            install(release, quiet = true)
        } else {
            notify(release, ready = true)
        }
    }

    /** Downloads [release] (resuming a part already fetched) and checks it. True when it's ready to install. */
    suspend fun download(release: Release): Boolean = lock.withLock {
        if (verified(release)) {
            _state.value = UpdateState.Ready(release)
            return@withLock true
        }
        _state.value = UpdateState.Downloading(release, 0f)
        try {
            withContext(Dispatchers.IO) {
                clearOld(keep = release)
                val part = File(folder, "hidara-${release.versionCode}.apk.part")
                var done = part.takeIf { it.exists() }?.length() ?: 0L
                if (done >= release.size) {
                    part.delete()
                    done = 0
                }
                val request = Request.Builder().url(release.apk)
                    .apply { if (done > 0) header("Range", "bytes=$done-") }
                    .build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("${response.code}")
                    if (response.code != 206) done = 0
                    RandomAccessFile(part, "rw").use { file ->
                        file.setLength(done)
                        file.seek(done)
                        val buffer = ByteArray(64 * 1024)
                        response.body.byteStream().use { input ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                file.write(buffer, 0, read)
                                done += read
                                _state.value = UpdateState.Downloading(release, (done.toFloat() / release.size).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                val problem = inspect(part, release)
                if (problem != null) {
                    part.delete()
                    throw SecurityException(problem)
                }
                if (!part.renameTo(apkFile(release))) throw IOException("rename")
            }
            _state.value = UpdateState.Ready(release)
            true
        } catch (e: SecurityException) {
            _state.value = UpdateState.Failed(e.message ?: app.getString(R.string.update_bad_file), release)
            false
        } catch (e: Exception) {
            _state.value = UpdateState.Failed(app.getString(R.string.update_download_failed), release)
            false
        }
    }

    /** True when the downloaded file for [release] is there and checks out. */
    private suspend fun verified(release: Release): Boolean = withContext(Dispatchers.IO) {
        val file = apkFile(release)
        file.exists() && (inspect(file, release) == null || run { file.delete(); false })
    }

    /** Null when [file] is exactly [release] and signed like this install; otherwise what's wrong, for the person. */
    private fun inspect(file: File, release: Release): String? {
        if (file.length() != release.size) return app.getString(R.string.update_bad_file)
        if (!sha256(file).equals(release.sha256, ignoreCase = true)) return app.getString(R.string.update_bad_file)
        val pm = app.packageManager
        val archive = archiveInfo(pm, file) ?: return app.getString(R.string.update_bad_file)
        if (archive.packageName != app.packageName) return app.getString(R.string.update_bad_file)
        if (versionCode(archive) != release.versionCode.toLong()) return app.getString(R.string.update_bad_file)
        val ours = signers(installedInfo(pm))
        // Android refuses an update signed with another key anyway; saying so here is clearer
        if (ours.isEmpty() || signers(archive).none { it in ours }) return app.getString(R.string.update_wrong_key)
        return null
    }

    /** Hands the downloaded version to Android to install. hidara closes while it's replaced. */
    fun install(release: Release, quiet: Boolean = false) {
        val file = apkFile(release)
        if (!file.exists()) {
            _state.value = UpdateState.Available(release)
            return
        }
        // The first update: open Android's "Install unknown apps" switch for hidara here, and
        // install when the person comes back. Left to the installer, newer Android drops the
        // update after the switch is turned on and it has to be started again.
        if (!quiet && !app.packageManager.canRequestPackageInstalls()) {
            val allow = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:${app.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { app.startActivity(allow) }.isSuccess) {
                awaitingPermission = release
                return
            }
        }
        _state.value = UpdateState.Installing(release)
        store.edit {
            putInt(INSTALLING, release.versionCode)
            // Reopen hidara afterwards when the person started the update themselves
            putLong(REOPEN_UNTIL, if (quiet) 0L else System.currentTimeMillis() + 5 * 60_000)
        }
        scope.launch(Dispatchers.IO) {
            try {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                    setSize(file.length())
                    setInstallReason(PackageManager.INSTALL_REASON_USER)
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    file.inputStream().use { input ->
                        session.openWrite("hidara.apk", 0, file.length()).use { output ->
                            input.copyTo(output)
                            session.fsync(output)
                        }
                    }
                    val result = Intent(app, InstallResultReceiver::class.java).putExtra(InstallResultReceiver.VERSION, release.versionCode)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    session.commit(PendingIntent.getBroadcast(app, id, result, flags).intentSender)
                }
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(app.getString(R.string.update_install_failed), release)
            }
        }
    }

    /** Android needs the person to confirm (the first update, or before Android 12). */
    internal fun confirm(context: Context, confirm: Intent?, sessionId: Int) {
        val release = current()
        if (confirm != null && HidaraApp.visible.value) {
            runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { _state.value = UpdateState.Failed(app.getString(R.string.update_install_failed), release) }
            return
        }
        // Not now: hidara isn't open. Say it's ready; a tap installs it.
        runCatching { app.packageManager.packageInstaller.abandonSession(sessionId) }
        if (release != null) {
            _state.value = UpdateState.Ready(release)
            notify(release, ready = true)
        }
    }

    /** The person said no in Android's dialog, or Android couldn't install it. */
    internal fun notInstalled(cancelled: Boolean, message: String?) {
        val release = current() ?: return
        store.edit {
            remove(INSTALLING)
            remove(REOPEN_UNTIL)
        }
        _state.value = if (cancelled) {
            UpdateState.Ready(release)
        } else {
            UpdateState.Failed(message?.let { app.getString(R.string.update_install_failed_why, it) } ?: app.getString(R.string.update_install_failed), release)
        }
    }

    /** The update is now installed: this runs in the new version. */
    internal fun updated(context: Context) {
        folder.deleteRecursively()
        val reopen = store.getLong(REOPEN_UNTIL, 0L) > System.currentTimeMillis()
        store.edit {
            remove(INSTALLING)
            remove(REOPEN_UNTIL)
        }
        if (reopen) {
            // Android lets an app reopen itself after its own update only sometimes; the notification covers the rest
            runCatching {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        post(
            context, NOTE_UPDATED,
            context.getString(R.string.update_done_title, currentVersionLabel),
            context.getString(R.string.update_done_body),
            Intent(context, MainActivity::class.java),
        )
    }

    private fun notify(release: Release, ready: Boolean) {
        val key = "${release.versionCode}:$ready"
        if (store.getString(NOTIFIED, null) == key) return
        store.edit { putString(NOTIFIED, key) }
        post(
            app, NOTE_AVAILABLE,
            app.getString(if (ready) R.string.update_ready_title else R.string.update_available_title, release.label),
            release.notes.firstOrNull()?.title ?: app.getString(R.string.update_available_body),
            Intent(app, MainActivity::class.java).putExtra(MainActivity.OPEN_UPDATE, true),
        )
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, title: String, text: String, open: Intent) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val tap = PendingIntent.getActivity(
            context, id, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hidara)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(id, notification) }
    }

    /** Tapping the notification: install now, or show what's there. */
    fun openedFromNotification() {
        NotificationManagerCompat.from(app).cancel(NOTE_AVAILABLE)
        when (val s = _state.value) {
            is UpdateState.Ready -> install(s.release)
            is UpdateState.Available -> scope.launch { if (download(s.release)) install(s.release) }
            else -> scope.launch { check()?.let { if (download(it)) install(it) } }
        }
    }

    /** Notes for the versions installed since the person last looked (What's new). */
    fun unseen(): List<Notes> {
        val last = store.getString(LAST_SEEN, null)
        if (last == BuildConfig.VERSION_NAME) return emptyList()
        return Changelog.unseen(Changelog.load(app), last, BuildConfig.VERSION_NAME)
    }

    fun markSeen() = store.edit { putString(LAST_SEEN, BuildConfig.VERSION_NAME) }

    /** Whether Android will install an update without asking (Android 12+, install permission given). */
    fun canInstallQuietly(): Boolean = Build.VERSION.SDK_INT >= 31 && app.packageManager.canRequestPackageInstalls()

    private fun clearOld(keep: Release?) {
        folder.listFiles()?.forEach { file ->
            if (keep == null || !file.name.startsWith("hidara-${keep.versionCode}.")) file.delete()
        }
    }

    private fun metered(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    companion object {
        /** hidara's update server first, then GitHub. */
        val FEEDS = listOf(
            "https://hidara-updates.drv0id.workers.dev/android.json",
            "https://github.com/FlinnZee/hidara-android/releases/latest/download/android.json",
        )
        private const val CHECK_EVERY_MS = 5 * 60_000L
        private const val WORK_PERIODIC = "update-check"
        private const val WORK_SOON = "update-soon"
        private const val CHECKED_AT = "checked_at"
        private const val NOTIFIED = "notified"
        private const val INSTALLING = "installing"
        private const val REOPEN_UNTIL = "reopen_until"
        private const val LAST_SEEN = "last_seen_version"
        private const val FEED = "feed"
        private const val FEED_FROM = "feed_from"
        const val CHANNEL = "updates"
        private const val TAG = "hidara-update"
        private const val NOTE_AVAILABLE = 7001
        private const val NOTE_UPDATED = 7002

        /** Reads the feed; [from] is the feed's own address, which a relative APK path is resolved against. */
        fun parse(text: String, from: String): Release {
            val o = Json.parseToJsonElement(text) as JsonObject
            fun s(key: String) = o[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            val apk = s("apk") ?: throw IOException("no apk")
            return Release(
                versionCode = s("versionCode")?.toIntOrNull() ?: throw IOException("no versionCode"),
                versionName = s("versionName") ?: throw IOException("no versionName"),
                date = s("date").orEmpty(),
                apk = java.net.URI(from).resolve(apk).toString(),
                size = s("size")?.toLongOrNull() ?: throw IOException("no size"),
                sha256 = s("sha256") ?: throw IOException("no sha256"),
                minSdk = s("minSdk")?.toIntOrNull() ?: 1,
                notes = Changelog.changes(o["notes"]),
                beta = s("beta") == "true",
            )
        }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        @Suppress("DEPRECATION")
        private fun archiveInfo(pm: PackageManager, file: File): PackageInfo? {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            return pm.getPackageArchiveInfo(file.path, flags)
        }

        @Suppress("DEPRECATION")
        private fun installedInfo(pm: PackageManager): PackageInfo? = runCatching {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            pm.getPackageInfo(BuildConfig.APPLICATION_ID, flags)
        }.getOrNull()

        @Suppress("DEPRECATION")
        private fun versionCode(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

        /** SHA-256 of each certificate the package is signed with (its rotation history included). */
        @Suppress("DEPRECATION")
        private fun signers(info: PackageInfo?): Set<String> {
            info ?: return emptySet()
            val certs = if (Build.VERSION.SDK_INT >= 28) {
                val signing = info.signingInfo ?: return emptySet()
                if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
            } else {
                info.signatures
            }
            return certs.orEmpty().map { cert ->
                MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
            }.toSet()
        }
    }
}

/** The background check: see [Updater.background]. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.graph.updater.background()
        return Result.success()
    }
}
