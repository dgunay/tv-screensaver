package dev.devin.tvscreensaver

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Where the text goes on an image: the clock in one corner, and Now Playing with the caption in another. [beside] is set
 * when the image leaves the text a space of its own, next to a vertical photo.
 */
data class Placement(val clockTop: Boolean = false, val clockRight: Boolean = false, val infoRight: Boolean = !clockRight, val beside: Beside? = null, val infoTop: Boolean = false)

/** The [edge] the text is aligned to and the [room] it has, as parts of the screen's width. */
data class Beside(val edge: Float, val room: Float)

/** Reads the desktop's `name.side`, such as "left 860 1020": the alignment, then edge and room on a 1920-wide screen. */
fun readBeside(text: String): Placement? {
    val (align, edge, room) = text.trim().split(" ").takeIf { it.size == 3 } ?: return null
    val right = align == "right"
    return Placement(clockTop = true, clockRight = right, infoRight = right, beside = Beside((edge.toFloatOrNull() ?: return null) / 1920, (room.toFloatOrNull() ?: return null) / 1920))
}

/**
 * Finds the two corners, one for the clock and one for the rest, that together cover the least that matters, so the text stays
 * off the image's subject. Quiet means little detail: walls, sky and blurred background rather than faces and fur. What
 * stands out counts too, or a dark cat would seem quieter than the curtains behind it.
 */
fun placementFor(bitmap: Bitmap): Placement {
    // In two steps, because one big step would skip most pixels and see noise as detail.
    val half = Bitmap.createScaledBitmap(bitmap, GRID_W * 5, GRID_H * 5, true)
    val small = Bitmap.createScaledBitmap(half, GRID_W, GRID_H, true)
    val px = IntArray(GRID_W * GRID_H)
    small.getPixels(px, 0, GRID_W, 0, 0, GRID_W, GRID_H)
    if (small !== half) small.recycle()
    if (half !== bitmap) half.recycle()
    return placementFor(px)
}

private const val GRID_W = 96
private const val GRID_H = 54

/** [px] is the image at 96x54, so each cell is 10 dp of the screen. */
internal fun placementFor(px: IntArray): Placement {
    fun difference(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))

    val standsOut = standingOut(px)

    /** How much a corner [w] by [h] cells matters: its average detail, and how much it stands out. */
    fun busy(top: Boolean, right: Boolean, w: Int, h: Int): Float {
        val x0 = if (right) GRID_W - w else 0
        val y0 = if (top) 0 else GRID_H - h
        var sum = 0f
        for (y in y0 until y0 + h - 1) for (x in x0 until x0 + w - 1) {
            val i = y * GRID_W + x
            sum += difference(px[i], px[i + 1]) + difference(px[i], px[i + GRID_W]) + STANDING_OUT * standsOut[i]
        }
        return sum / (w * h)
    }

    // Clock bottom left and the rest along the bottom is home: anywhere else has to be clearly quieter, not just a shade.
    val sides = listOf(false, true)
    val clocks = sides.flatMap { top -> sides.map { right -> Triple(top, right, busy(top, right, 42, 24) + if (top || right) HOME_PULL else 0f) } }
    val infos = sides.flatMap { top -> sides.map { right -> Triple(top, right, busy(top, right, 48, 18) + if (top) HOME_PULL else 0f) } }
    return clocks.flatMap { c -> infos.filter { it.first != c.first || it.second != c.second }.map { c to it } }
        // Of equals, the rest goes across from the clock.
        .minBy { (c, i) -> c.third + i.third + if (c.second == i.second) 0.01f else 0f }
        .let { (c, i) -> Placement(clockTop = c.first, clockRight = c.second, infoRight = i.second, infoTop = i.first) }
}

private const val HOME_PULL = 4f
private const val STANDING_OUT = 2f

/** How far each cell's colour, blurred a little, is from the image's usual one, counting for more towards the middle. */
private fun standingOut(px: IntArray): FloatArray {
    val lab = DoubleArray(3)
    val channels = Array(3) { FloatArray(px.size) }
    for (y in 0 until GRID_H) for (x in 0 until GRID_W) {
        var red = 0; var green = 0; var blue = 0; var n = 0
        for (v in maxOf(0, y - 2)..minOf(GRID_H - 1, y + 2)) for (u in maxOf(0, x - 2)..minOf(GRID_W - 1, x + 2)) {
            val c = px[v * GRID_W + u]
            red += Color.red(c); green += Color.green(c); blue += Color.blue(c); n++
        }
        ColorUtils.RGBToLAB(red / n, green / n, blue / n, lab)
        for (k in 0..2) channels[k][y * GRID_W + x] = lab[k].toFloat()
    }
    val usual = channels.map { it.sortedArray()[px.size / 2] }
    return FloatArray(px.size) { i ->
        val dx = (i % GRID_W).toFloat() / GRID_W - 0.5f
        val dy = (i / GRID_W).toFloat() / GRID_H - 0.5f
        var far = 0f
        for (k in 0..2) { val d = channels[k][i] - usual[k]; far += d * d }
        sqrt(far) * exp(-(dx * dx + dy * dy) / 0.18f)
    }
}
