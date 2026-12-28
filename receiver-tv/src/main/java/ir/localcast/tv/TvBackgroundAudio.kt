package ir.localcast.tv

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference

object TvBackgroundAudio {
    private const val POLL_MS = 1200L
    private const val SEEK_STEP_MS = 10_000L

    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private var simpleCache: SimpleCache? = null
    private var cacheDir: File? = null
    private var tempSubFile: File? = null
    private var currentTitle: String = ""
    private var queueUrls: List<String> = emptyList()
    private var queueTitles: List<String> = emptyList()
    private var queueIndex: Int = -1
    private val mainHandler = Handler(Looper.getMainLooper())
    var onStateChanged: (() -> Unit)? = null

    /** Set by the home screen while it is visible, so a phone pick opens the full player. */
    var onPlayItem: ((String) -> Unit)? = null

    /** True while music is held here, playing or paused. */
    @Volatile
    var hasSession: Boolean = false
        private set

    @Volatile
    private var remoteGeneration = 0

    private fun notifyUi() {
        mainHandler.post { onStateChanged?.invoke() }
    }

    private val endListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                if (!playTrack(queueIndex + 1)) {
                    stopAndRelease()
                }
            } else if (playbackState == Player.STATE_IDLE) {
                stopAndRelease()
            }
        }
    }

    private fun playTrack(index: Int): Boolean {
        val p = player ?: return false
        if (index !in queueUrls.indices) return false
        queueIndex = index
        currentTitle = queueTitles.getOrElse(index) { "موزیک" }
        return try {
            p.setMediaItem(MediaItem.fromUri(Uri.parse(queueUrls[index])))
            p.prepare()
            p.play()
            appContext?.let { TvAudioService.startOrUpdate(it, currentTitle) }
            notifyUi()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun adjustVolume(direction: Int) {
        val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun execute(cmd: String) {
        val p = player ?: return
        when {
            cmd == "toggle" -> {
                if (p.playWhenReady) p.pause() else p.play()
                notifyUi()
            }
            cmd == "next" -> playTrack(queueIndex + 1)
            cmd == "prev" -> playTrack(queueIndex - 1)
            cmd == "seek_fwd" -> p.seekTo(p.currentPosition + SEEK_STEP_MS)
            cmd == "seek_back" -> p.seekTo((p.currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))
            cmd.startsWith("seek_to:") -> {
                val target = cmd.removePrefix("seek_to:").toLongOrNull()
                if (target != null) p.seekTo(target.coerceAtLeast(0L))
            }
            cmd.startsWith("play_item:") -> {
                val id = cmd.removePrefix("play_item:")
                val open = onPlayItem
                if (open != null) open(id)
                else playTrack(queueUrls.indexOfFirst { it.substringAfterLast("?id=") == id })
            }
            cmd == "vol:up" -> adjustVolume(AudioManager.ADJUST_RAISE)
            cmd == "vol:down" -> adjustVolume(AudioManager.ADJUST_LOWER)
            cmd == "mute:toggle" -> adjustVolume(AudioManager.ADJUST_TOGGLE_MUTE)
            cmd == "stop_exit" || cmd == "stop_bg" -> stopAndRelease()
        }
    }

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (TvIdentity.open(url) as HttpURLConnection).apply {
                connectTimeout = 2000
                readTimeout = 2000
            }
            if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    /** Takes phone commands and reports progress for as long as this session lives. */
    private fun startRemote(server: String) {
        val generation = ++remoteGeneration
        val status = AtomicReference<String>()
        Thread {
            while (generation == remoteGeneration) {
                val body = httpGet("http://$server/remote/poll")
                val cmd = try { body?.let { JSONObject(it).optString("cmd") } } catch (_: Exception) { null }
                mainHandler.post {
                    if (generation != remoteGeneration) return@post
                    if (!cmd.isNullOrBlank()) execute(cmd)
                    val p = player ?: return@post
                    val title = URLEncoder.encode(currentTitle, "UTF-8")
                    val pos = p.currentPosition.coerceAtLeast(0L)
                    val dur = p.duration.coerceAtLeast(0L)
                    val playing = if (p.isPlaying) 1 else 0
                    status.set("title=$title&pos=$pos&dur=$dur&playing=$playing&isAudio=1")
                }
                status.get()?.let { httpGet("http://$server/remote/status?$it") }
                try { Thread.sleep(POLL_MS) } catch (_: InterruptedException) { break }
            }
        }.start()
    }

    fun handoff(
        context: Context,
        server: String,
        p: ExoPlayer,
        eq: Equalizer?,
        cache: SimpleCache?,
        dir: File?,
        subFile: File?,
        title: String,
        audioUrls: List<String>,
        audioTitles: List<String>,
        startIndex: Int
    ) {
        stopAndRelease()
        appContext = context.applicationContext
        player = p
        equalizer = eq
        simpleCache = cache
        cacheDir = dir
        tempSubFile = subFile
        currentTitle = title
        queueUrls = audioUrls
        queueTitles = audioTitles
        queueIndex = startIndex
        try { p.addListener(endListener) } catch (_: Exception) {}
        TvAudioService.startOrUpdate(context.applicationContext, currentTitle)
        hasSession = true
        startRemote(server)
        notifyUi()
    }

    val currentId: String? get() = if (hasSession) queueUrls.getOrNull(queueIndex)?.substringAfterLast("?id=") else null
    val exo: ExoPlayer? get() = player
    fun toggle() = execute("toggle")

    fun getTitle(): String = currentTitle

    fun stopAndRelease() {
        val ctx = appContext
        val p = player
        player = null
        hasSession = false
        remoteGeneration++
        if (p != null) {
            try { p.removeListener(endListener) } catch (_: Exception) {}
            try { p.stop() } catch (_: Exception) {}
            try { p.release() } catch (_: Exception) {}
        }
        try { equalizer?.release() } catch (_: Exception) {}
        equalizer = null
        try { simpleCache?.release() } catch (_: Exception) {}
        simpleCache = null
        try { cacheDir?.deleteRecursively() } catch (_: Exception) {}
        cacheDir = null
        try { tempSubFile?.delete() } catch (_: Exception) {}
        tempSubFile = null
        queueUrls = emptyList()
        queueTitles = emptyList()
        queueIndex = -1
        currentTitle = ""
        ctx?.let { TvAudioService.stop(it) }
        appContext = null
        notifyUi()
    }
}
