package dev.devin.tvscreensaver

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import java.io.File

/** An image's caption, from a sidecar file next to it: `name.txt`, title on line 1, credit on line 2. */
/** With two photos on screen, [title] is about the left one and [other] about the right one. */
data class Caption(val title: String, val credit: String?, val other: String? = null)

/**
 * A decoded image, ready to draw: about screen size, with its caption, an accent colour for the clock and where the
 * clock goes. [clip] is a motion photo's video, which the desktop puts beside the image as `name.mp4`. With [strips], the
 * bitmap is only what's behind them.
 */
class Photo(val bitmap: Bitmap, val caption: Caption?, val accent: Int, val placement: Placement = Placement(), val clip: File? = null, val strips: Strips? = null) {
    fun recycle() { bitmap.recycle(); strips?.recycle() }
}

private val imageTypes = setOf("jpg", "jpeg", "png", "webp")

/**
 * The images in [dir], shown in a shuffled order that repeats none until all have been shown. The folder is read again
 * each time: an image added while the screensaver runs is shown next, and a deleted one is dropped. The desktop's
 * .dev/tv-photos keeps the folder filled.
 */
class Photos(private val dir: File, private val random: kotlin.random.Random = kotlin.random.Random.Default) {
    private var queue = emptyList<File>()
    private var known: Set<File>? = null
    private var last: File? = null
    /** Starts anywhere, or short sessions would never get to the tenth; but the first image is never strips. */
    private var turn = random.nextInt(STRIPS_EVERY - 1)

    private fun images() = dir.listFiles { f -> f.isFile && f.extension.lowercase() in imageTypes }.orEmpty()

    /** On every tenth call, the desktop's small copies of vertical photos, `strip-*`, in random order. */
    fun strips(): List<File>? {
        if (++turn % STRIPS_EVERY != 0) return null
        return images().filter { it.name.startsWith("strip-") }.shuffled(random)
    }

    fun next(): File? {
        val all = images().filterNot { it.name.startsWith("strip-") }.toSet()
        val added = known?.let { all - it }.orEmpty()
        known = all
        queue = added.shuffled(random) + queue.filter { it in all && it !in added }
        // Don't show the same image twice in a row across reshuffles.
        if (queue.isEmpty()) queue = all.shuffled(random).let { if (it.size > 1 && it.first() == last) it.drop(1) + it.first() else it }
        last = queue.firstOrNull() ?: return null
        queue = queue.drop(1)
        return last
    }

    companion object {
        const val STRIPS_EVERY = 10
    }
}

/**
 * Decodes [file] to cover a [width]×[height] screen without holding more than that: sampled down by a power of two
 * while decoding, then scaled to fit in the same pass. Memory is the TV's main constraint.
 */
fun decodeForScreen(file: File, width: Int, height: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    // The scale at which the image just covers the screen (it's cropped to fill at draw time).
    val cover = maxOf(width.toFloat() / bounds.outWidth, height.toFloat() / bounds.outHeight)
    // Halve while the result still covers the screen.
    var sample = 1
    while (1f / (sample * 2) >= cover) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
        val sampledWidth = bounds.outWidth / sample
        val target = kotlin.math.ceil(bounds.outWidth * cover).toInt()
        if (target < sampledWidth) { inScaled = true; inDensity = sampledWidth; inTargetDensity = target }
    }
    return BitmapFactory.decodeFile(file.path, opts)
}

fun readCaption(image: File): Caption? {
    val side = File(image.parentFile, image.nameWithoutExtension + ".txt")
    if (!side.isFile) return null
    val lines = side.readLines().map { it.trim() }.filter { it.isNotEmpty() }
    return lines.firstOrNull()?.let { Caption(it.substringBefore('\t'), lines.getOrNull(1), it.substringAfter('\t', "").ifEmpty { null }) }
}

/**
 * A light colour from the image for the clock: its vibrant swatch, lifted until it reads on the dark scrim. Taken from
 * the lower part of the image, where the clock sits.
 */
fun accentOf(bitmap: Bitmap): Int {
    val palette = Palette.from(bitmap).setRegion(0, bitmap.height / 2, bitmap.width, bitmap.height).generate()
    val base = palette.vibrantSwatch?.rgb ?: palette.lightVibrantSwatch?.rgb ?: palette.mutedSwatch?.rgb
        ?: palette.dominantSwatch?.rgb ?: return Color.WHITE
    return liftForText(base)
}

fun liftForText(color: Int): Int {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color, hsl)
    hsl[1] = hsl[1].coerceIn(0.25f, 0.7f)
    hsl[2] = hsl[2].coerceAtLeast(0.82f)
    return ColorUtils.HSLToColor(hsl)
}

fun loadPhoto(file: File, width: Int, height: Int): Photo? {
    val bitmap = decodeForScreen(file, width, height) ?: return null
    val clip = File(file.parentFile, file.nameWithoutExtension + ".mp4").takeIf { it.isFile }
    val side = File(file.parentFile, file.nameWithoutExtension + ".side").takeIf { it.isFile }?.readText()?.let(::readBeside)
    return Photo(bitmap, readCaption(file), accentOf(bitmap), side ?: placementFor(bitmap), clip)
}
