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
 * Plays a motion photo's clip once, over the still image and under the text, then fades back to the still. The clips have
 * no sound. The player and its view exist only while a clip plays, to keep memory free. If anything goes wrong the
 * still image simply stays.
 */
class ClipPlayer(private val host: FrameLayout) {
    private var view: TextureView? = null
    private var player: MediaPlayer? = null

    fun play(file: File) {
        stop()
        if (!host.isAttachedToWindow) return
        val v = TextureView(host.context)
        view = v
        v.isOpaque = false
        v.alpha = 0.01f // nothing to see yet, but a fully invisible view never gets a surface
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
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && view === v) v.animate().alpha(1f).setDuration(FADE_IN_MS)
                false
            }
            p.setOnCompletionListener { if (view === v) v.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction { if (view === v) stop() } }
            p.setOnErrorListener { _, what, extra ->
                Log.w("ClipPlayer", "${file.name}: error $what, $extra")
                if (view === v) stop()
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            Log.w("ClipPlayer", "${file.name}: $e")
            stop()
        }
    }

    fun stop() {
        player?.release()
        player = null
        view?.let { it.animate().cancel(); host.removeView(it) }
        view = null
    }

    private companion object {
        const val FADE_IN_MS = 350L
        const val FADE_OUT_MS = 700L
    }
}
