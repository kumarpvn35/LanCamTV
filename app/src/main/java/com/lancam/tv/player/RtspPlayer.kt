package com.lancam.tv.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.concurrent.Executors

/**
 * Streams are played with LibVLC rather than ExoPlayer: Hikvision DVRs leave the `a=fmtp` line out of the
 * SDP for H.265, which ExoPlayer's RTSP client rejects ("missing attribute fmtp"). VLC reads the codec
 * parameters from the stream itself.
 */
object PlayState {
    const val IDLE = 1
    const val BUFFERING = 2
    const val READY = 3
    const val ENDED = 4
}

private object Vlc {
    @Volatile private var instance: LibVLC? = null

    fun get(ctx: Context): LibVLC = instance ?: synchronized(this) {
        instance ?: LibVLC(
            ctx.applicationContext,
            arrayListOf(
                "--rtsp-tcp",
                // Hikvision HD key frames can be larger than live555's default buffer.
                "--rtsp-frame-buffer-size=2000000",
                "--no-sub-autodetect-file",
                "--no-stats",
                "--no-osd",
            ),
        ).also { instance = it }
    }

    /** Stopping an RTSP session can block on the network, so players are released off the main thread. */
    val releaser = Executors.newSingleThreadExecutor()
}

class PlayerHandle(ctx: Context, private val url: String, private val live: Boolean, private val muted: Boolean) {
    private val libVlc = Vlc.get(ctx)
    private val mp = MediaPlayer(libVlc)
    private val main = Handler(Looper.getMainLooper())
    private var released = false
    private var attached: VLCVideoLayout? = null

    var state by mutableIntStateOf(PlayState.IDLE)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    /** What the user asked for: false after they pause. */
    var wantPlaying by mutableStateOf(true)
        private set
    /**
     * Milliseconds played since the start of this stream. VLC's own clock stays at 0 for the DVR's
     * playback streams, so this counts wall-clock time spent in the Playing state instead.
     */
    val positionMs: Long get() = playedMs + (playingSince?.let { SystemClock.elapsedRealtime() - it } ?: 0L)
    private var playedMs = 0L
    private var playingSince: Long? = null

    private fun markPlaying() { if (playingSince == null) playingSince = SystemClock.elapsedRealtime() }
    private fun markStopped() {
        playingSince?.let { playedMs += SystemClock.elapsedRealtime() - it }
        playingSince = null
    }

    private val connectTimeout = Runnable {
        if (!released && state != PlayState.READY && error == null) {
            fail("Can't connect to the DVR's RTSP port (no answer)")
        }
    }

    init {
        mp.setEventListener { ev ->
            if (released) return@setEventListener
            when (ev.type) {
                MediaPlayer.Event.Opening -> if (state != PlayState.READY) state = PlayState.BUFFERING
                MediaPlayer.Event.Playing -> {
                    state = PlayState.READY; error = null; playing = true
                    markPlaying()
                    main.removeCallbacks(connectTimeout)
                }
                MediaPlayer.Event.Paused -> { playing = false; markStopped() }
                MediaPlayer.Event.EncounteredError ->
                    fail("The DVR refused the stream (check the password, or the camera is offline)")
                // Stopped only follows our own stop() (retry/release); a dropped stream ends with EndReached.
                MediaPlayer.Event.Stopped -> { playing = false; markStopped() }
                MediaPlayer.Event.EndReached -> {
                    playing = false
                    markStopped()
                    if (live) {
                        if (wantPlaying && error == null) fail("The stream stopped")
                    } else if (state == PlayState.READY) {
                        state = PlayState.ENDED
                    } else if (wantPlaying && error == null) {
                        fail("The DVR refused the stream (check the password, or the camera is offline)")
                    }
                }
            }
        }
    }

    private fun fail(msg: String) {
        error = msg
        playing = false
        markStopped()
        main.removeCallbacks(connectTimeout)
    }

    /**
     * The login is handed to VLC as options, not inside the rtsp:// address: VLC writes the address
     * it opens to the system log, and the password must not end up there.
     */
    private class Source(val uri: Uri, val user: String?, val pass: String?)

