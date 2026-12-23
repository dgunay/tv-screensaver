package dev.devin.tvscreensaver

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Renders the screensaver at the TV's size (1920×1080 px, 960×540 dp at density 320) into app/screenshots/
 * (`.dev/droid shots`), with sample images and sample data, so the design can be judged without the TV.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenshotTest.TV)
class ScreenshotTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val w = 1920
    private val h = 1080

    /** The sample images go through the same decoding as on the TV: from a folder, with sidecar captions. */
    private val folder by lazy {
        tmp.newFolder("photos").also { dir ->
            for (name in listOf("catskills", "york-harbor", "labrador", "fuji", "grande-jatte")) {
                for (ext in listOf("jpg", "txt")) {
                    javaClass.getResourceAsStream("/samples/$name.$ext")?.use { s -> File(dir, "$name.$ext").outputStream().use { s.copyTo(it) } }
                }
            }
        }
    }

    private fun photo(name: String) = loadPhoto(File(folder, "$name.jpg"), w, h)!!

    private val art by lazy {
        val full = javaClass.getResourceAsStream("/samples/album-art.jpg")!!.use { BitmapFactory.decodeStream(it) }
        squareCopy(full, (92 * 2f).toInt())
    }

    private val evening = ZonedDateTime.of(2026, 12, 22, 21, 23, 0, 0, ZoneId.of("America/Los_Angeles"))
    private val rain = Weather(51, 61, day = false, high = 55, low = 44, rain = "Rain until 11 PM", celsius = Celsius(11, 13, 7))
    private val clear = Weather(64, 0, day = true, high = 68, low = 49, rain = null)
    private val cloudy = Weather(47, 2, day = true, high = 52, low = 41, rain = null)
    private val dreams get() = Track("Dreams", "Fleetwood Mac", art)

    private fun shot(name: String, setup: SaverView.() -> Unit) {
        val view = SaverView(context).apply { now = evening; setup() }
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        bitmap.captureRoboImage("screenshots/$name.png")
    }

    /** Everything at once, on a bright sunset: the hardest case for legibility. */
    @Test fun everything() = shot("1-everything") {
        show(photo("catskills"), animate = false); weather = rain; track = dreams
    }

    @Test fun noMusic() = shot("2-no-music") {
        show(photo("york-harbor"), animate = false); weather = clear
    }

    @Test fun crossfade() = shot("3-crossfade") {
        showMidFade(photo("labrador"), photo("fuji"), 0.4f); weather = cloudy; track = dreams
    }

    /** The widest time and long names: they shorten rather than collide. */
    @Test fun longTitles() = shot("4-long-titles") {
        now = evening.withHour(12).withMinute(48)
        show(photo("fuji"), animate = false); weather = rain
        track = Track("Everything Now (Continued) — Live at Madison Square Garden, Night Two", "Arcade Fire, Owen Pallett and the Orchestra", art)
    }

    /** Weather and Spotify both failed, and the image has no caption: images and the clock still show. */
    @Test fun offline() = shot("5-offline") {
        show(photo("grande-jatte"), animate = false)
    }

    /** The minute turning, and the hour: 9:59 to 10:00 changes every digit. */
    @Test fun rolling() = shot("7-rolling") {
        show(photo("labrador"), animate = false); weather = clear; roll = 0.5f
    }
    @Test fun rollingHour() = shot("8-rolling-hour") {
        now = evening.withHour(22).withMinute(0); show(photo("labrador"), animate = false); weather = clear; roll = 0.45f
    }

    /** The other corners, whatever these images would have chosen. */
    @Test fun corners() {
        fun at(name: String, image: String, p: Placement) = shot(name) {
            val it = photo(image)
            show(Photo(it.bitmap, it.caption, it.accent, p), animate = false); weather = rain; track = dreams
        }
        at("9-top-right", "york-harbor", Placement(clockTop = true, clockRight = true, infoRight = true))
        at("9-bottom-right", "fuji", Placement(clockRight = true))
        at("9-all-top", "york-harbor", Placement(clockTop = true, infoTop = true))
        at("9-info-above", "fuji", Placement(infoTop = true, infoRight = false))
        at("9-top-left", "labrador", Placement(clockTop = true, infoRight = false))
    }

    /** One track giving way to the next, step by step. */
    @Test fun changingTrack() = listOf(0.1f, 0.2f, 0.26f, 0.32f, 0.42f, 0.99f).forEachIndexed { i, at ->
        shot("10-track-change-$i") {
            show(photo("catskills"), animate = false); track = dreams
            track = Track("Somewhere in Between", "Jacob LaVallee", Bitmap.createBitmap(184, 184, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF8A7BC8.toInt()) })
            swap = at
        }
    }

    /** The weather line in every kind of weather, and at its widest and narrowest. */
    @Test fun weathers() = listOf(
        Weather(74, 0, true, 78, 58, null, Celsius(23, 26, 14)),
        Weather(50, 0, false, 61, 46, null, Celsius(10, 16, 8)),
        Weather(68, 2, true, 72, 55, null, Celsius(20, 22, 13)),
        Weather(63, 3, true, 66, 54, null, Celsius(17, 19, 12)),
        Weather(57, 45, true, 64, 52, null, Celsius(14, 18, 11)),
        Weather(62, 3, true, 65, 53, "Rain likely around 3 PM", Celsius(17, 18, 12)),
        Weather(56, 63, true, 59, 50, "Rain until 5 PM", Celsius(13, 15, 10)),
        Weather(55, 95, false, 60, 49, "Storms until 11 PM", Celsius(13, 16, 9)),
        Weather(28, 73, true, 31, 9, null, Celsius(-2, -1, -13)),
        Weather(101, 0, true, 104, 75, null, Celsius(38, 40, 24)),
    ).forEachIndexed { i, wx -> shot("11-weather-$i") { show(photo("catskills"), animate = false); weather = wx } }

    @Test fun picksTheQuietCorner() {
        // Noise everywhere but one corner
        fun image(quietX: IntRange, quietY: IntRange): IntArray {
            val random = kotlin.random.Random(1)
            return IntArray(96 * 54) { i -> if (i % 96 in quietX && i / 96 in quietY) 0xFF808080.toInt() else random.nextInt() or (0xFF shl 24) }
        }
        with(placementFor(image(50..95, 0..27))) { assertEquals(true to true, clockTop to clockRight) }
        with(placementFor(image(50..95, 26..53))) { assertEquals(false to true, clockTop to clockRight) }
        with(placementFor(image(0..45, 26..53))) { assertEquals(false to false, clockTop to clockRight) }
        // Everything at the top when that's the quiet half, and never both in one corner.
        assertEquals(Placement(clockTop = true, infoTop = true), placementFor(image(0..95, 0..27)))
        assertEquals(Placement(), placementFor(image(0..95, 26..53)))
        assertEquals(Placement(), placementFor(IntArray(96 * 54) { 0xFF336699.toInt() }))
    }

    /** Nothing pushed to the photos folder yet. */
    @Test fun noPhotos() = shot("6-no-photos") { weather = clear; track = Track("Dreams", "Fleetwood Mac", null) }

    @Test fun decodesNoBiggerThanTheScreenNeeds() {
        for (name in listOf("catskills", "york-harbor", "labrador", "fuji", "grande-jatte")) {
            val b = photo(name).bitmap
            val cover = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
            assertTrue("$name: ${b.width}x${b.height} doesn't cover the screen", b.width * cover >= w - 1 && b.height * cover >= h - 1)
        }
    }

    companion object {
        const val TV = "w960dp-h540dp-land-television-xhdpi"
    }

    /** Vertical pieces of the sample paintings, as the desktop's `strip-*` copies would be. */
    private fun stripFiles(count: Int): List<File> {
        val dir = tmp.newFolder("strips")
        val names = listOf("catskills", "york-harbor", "labrador", "fuji", "grande-jatte")
        return List(count) { i ->
            val b = photo(names[i % names.size]).bitmap
            val ph = if (i % 3 == 0) 780 else 473
            val piece = Bitmap.createBitmap(b, (i * 211) % (b.width - 355), (i * 97) % (b.height - ph).coerceAtLeast(1), 355, ph)
            File(dir, "strip-$i.jpg").also { f -> f.outputStream().use { piece.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        }
    }

    @Test fun strips() {
        val files = stripFiles(45)
        shot("10-strips") { weather = rain; track = dreams; show(loadStrips(files, w, h, hardware = false)!!, animate = false) }
        shot("10-strips-fading") { weather = rain; show(loadStrips(files, w, h, hardware = false)!!, animate = false); showMidFade(photo("fuji"), 0.5f) }
        assertEquals(null, loadStrips(files.take(10), w, h, hardware = false))
    }
}
