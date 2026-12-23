package dev.devin.tvscreensaver

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * Three bars that rise and fall while music plays. They don't follow the sound, which an app can't hear without the
 * microphone permission. Drawn about 30 times a second, and not at all while hidden.
 */
class BarsView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var color = Color.WHITE
        set(value) { if (field != value) { field = value; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        paint.color = color
        val seconds = SystemClock.uptimeMillis() % 3_600_000 / 1000.0
        val bar = 3 * dp
        for (i in SPEEDS.indices) {
            // Two waves at unrelated speeds, so the pattern doesn't visibly repeat.
            val wave = 0.6 * sin(2 * PI * SPEEDS[i] * seconds + i * 2.1) + 0.4 * sin(2 * PI * SPEEDS[i] * 1.7 * seconds + i)
            val half = height * (0.6 + 0.4 * wave).toFloat() / 2
            val x = i * (bar + 2.5f * dp)
            canvas.drawRoundRect(x, height / 2f - half, x + bar, height / 2f + half, bar / 2, bar / 2, paint)
        }
        if (isAttachedToWindow && isShown) postInvalidateDelayed(FRAME_MS)
    }

    companion object {
        const val WIDTH_DP = 14f
        const val HEIGHT_DP = 16f
        private const val FRAME_MS = 33L
        private val SPEEDS = doubleArrayOf(0.9, 1.25, 1.05)
    }
}
