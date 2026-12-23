package dev.devin.tvscreensaver

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A Material 3 Expressive "cookie": a circle with [lobes] soft scallops, centred on ([cx], [cy]) and [radius] to the
 * tips of the scallops.
 */
fun cookie(cx: Float, cy: Float, radius: Float, lobes: Int = 9, depth: Float = 0.06f, turn: Float = 0f): Path {
    val path = Path()
    val steps = lobes * 24
    for (i in 0..steps) {
        val a = 2 * PI * i / steps
        val r = radius * (1 - depth + depth * cos(lobes * a + turn)).toFloat()
        val x = cx + r * cos(a).toFloat()
        val y = cy + r * sin(a).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

/**
 * Draws a weather glyph [size] pixels across, centred on ([cx], [cy]): sun or moon, cloud, rain, snow, fog, storm.
 * Drawn from shapes rather than an icon font, to keep the APK and its memory small.
 */
fun drawSky(canvas: Canvas, sky: Sky, day: Boolean, cx: Float, cy: Float, size: Float, color: Int, warm: Int) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    val u = size / 24f // the glyph is laid out on a 24-unit grid
    fun x(v: Float) = cx + (v - 12) * u
    fun y(v: Float) = cy + (v - 12) * u

    fun sunOrMoon(sx: Float, sy: Float, r: Float) {
        val body = Paint(p).apply { this.color = if (day) warm else color }
        if (day) {
            canvas.drawCircle(x(sx), y(sy), r * u, body)
        } else {
            val moon = Path().apply { addCircle(x(sx), y(sy), r * u, Path.Direction.CW) }
            val bite = Path().apply { addCircle(x(sx + r * 0.55f), y(sy - r * 0.45f), r * 0.85f * u, Path.Direction.CW) }
            moon.op(bite, Path.Op.DIFFERENCE)
            canvas.drawPath(moon, body)
        }
    }

    fun cloud(top: Float, paint: Paint = p) {
        val path = Path()
        path.addCircle(x(9f), y(top + 6f), 4.2f * u, Path.Direction.CW)
        path.addCircle(x(14.5f), y(top + 4.5f), 5.5f * u, Path.Direction.CW)
        path.addRoundRect(RectF(x(3f), y(top + 6f), x(21f), y(top + 11f)), 2.5f * u, 2.5f * u, Path.Direction.CW)
        canvas.drawPath(path, paint)
    }

    val line = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * u; strokeCap = Paint.Cap.ROUND }
    when (sky) {
        Sky.Clear -> sunOrMoon(12f, 12f, 7f)
        Sky.PartlyCloudy -> { sunOrMoon(8.5f, 8.5f, 5.5f); cloud(7f) }
        Sky.Cloudy -> cloud(4f)
        Sky.Fog -> {
            cloud(1f)
            canvas.drawLine(x(4f), y(17f), x(20f), y(17f), line)
            canvas.drawLine(x(6f), y(21f), x(18f), y(21f), line)
        }
        Sky.Drizzle, Sky.Rain -> {
            cloud(1f)
            val drops = if (sky == Sky.Rain) listOf(7f, 12f, 17f) else listOf(9f, 15f)
            for (d in drops) canvas.drawLine(x(d), y(15.5f), x(d - 1.5f), y(20.5f), line)
        }
        Sky.Snow -> {
            cloud(1f)
            for ((dx, dy) in listOf(7f to 17f, 12f to 19.5f, 17f to 17f)) canvas.drawCircle(x(dx), y(dy), 1.3f * u, p)
        }
        Sky.Storm -> {
            cloud(1f)
            val bolt = Path().apply {
                moveTo(x(13f), y(13f)); lineTo(x(9.5f), y(18.5f)); lineTo(x(12f), y(18.5f))
                lineTo(x(10.5f), y(23f)); lineTo(x(15f), y(16.5f)); lineTo(x(12.5f), y(16.5f)); close()
            }
            canvas.drawPath(bolt, Paint(p).apply { this.color = warm })
        }
    }
}