    private val source: Source = Uri.parse(url).let { u ->
        val info = u.userInfo // already percent-decoded
        if (info == null) Source(u, null, null) else {
            val authority = if (u.port > 0) "${u.host}:${u.port}" else u.host
            Source(u.buildUpon().encodedAuthority(authority).build(), info.substringBefore(':'), info.substringAfter(':', ""))
        }
    }

    // Last in the class: every property above must be set before the first start().
    init { start() }

    private fun start() {
        val src = source
        val media = Media(libVlc, src.uri)
        src.user?.let { media.addOption(":rtsp-user=$it") }
        src.pass?.let { media.addOption(":rtsp-pwd=$it") }
        media.setHWDecoderEnabled(true, false)
        media.addOption(":network-caching=${if (live) 500 else 1500}")
        if (muted) media.addOption(":no-audio")
        mp.media = media
        media.release()
        playedMs = 0
        playingSince = null
        state = PlayState.BUFFERING
        main.removeCallbacks(connectTimeout)
        main.postDelayed(connectTimeout, 15_000)
        mp.play()
    }

    fun attachTo(layout: VLCVideoLayout) {
        if (released || attached === layout) return
        // A layout can be reused by the next player (camera switch): take it from the previous one first.
        (layout.tag as? PlayerHandle)?.takeIf { it !== this }?.detach()
        detach()
        mp.attachViews(layout, null, false, false)
        // The DVR sends 960x1080 "1080P Lite" (half-width pixels) and 352x288 sub streams; like the
        // Hikvision app, stretch to the 16:9 screen or tile instead of letterboxing a narrow picture.
        mp.videoScale = MediaPlayer.ScaleType.SURFACE_FILL
        layout.tag = this
        attached = layout
    }

    fun detach() {
        val l = attached ?: return
        if (!released) mp.detachViews()
        if (l.tag === this) l.tag = null
        attached = null
    }

    fun release() {
        if (released) return
        detach()
        released = true
        main.removeCallbacks(connectTimeout)
        mp.setEventListener(null)
        Vlc.releaser.execute {
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
    }

    fun retry() {
        if (released) return
        error = null
        wantPlaying = true
        Vlc.releaser.execute {
            runCatching { mp.stop() }
            main.post { if (!released) start() }
        }
    }

    fun togglePause() {
        if (released) return
        if (wantPlaying) {
            wantPlaying = false
            mp.pause()
        } else {
            wantPlaying = true
            if (error != null || state == PlayState.ENDED) retry() else mp.play()
        }
    }
}

/** A player for [url] that lives as long as the url stays the same; null url means no player. */
@Composable
fun rememberRtspPlayerOrNull(url: String?, live: Boolean, muted: Boolean = false): PlayerHandle? {
    val ctx = LocalContext.current
    val handle = remember(url) { url?.let { PlayerHandle(ctx, it, live, muted) } }
    DisposableEffect(handle) {
        onDispose { handle?.release() }
    }
    if (live && handle != null) {
        // Live view reconnects by itself after network or DVR hiccups.
        LaunchedEffect(handle) {
            snapshotFlow { handle.error }.collect { if (it != null) { delay(3000); handle.retry() } }
        }
    }
    return handle
}

@Composable
fun rememberRtspPlayer(url: String, live: Boolean, muted: Boolean = false): PlayerHandle =
    rememberRtspPlayerOrNull(url, live, muted)!!

@Composable
fun PlayerSurface(handle: PlayerHandle?, modifier: Modifier = Modifier, showStatus: Boolean = true, idleText: String = "") {
    Box(modifier.background(Color.Black)) {
        if (handle != null) {
            AndroidView(
                factory = { c ->
                    VLCVideoLayout(c).apply {
                        isFocusable = false
                        isFocusableInTouchMode = false
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                },
                update = { handle.attachTo(it) },
                onRelease = { (it.tag as? PlayerHandle)?.detach() },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (showStatus) {
            val msg = when {
                handle == null -> idleText
                handle.error != null -> handle.error!! + if (handle.wantPlaying) "\nRetrying…" else ""
                handle.state == PlayState.BUFFERING || handle.state == PlayState.IDLE -> "Connecting…"
                handle.state == PlayState.ENDED -> "End of recording"
                else -> ""
            }
            if (msg.isNotEmpty()) {
                Text(msg, color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}
