package ir.localcast.tv

import android.content.Context
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

object TvBackgroundAudio {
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

    private fun notifyUi() {
        mainHandler.post { onStateChanged?.invoke() }
    }

    private val endListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                if (!playNextTrack()) {
                    stopAndRelease()
                }
            } else if (playbackState == Player.STATE_IDLE) {
                stopAndRelease()
            }
        }
    }

    private fun playNextTrack(): Boolean {
        val p = player ?: return false
        val next = queueIndex + 1
        if (next !in queueUrls.indices) return false
        queueIndex = next
        currentTitle = queueTitles.getOrElse(next) { "موزیک" }
        return try {
            p.setMediaItem(MediaItem.fromUri(Uri.parse(queueUrls[next])))
            p.prepare()
            p.play()
            appContext?.let { TvAudioService.startOrUpdate(it, currentTitle) }
            notifyUi()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun handoff(
        context: Context,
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
        notifyUi()
    }

    fun isActive(): Boolean {
        val p = player ?: return false
        return try {
            p.playbackState != Player.STATE_ENDED &&
                p.playbackState != Player.STATE_IDLE &&
                (p.isPlaying || p.playWhenReady)
        } catch (_: Exception) {
            false
        }
    }

    fun getTitle(): String = currentTitle

    fun stopAndRelease() {
        val ctx = appContext
        val p = player
        player = null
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
