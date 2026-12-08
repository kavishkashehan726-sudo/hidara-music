package com.nimaa.hidara

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.nimaa.hidara.data.Library
import com.nimaa.hidara.data.Settings
import com.nimaa.hidara.data.account.AccountStore
import com.nimaa.hidara.data.account.YtmSync
import com.nimaa.hidara.data.download.Downloads
import com.nimaa.hidara.data.db.HidaraDb
import com.nimaa.hidara.data.innertube.InnerTube
import com.nimaa.hidara.data.innertube.YouTubeMusic
import com.nimaa.hidara.data.local.DeviceMusic
import com.nimaa.hidara.data.mix.Mixes
import com.nimaa.hidara.data.lyrics.LyricsRepository
import com.nimaa.hidara.data.stream.DebugBotCheck
import com.nimaa.hidara.data.stream.StreamResolver
import com.nimaa.hidara.data.update.Updater
import com.nimaa.hidara.player.HidaraDataSourceFactory
import com.nimaa.hidara.player.PlayerConnection
import com.nimaa.hidara.player.QueueStore
import com.nimaa.hidara.player.SavedQueue
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

@OptIn(kotlinx.coroutines.FlowPreview::class)
class HidaraApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        com.nimaa.hidara.data.stream.NewPipeDownloader.playerDir = File(cacheDir, "player")
        graph = AppGraph(this)
        // Ready for the first song before one is pressed, without slowing the launch
        graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(1_500)
            graph.streams.warmUp(graph.unmetered())
        }
        // Liked songs saved on Wi-Fi by themselves, when asked for
        graph.scope.launch {
            combine(
                graph.settings.prefs.map { it.autoDownloadLiked }.distinctUntilChanged(),
                graph.library.liked,
                graph.downloads.all,
            ) { on, liked, entries -> Triple(on, liked, entries) }
                .debounce(3_000)
                .collectLatest { (on, liked, entries) -> runCatching { graph.downloads.syncLiked(on, liked, entries) } }
        }
        // Back in front: catch up with the account (at most every few minutes)
        graph.scope.launch { visible.collect { if (it) { graph.sync.resumed(); graph.handoff.check(graph.player.isPlaying.value) } } }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) { _visible.value = ++started > 0 }
            override fun onActivityStopped(activity: Activity) { _visible.value = --started > 0 }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        private val _visible = MutableStateFlow(false)

        /** True while a hidara screen is on show (the person is using the app). */
        val visible: StateFlow<Boolean> = _visible
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(com.nimaa.hidara.ui.image.YouTubeThumbnails())
            add(OkHttpNetworkFetcherFactory(callFactory = { graph.http }))
        }
        .diskCache { DiskCache.Builder().directory(File(cacheDir, "images")).maxSizeBytes(200L * 1024 * 1024).build() }
        .crossfade(true)
        .build()
}

val Context.graph: AppGraph get() = (applicationContext as HidaraApp).graph

/** The app's long-lived parts, made once and shared by the screens and the playback service. */
@UnstableApi
class AppGraph(private val app: Application) {
    val scope = MainScope()

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .dns(com.nimaa.hidara.data.stream.SameFamilyDns)
        .build()

    /**
     * Song bytes get their own connections, so a stalled download never holds up a page loading,
     * and a request that hangs on a weak link or a tunnel gives up and is asked again.
     */
    private val mediaHttp: OkHttpClient = http.newBuilder()
        .connectionPool(okhttp3.ConnectionPool())
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Asking YouTube for a song's address: never longer than this, so a dead tunnel fails fast. */
    private val resolverHttp: OkHttpClient = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()

