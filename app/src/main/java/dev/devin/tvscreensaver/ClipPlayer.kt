package dev.devin.tvscreensaver

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import java.io.File
import java.io.FileInputStream

/**
 * Plays a motion photo's clip once, over the still image and under the text, then fades to the still. The clips have
 * no sound. The player and its view exist only while a clip plays, to keep memory free. If anything goes wrong the
 * still image simply stays.
 */
class ClipPlayer(private val host: FrameLayout) {
    private var view: TextureView? = null
    private var player: MediaPlayer? = null

    private var onShowing: (() -> Unit)? = null
    private var onFailed: (() -> Unit)? = null
    private val tooSlow = Runnable { fail() }

    var alpha: Float
        get() = view?.alpha ?: 0f
        set(value) { view?.alpha = value.coerceAtLeast(HIDDEN) }

    /**
     * Gets [file] playing, still unseen. [onShowing] is called once there's a picture, and the caller then fades it in
     * with [alpha]; [onFailed] if there's none in time, or it breaks off later.
     */
    fun play(file: File, onShowing: () -> Unit, onFailed: () -> Unit) {
        stop()
        this.onShowing = onShowing
        this.onFailed = onFailed
        if (!host.isAttachedToWindow) return fail()
        host.postDelayed(tooSlow, START_LIMIT_MS)
        val v = TextureView(host.context)
        view = v
        v.isOpaque = false
        v.alpha = HIDDEN
        v.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                if (view === v) open(file, v, Surface(surface))
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture) = true
        }
        host.addView(v, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun open(file: File, v: TextureView, surface: Surface) {
        val p = MediaPlayer()
        player = p
        try {
            FileInputStream(file).use { p.setDataSource(it.fd) }
            p.setSurface(surface)
            surface.release() // the player keeps its own hold on it
            p.setOnPreparedListener { it.start() }
            p.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && view === v) {
                    host.removeCallbacks(tooSlow)
                    this.onShowing?.invoke()
                    this.onShowing = null
                }
                false
            }
            p.setOnCompletionListener { if (view === v) v.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction { if (view === v) stop() } }
            p.setOnErrorListener { _, what, extra ->
                Log.w("ClipPlayer", "${file.name}: error $what, $extra")
                if (view === v) fail()
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            Log.w("ClipPlayer", "${file.name}: $e")
            fail()
        }
    }

    private fun fail() {
        val tell = onFailed
        stop()
        tell?.invoke()
    }

    fun stop() {
        host.removeCallbacks(tooSlow)
        onShowing = null
        onFailed = null
        player?.release()
        player = null
        view?.let { it.animate().cancel(); host.removeView(it) }
        view = null
    }

    private companion object {
        /** Not quite nothing: a fully invisible view never gets a surface to play on. */
        const val HIDDEN = 0.004f
        const val START_LIMIT_MS = 3_000L
        const val FADE_OUT_MS = 700L
    }
}
