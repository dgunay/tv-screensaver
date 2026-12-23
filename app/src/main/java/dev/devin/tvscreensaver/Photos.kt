package dev.devin.tvscreensaver

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import java.io.File

/** An image's caption, from a sidecar file next to it: `name.txt`, title on line 1, credit on line 2. */
data class Caption(val title: String, val credit: String?)

/** A decoded image, ready to draw: about screen size, with its caption and an accent colour for the clock. */
class Photo(val bitmap: Bitmap, val caption: Caption?, val accent: Int)

private val imageTypes = setOf("jpg", "jpeg", "png", "webp")

/**
 * The images in [dir], shown in a shuffled order that repeats none until all have been shown. Devin drops images into
 * a folder on the desktop; they reach the TV's copy of it by adb push.
 */
class Photos(private val dir: File, private val random: kotlin.random.Random = kotlin.random.Random.Default) {
    private var queue = ArrayDeque<File>()
    private var last: File? = null

    fun next(): File? {
        if (queue.isEmpty()) {
            val all = dir.listFiles { f -> f.isFile && f.extension.lowercase() in imageTypes }?.toList().orEmpty()
            if (all.isEmpty()) return null
            // Don't show the same image twice in a row across reshuffles.
            queue = ArrayDeque(all.shuffled(random).let { if (it.size > 1 && it.first() == last) it.drop(1) + it.first() else it })
        }
        return queue.removeFirst().also { last = it }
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
    return lines.firstOrNull()?.let { Caption(it, lines.getOrNull(1)) }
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
    return Photo(bitmap, readCaption(file), accentOf(bitmap))
}