    val settings = Settings(app, scope)
    val db = HidaraDb.open(app)
    val library = Library(db)
    val cloudApi = com.nimaa.hidara.data.cloud.CloudApi(http)
    val cloud = com.nimaa.hidara.data.cloud.CloudAccount(app, cloudApi)
    val sync = com.nimaa.hidara.data.cloud.CloudSync(scope, cloud, cloudApi, db).also { sync -> library.onChange = sync::poke }
    val handoff = com.nimaa.hidara.data.cloud.Handoff(app, scope, cloud, cloudApi)
    val scrobbler = com.nimaa.hidara.data.scrobble.Scrobbler(app, scope, http)
    val account = AccountStore(app)
    val innerTube = InnerTube(http, auth = { account.current }, onCookies = account::refresh)
    val music = YouTubeMusic(innerTube)
    val bestParts = com.nimaa.hidara.data.innertube.BestParts(innerTube)
    val lyricsTranslator = com.nimaa.hidara.data.lyrics.LyricsTranslator(http)
    /** Proof for YouTube that a real browser is asking, for connections it walls off (VPNs). */
    private val poTokens by lazy { com.nimaa.hidara.data.stream.potoken.PoTokens(app, resolverHttp) }
    val streams = StreamResolver(
        if (BuildConfig.DEBUG) DebugBotCheck.wrap(app, resolverHttp) else resolverHttp,
        quality = { if (onWifi()) settings.prefs.value.qualityWifi else settings.prefs.value.qualityMobile },
        downloadQuality = { settings.prefs.value.downloadQuality },
        auth = { account.current },
        onVpn = { onVpn() },
        songInfo = { id ->
            kotlinx.coroutines.runBlocking { db.songs().get(id) }?.let { it.title to it.artistNames.replace("\u001F", " ") }
        },
        poTokens = { id, visitor -> poTokens.forSong(id, visitor) },
    ).also { if (BuildConfig.DEBUG) DebugBotCheck.attach(app, it) }

    init {
        // A VPN switched on or off, or another network: what YouTube blocked before may play now
        runCatching {
            app.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    private var lastVpn: Boolean? = null
                    override fun onAvailable(network: android.net.Network) = streams.connectionChanged()
                    override fun onCapabilitiesChanged(network: android.net.Network, caps: NetworkCapabilities) {
                        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        if (lastVpn != null && lastVpn != vpn) streams.connectionChanged()
                        lastVpn = vpn
                    }
                },
            )
        }
    }
    val lyrics = LyricsRepository(http, music, db.lyrics())
    val motion = com.nimaa.hidara.data.motion.MotionCovers(http)
    val spotify = com.nimaa.hidara.data.spotify.SpotifyImport(http, music)
    val spotifyAccount = com.nimaa.hidara.data.spotify.SpotifyAccount(app, http)
    val device = DeviceMusic(app)
    val downloads = Downloads(app, library)
    val ytm = YtmSync(scope, innerTube, music, account, library, settings)
    val player = PlayerConnection(app)
    /** The owner's switch (see AppHold): hidara can be turned off from the server. */
    val hold = com.nimaa.hidara.data.hold.AppHold(app, http, scope)
    val updater = Updater(app, http, settings, scope, onHold = hold::take)
    val mixes = Mixes(scope, music, db, settings)
    /** Friends, live presence, chat and the community. */
    val social = com.nimaa.hidara.data.social.Social(app, scope, cloud, cloudApi, player.current, player.isPlaying) {
        com.nimaa.hidara.ui.wrapped.wrappedShare(this)
    }.also { it.onHold = hold::take }

    init {
        // Switched off: the music stops and stays stopped
        scope.launch {
            kotlinx.coroutines.flow.combine(hold.active, player.isPlaying) { held, on -> held != null && on }
                .collect { stop -> if (stop) player.pause() }
        }
    }

    /** Streamed audio already heard, so replays and seeking back cost no data. */
    private val audioCache by lazy {
        val mb = settings.prefs.value.cacheMb.toLong()
        SimpleCache(File(app.cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(mb * 1024 * 1024), StandaloneDatabaseProvider(app))
    }

    val dataSources by lazy { HidaraDataSourceFactory(app, mediaHttp, audioCache, streams, downloads) }

    fun audioCacheBytes(): Long = runCatching { audioCache.cacheSpace }.getOrDefault(0)

    fun clearAudioCache() {
        runCatching { audioCache.keys.toList().forEach { audioCache.removeResource(it) } }
    }

    /** Whether the connection goes through a VPN. */
    fun onVpn(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** Wi-Fi quality applies on any connection that isn't metered. */
    fun unmetered(): Boolean = onWifi()

    private fun onWifi(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    suspend fun saveQueue(queue: SavedQueue) = settings.putRaw("queue", QueueStore.encode(queue))

    suspend fun savedQueue(): SavedQueue? = settings.getRaw("queue")?.let(QueueStore::decode)

    fun savedQueueBlocking(): SavedQueue? = runBlocking { savedQueue() }
}
