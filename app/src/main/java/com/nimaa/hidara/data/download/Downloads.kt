package com.nimaa.hidara.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nimaa.hidara.R
import com.nimaa.hidara.data.Library
import com.nimaa.hidara.data.db.DownloadEntity
import com.nimaa.hidara.data.db.DownloadState
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Songs saved inside the app to play without a connection. Files stay in the
 * app's own storage (they're YouTube's audio, not files to share); playback
 * picks them up automatically wherever the song appears.
 */
class Downloads(private val context: Context, private val library: Library) {
    private val dao = library.db.downloads()
    val all = dao.all()
    val songs = dao.doneSongs().map { list -> list.map { it.toSong() } }

    fun observe(songId: String) = dao.observe(songId)

    /** The finished file for a song, if there is one. Blocking: for the player's loader thread. */
    fun fileFor(songId: String): File? = dao.donePathBlocking(songId)?.let(::File)?.takeIf { it.exists() }

    /**
     * Save [songs]. [smart] ones are the liked songs saved by themselves: they wait for Wi-Fi,
     * enough battery and free space, and go again if the song is unliked. Asking for one by
     * hand makes it an ordinary download (and starts it now if it was still waiting).
     */
    suspend fun add(songs: List<Song>, smart: Boolean = false) {
        for (song in songs.filterNot { it.isLocalFile }) {
            library.remember(song)
            val existing = dao.get(song.id)
            if (!smart) forgetSmart(song.id)
            if (existing?.state == DownloadState.Done || existing?.state == DownloadState.Running) continue
            // Picked by hand while a smart one still waits for Wi-Fi: start it now instead
            val policy = if (!smart && existing?.state == DownloadState.Queued) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
            dao.put(DownloadEntity(song.id, DownloadState.Queued, null, 0, 0, System.currentTimeMillis()))
            val work = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf(SONG to song.id))
                .apply {
                    if (smart) {
                        setConstraints(
                            Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.UNMETERED)
                                .setRequiresBatteryNotLow(true)
                                .setRequiresStorageNotLow(true)
                                .build(),
                        )
                    }
                }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("download-${song.id}", policy, work)
        }
    }

    private val smartPrefs = context.getSharedPreferences("smart_downloads", Context.MODE_PRIVATE)

    /** The songs saved because they're liked, not because someone asked. */
    private fun smartIds(): Set<String> = smartPrefs.getStringSet("ids", emptySet()).orEmpty().toSet()
    private fun saveSmart(ids: Set<String>) = smartPrefs.edit().putStringSet("ids", ids).apply()
    private fun forgetSmart(id: String) { if (id in smartIds()) saveSmart(smartIds() - id) }

    /**
     * Keep the liked songs downloaded: queue a few at a time (so a big library trickles in
     * rather than swamping YouTube), and let go of those that were unliked. Turning it off
     * stops what hasn't started; finished ones stay until removed.
     */
    suspend fun syncLiked(on: Boolean, liked: List<Song>, entries: List<DownloadEntity>) {
        val smart = smartIds()
        val likedIds = liked.mapTo(HashSet()) { it.id }
        val state = entries.associate { it.songId to it.state }
        val drop = smart.filter { id ->
            if (on) id !in likedIds else state[id] == DownloadState.Queued
        }
        drop.forEach { remove(it) }
        var kept = smart - drop.toSet()
        if (on) {
            val waiting = kept.count { state[it] == DownloadState.Queued || state[it] == DownloadState.Running }
            val fresh = liked.asSequence()
                .filter { !it.isLocalFile && it.id !in state }
                .take((SMART_AT_ONCE - waiting).coerceAtLeast(0))
                .toList()
            if (fresh.isNotEmpty()) {
                kept = kept + fresh.map { it.id }
                add(fresh, smart = true)
            }
        }
        saveSmart(kept)
    }

    suspend fun remove(songId: String) {
        forgetSmart(songId)
        WorkManager.getInstance(context).cancelUniqueWork("download-$songId")
        dao.get(songId)?.path?.let { File(it).delete() }
        File(folder(context), "$songId.webm.part").delete()
        File(folder(context), "$songId.m4a.part").delete()
        dao.delete(songId)
    }

    /** Space the finished downloads take, for Settings. */
    val bytes = dao.doneBytes()

    suspend fun removeAll() {
        dao.allIds().forEach { remove(it) }
        // Anything left behind by an interrupted download
        folder(context).listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val SONG = "song"
        /** Smart downloads queued at once; more follow as these finish. */
        private const val SMART_AT_ONCE = 8
        const val CHANNEL = "downloads"

        /**
         * The app's own private storage: not in MediaStore or shared Music,
         * invisible to other apps and file managers, not backed up
         * (allowBackup is off), and removed with the app.
         */
        fun folder(context: Context) = File(context.filesDir, "music").apply { mkdirs() }
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val graph = applicationContext.graph
        val dao = graph.library.db.downloads()
        val songId = inputData.getString(Downloads.SONG) ?: return@withContext Result.failure()
        val song = graph.library.db.songs().get(songId)?.toSong() ?: return@withContext Result.failure()
        runCatching { setForeground(foreground(song.title, 0)) }
        try {
            val stream = graph.streams.resolveForDownload(songId)
            val ext = if (stream.mimeType.contains("mp4")) "m4a" else "webm"
            val part = File(Downloads.folder(applicationContext), "$songId.$ext.part")
            val target = File(Downloads.folder(applicationContext), "$songId.$ext")
            var done = if (part.exists()) part.length() else 0L
            var total = 0L
            dao.put(DownloadEntity(songId, DownloadState.Running, null, done, 0, System.currentTimeMillis()))
            RandomAccessFile(part, "rw").use { file ->
                // YouTube throttles one long request; ranges of a few MB come at full speed
                while (true) {
                    if (isStopped) return@withContext Result.failure()
                    val end = done + CHUNK - 1
                    val request = Request.Builder().url(stream.url).header("Range", "bytes=$done-$end")
                        .apply { stream.headers.forEach { (k, v) -> header(k, v) } }
                        .build()
                    val read = graph.http.newCall(request).execute().use { response ->
                        if (response.code !in 200..299) throw IllegalStateException("YouTube answered ${response.code}")
                        total = response.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: response.body.contentLength()
                        file.seek(done)
                        val bytes = response.body.bytes()
                        file.write(bytes)
                        bytes.size.toLong()
                    }
                    done += read
                    dao.progress(songId, done, total, DownloadState.Running)
                    runCatching { setForeground(foreground(song.title, if (total > 0) (done * 100 / total).toInt() else 0)) }
                    if (read == 0L || (total > 0 && done >= total)) break
                }
            }
            part.renameTo(target)
            dao.put(DownloadEntity(songId, DownloadState.Done, target.path, done, total, System.currentTimeMillis()))
            Result.success()
        } catch (e: Exception) {
            dao.put(DownloadEntity(songId, DownloadState.Failed, null, 0, 0, System.currentTimeMillis(), e.message))
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun foreground(title: String, percent: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(Downloads.CHANNEL, applicationContext.getString(R.string.channel_downloads), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(applicationContext, Downloads.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hidara)
            .setContentTitle(applicationContext.getString(R.string.downloading, title))
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val id = 4000 + (id.hashCode() and 0xfff)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    companion object {
        private const val CHUNK = 4L * 1024 * 1024
    }
}
