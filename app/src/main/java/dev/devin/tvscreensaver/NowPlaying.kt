package dev.devin.tvscreensaver

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.service.notification.NotificationListenerService
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executor

/** What's playing on the TV, shown only while it plays. [art] is the screensaver's own small copy. */
class Track(val title: String, val artist: String?, val art: Bitmap?)

/** Exists only so the app can be granted notification-listener access, which media sessions require. */
class NowPlayingAccess : NotificationListenerService()

/**
 * Follows the TV's active media sessions (Spotify publishes one) and reports the playing track, or null.
 * Without notification-listener access it reports null and stays quiet: Now Playing never blocks the screensaver.
 *
 * Between two songs there's a moment with nothing playing, and a cover can arrive after its title. Both are waited out
 * for a second or two, so the screen goes from one finished track to the next.
 */
class NowPlaying(
    private val context: Context,
    private val main: Handler,
    private val background: Executor,
    /** Album art is cut to this many pixels square. */
    private val artSize: Int,
    private val onChange: (Track?) -> Unit,
) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val access = ComponentName(context, NowPlayingAccess::class.java)
    private var controllers = emptyList<MediaController>()
    /** The latest track asked for, which may still be waiting for its cover, and whether [onChange] has had it. */
    private var key: String? = null
    private var delivered = false
    private var hasArt = false
    private var stopped = false

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
        override fun onPlaybackStateChanged(state: PlaybackState?) = update()
        override fun onSessionDestroyed() = refresh()
    }
    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { attach(it.orEmpty()) }

    fun start() {
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, access, main)
            refresh()
        } catch (e: SecurityException) {
            // Not granted yet: no Now Playing.
        }
    }

    fun stop() {
        stopped = true
        runCatching { sessions.removeOnActiveSessionsChangedListener(sessionsChanged) }
        controllers.forEach { it.unregisterCallback(callback) }
        controllers = emptyList()
        main.removeCallbacksAndMessages(this)
    }

    private fun refresh() {
        val active = try { sessions.getActiveSessions(access) } catch (e: SecurityException) { emptyList() }
        attach(active)
    }

    private fun attach(active: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(callback) }
        controllers = active
        active.forEach { it.registerCallback(callback, main) }
        update()
    }

    private fun update() {
        if (stopped) return
        val playing = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val meta = playing?.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (title.isNullOrBlank()) {
            if (key != null && !hiding) { hiding = true; later(GAP_MS) { hiding = false; show(null, null) } }
            return
        }
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val newKey = "$title\u0000$artist"
        val bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (newKey == key) {
            if (hiding) { hiding = false; main.removeCallbacksAndMessages(this); if (!delivered) show(key, Track(title, artist, null)) }
            if (hasArt || bitmap == null) return
        }
        main.removeCallbacksAndMessages(this)
        hiding = false
        if (bitmap != null) return show(newKey, Track(title, artist, squareCopy(bitmap, artSize)))
        // Give the cover a moment to arrive, then show the words without it.
        key = newKey; delivered = false; hasArt = false
        later(ART_WAIT_MS) { show(newKey, Track(title, artist, null)) }
        val uri = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI) ?: meta.getString(MediaMetadata.METADATA_KEY_ART_URI) ?: return
        background.execute {
            val art = runCatching { loadArt(uri) }.getOrNull() ?: return@execute
            main.post { if (key == newKey && !hasArt && !stopped) { main.removeCallbacksAndMessages(this); hiding = false; show(newKey, Track(title, artist, art)) } }
        }
    }

    private var hiding = false

    /** Runs [then] after [ms], unless something newer comes first. */
    private fun later(ms: Long, then: () -> Unit) = main.postAtTime({ if (!stopped) then() }, this, android.os.SystemClock.uptimeMillis() + ms)

    // Covers are small and may still be fading out on screen, so they're left to the garbage collector, not recycled.
    private fun show(newKey: String?, track: Track?) {
        key = newKey
        delivered = true
        hasArt = track?.art != null
        onChange(track)
    }

    private fun loadArt(uri: String): Bitmap? {
        val stream = if (uri.startsWith("http")) {
            (URL(uri).openConnection() as HttpURLConnection).apply { connectTimeout = 5_000; readTimeout = 5_000 }.inputStream
        } else context.contentResolver.openInputStream(android.net.Uri.parse(uri))
        val full = stream?.use { BitmapFactory.decodeStream(it) } ?: return null
        return squareCopy(full, artSize).also { if (it !== full) full.recycle() }
    }

    private companion object {
        const val GAP_MS = 2_000L
        const val ART_WAIT_MS = 1_500L
    }
}

/** A centre-cropped square copy of [source], [size] pixels across. Never returns [source] itself. */
fun squareCopy(source: Bitmap, size: Int): Bitmap {
    val side = minOf(source.width, source.height)
    val cropped = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(cropped, size, size, true)
    if (cropped !== source && cropped !== scaled) cropped.recycle()
    return if (scaled === source) source.copy(Bitmap.Config.ARGB_8888, false) else scaled
}
