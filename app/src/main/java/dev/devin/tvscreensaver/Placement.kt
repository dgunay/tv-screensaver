package dev.devin.tvscreensaver

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/**
 * Where the text goes on an image: the clock in any corner, and Now Playing with the caption in a lower one. [beside] is
 * set when the image leaves the text a space of its own, next to a vertical photo.
 */
data class Placement(val clockTop: Boolean = false, val clockRight: Boolean = false, val infoRight: Boolean = !clockRight, val beside: Beside? = null)

/** The [edge] the text is aligned to and the [room] it has, as parts of the screen's width. */
data class Beside(val edge: Float, val room: Float)

/** Reads the desktop's `name.side`, such as "left 860 1020": the alignment, then edge and room on a 1920-wide screen. */
fun readBeside(text: String): Placement? {
    val (align, edge, room) = text.trim().split(" ").takeIf { it.size == 3 } ?: return null
    val right = align == "right"
    return Placement(clockTop = true, clockRight = right, infoRight = right, beside = Beside((edge.toFloatOrNull() ?: return null) / 1920, (room.toFloatOrNull() ?: return null) / 1920))
}

/**
 * Finds the quietest corner for the clock, so it stays off the image's subject, then the quieter lower corner of those
 * left for the rest. Quiet means little detail: walls, sky and blurred background rather than faces and fur.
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

    /** Average detail in a corner [w] by [h] cells. */
    fun detail(top: Boolean, right: Boolean, w: Int, h: Int): Float {
        val x0 = if (right) GRID_W - w else 0
        val y0 = if (top) 0 else GRID_H - h
        var sum = 0L
        for (y in y0 until y0 + h - 1) for (x in x0 until x0 + w - 1) {
            val i = y * GRID_W + x
            sum += difference(px[i], px[i + 1]) + difference(px[i], px[i + GRID_W])
        }
        return sum.toFloat() / (w * h)
    }

    // Bottom left is home: another corner has to be clearly quieter, not just a shade, for the clock to leave it.
    fun clock(top: Boolean, right: Boolean) = Placement(top, right) to detail(top, right, 42, 24) + if (top || right) HOME_PULL else 0f
    val clock = listOf(clock(false, false), clock(false, true), clock(true, true), clock(true, false)).minBy { it.second }.first
    if (!clock.clockTop) return clock
    return clock.copy(infoRight = detail(false, true, 48, 18) <= detail(false, false, 48, 18) + HOME_PULL)
}

private const val HOME_PULL = 4f
