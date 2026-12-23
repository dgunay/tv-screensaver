package dev.devin.tvscreensaver

import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.text.format.DateFormat
import java.io.File
import java.time.ZonedDateTime
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The screensaver. Images come from the app's photos folder on the TV
 * (/sdcard/Android/data/dev.devin.tvscreensaver/files/photos, filled by adb push).
 *
 * Nothing here waits on the network: the clock and images show at once, and weather and Now Playing join when (and
 * if) they arrive.
 */
class Screensaver : DreamService() {
    private val main = Handler(Looper.getMainLooper())
    private var work: ExecutorService? = null
    private var view: SaverView? = null
    private var photos: Photos? = null
    private var nowPlaying: NowPlaying? = null
    private var running = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val v = SaverView(this)
        view = v
        setContentView(v)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        running = true
        val exec = Executors.newSingleThreadExecutor()
        work = exec
        val v = view ?: return
        v.is24h = DateFormat.is24HourFormat(this)
        tick()
        photos = Photos(File(getExternalFilesDir(null), "photos"))
        nextPhoto(animate = false)
        startWeather(exec)
        nowPlaying = NowPlaying(this, main, exec, (92 * resources.displayMetrics.density).toInt()) { v.track = it }
            .also { it.start() }
    }

    override fun onDreamingStopped() {
        running = false
        main.removeCallbacksAndMessages(null)
        nowPlaying?.stop()
        nowPlaying = null
        work?.shutdownNow()
        work = null
        view?.release()?.forEach { it.recycle() }
        super.onDreamingStopped()
    }

    /** Redraws on each minute. */
    private fun tick() {
        if (!running) return
        view?.now = ZonedDateTime.now()
        val ms = System.currentTimeMillis()
        main.postDelayed(::tick, 60_000 - ms % 60_000 + 20)
    }

    private fun nextPhoto(animate: Boolean) {
        val exec = work ?: return
        val v = view ?: return
        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        exec.execute {
            val photo = photos?.strips()?.let { runCatching { loadStrips(it, w, h) }.getOrNull() }
                ?: photos?.next()?.let { runCatching { loadPhoto(it, w, h) }.getOrNull() }
            main.post {
                if (!running) { photo?.recycle(); return@post }
                if (photo != null) v.show(photo, animate) { it.recycle() }
                // An empty folder may be about to fill, and one bad file shouldn't cost a turn: look again soon.
                main.postDelayed({ nextPhoto(animate = true) }, if (photo != null) PHOTO_MS else RETRY_MS)
            }
        }
    }

    private fun startWeather(exec: ExecutorService) {
        val lat = BuildConfig.WEATHER_LAT.toDoubleOrNull() ?: return
        val lon = BuildConfig.WEATHER_LON.toDoubleOrNull() ?: return
        val prefs = getSharedPreferences("weather", MODE_PRIVATE)
        val is24h = DateFormat.is24HourFormat(this)
        fun show(json: String) = runCatching { parseWeather(json, ZonedDateTime.now(), is24h) }.getOrNull()?.let { w -> main.post { view?.weather = w } }

        // Last known forecast first, if it's still fresh enough to be honest.
        val cached = prefs.getString("json", null)
        val age = System.currentTimeMillis() - prefs.getLong("at", 0)
        if (cached != null && age < 3 * WEATHER_FRESH_MS) exec.execute { show(cached) }

        fun refresh() {
            if (!running) return
            exec.execute {
                runCatching { fetchWeather(lat, lon, BuildConfig.FAHRENHEIT) }.onSuccess { json ->
                    prefs.edit().putString("json", json).putLong("at", System.currentTimeMillis()).apply()
                    show(json)
                }
            }
            main.postDelayed(::refresh, WEATHER_FRESH_MS)
        }
        main.postDelayed(::refresh, if (cached != null && age < WEATHER_FRESH_MS) WEATHER_FRESH_MS - age else 0)
    }

    companion object {
        /** How long each image stays. */
        const val PHOTO_MS = 60_000L
        private const val RETRY_MS = 5_000L
    }
}
