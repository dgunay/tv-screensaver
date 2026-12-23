package dev.devin.tvscreensaver

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * Draws the whole screensaver on one canvas: the image (crossfading to the next), a scrim, the clock and date with the
 * weather at bottom left, and Now Playing over the image's caption at bottom right.
 *
 * A single plain View rather than Compose or a view tree: the TV is slow and short on memory, and the screen only
 * changes once a minute, on a new image or on a new track.
 */
class SaverView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val flex = resources.getFont(R.font.roboto_flex)

    var now: ZonedDateTime = ZonedDateTime.now()
        set(value) { field = value; invalidate() }
    var is24h = false
        set(value) { field = value; invalidate() }
    var weather: Weather? = null
        set(value) { field = value; invalidate() }
    var track: Track? = null
        set(value) { field = value; invalidate() }

    private var current: Photo? = null
    private var incoming: Photo? = null
    private var onFaded: ((Photo) -> Unit)? = null
    private var animator: ValueAnimator? = null

    /** How far the crossfade from the current image to the incoming one has gone, 0 to 1. Settable for renders. */
    var fade = 0f
        set(value) { field = value; invalidate() }

    /**
     * Shows [photo], crossfading from the one on screen. When the fade ends, the old one is handed to [done] so the
     * caller can recycle it: at most two images are held at once.
     */
    fun show(photo: Photo, animate: Boolean = true, done: (Photo) -> Unit = {}) {
        finishFade()
        if (current == null || !animate) {
            current?.let(done)
            current = photo
            invalidate()
            return
        }
        incoming = photo
        onFaded = done
        fade = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CROSSFADE_MS
            interpolator = DecelerateInterpolator(1.2f)
            addUpdateListener { fade = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) = finishFade()
            })
            start()
        }
    }

    /** For renders: put [from] on screen and [to] partway in. */
    fun showMidFade(from: Photo, to: Photo, progress: Float) {
        current = from; incoming = to; fade = progress
    }

    private fun finishFade() {
        animator?.let { animator = null; it.removeAllListeners(); it.cancel() }
        val next = incoming ?: return
        val old = current
        current = next
        incoming = null
        fade = 0f
        if (old != null) onFaded?.invoke(old)
        onFaded = null
    }

    /** Everything still held, for the caller to recycle when the dream ends. */
    fun release(): List<Photo> {
        animator?.let { animator = null; it.removeAllListeners(); it.cancel() }
        return listOfNotNull(current, incoming).also { current = null; incoming = null; invalidate() }
    }

    // ---- Paints -------------------------------------------------------------------------------------------------

    private fun text(size: Float, variation: String, color: Int = Color.WHITE) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = flex
        textSize = size * dp
        fontVariationSettings = variation
        this.color = color
        setShadowLayer(10 * dp, 0f, 1 * dp, 0x55000000)
    }

    // The clock: Roboto Flex, heavy, tall optical size, in a colour taken from the image. Its width axis is set per
    // time so it always fills the same box: 9:23 is set wide, 12:48 condensed (see fitClock).
    private val clockPaint = text(168f, clockVariation(151)).apply { letterSpacing = -0.02f }
    private var fittedTime = ""
    private fun clockVariation(width: Int) = "'wght' 560, 'wdth' $width, 'opsz' 144, 'GRAD' 0"

    private fun fitClock(time: String) {
        if (time == fittedTime) return
        fittedTime = time
        val box = CLOCK_BOX_DP * dp
        var wdth = 151
        while (true) {
            clockPaint.fontVariationSettings = clockVariation(wdth)
            if (wdth <= 80 || clockPaint.measureText(time) <= box) break
            wdth -= 3
        }
    }
    private val datePaint = text(25f, "'wght' 480, 'wdth' 110, 'opsz' 24")
    private val tempPaint = text(25f, "'wght' 560, 'wdth' 110, 'opsz' 24")
    private val notePaint = text(21f, "'wght' 400, 'wdth' 105, 'opsz' 20", 0xC8FFFFFF.toInt())
    private val trackPaint = text(25f, "'wght' 620, 'wdth' 105, 'opsz' 24")
    private val artistPaint = text(20f, "'wght' 420, 'wdth' 105, 'opsz' 20", 0xC8FFFFFF.toInt())
    private val captionPaint = text(17f, "'wght' 460, 'wdth' 100, 'opsz' 17", 0xDDFFFFFF.toInt())
    private val creditPaint = text(14.5f, "'wght' 400, 'wdth' 100, 'opsz' 14", 0x9EFFFFFF.toInt())
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint()
    private val emptyPaint = Paint()
    private val artPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Darkens the lower half, where the text sits, so it reads on any image.
        scrimPaint.shader = LinearGradient(
            0f, h * 0.42f, 0f, h.toFloat(),
            intArrayOf(0x00000000, 0x55000000, 0xB0000000.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
        emptyPaint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF1B2330.toInt(), 0xFF0B0E14.toInt(), Shader.TileMode.CLAMP)
    }

    // ---- Drawing ------------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val from = current
        val to = incoming
        if (from == null) canvas.drawRect(0f, 0f, w, h, emptyPaint) else drawPhoto(canvas, from, 255)
        if (to != null) drawPhoto(canvas, to, (fade * 255).toInt())
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        // Burn-in: the text wanders a few dp, one step a minute, never repeating soon.
        val minute = now.toEpochSecond() / 60
        val dx = (14 * dp * sin(2 * PI * minute / 37)).toFloat()
        val dy = (8 * dp * sin(2 * PI * minute / 23)).toFloat()

        val accent = when {
            from == null -> Color.WHITE
            to == null -> from.accent
            else -> ColorUtils.blendARGB(from.accent, to.accent, fade)
        }
        val bottom = h - 46 * dp + dy
        val leftEdge = drawClock(canvas, 60 * dp + dx, bottom, accent)

        // The right column gets whatever the clock leaves, so long titles shorten rather than run into it.
        val right = w - 60 * dp + dx
        val room = right - leftEdge - 72 * dp
        var top = bottom
        // The caption crosses over at the middle of the fade, rather than overlapping.
        val caption = if (to != null && fade >= 0.5f) to.caption else from?.caption
        val captionAlpha = if (to == null) 1f else kotlin.math.abs(fade - 0.5f) * 2
        if (caption != null) top = drawCaption(canvas, caption, right, bottom, minOf(room, 620 * dp), captionAlpha)
        track?.let { drawTrack(canvas, it, right, if (caption != null) top - 34 * dp else bottom, room, accent) }
    }

    private fun drawPhoto(canvas: Canvas, photo: Photo, alpha: Int) {
        val b = photo.bitmap
        val scale = maxOf(width.toFloat() / b.width, height.toFloat() / b.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate((width - b.width * scale) / 2, (height - b.height * scale) / 2)
        bitmapPaint.alpha = alpha
        canvas.drawBitmap(b, matrix, bitmapPaint)
    }

    /** Date, clock and weather, stacked up from [bottom] at [left]. Returns the right edge of what it drew. */
    private fun drawClock(canvas: Canvas, left: Float, bottom: Float, accent: Int): Float {
        val time = (if (is24h) TIME_24 else TIME_12).format(now)
        clockPaint.color = accent
        fitClock(time)
        // Without weather the clock takes the bottom line itself.
        val clockBaseline = if (weather == null) bottom else bottom - 46 * dp
        canvas.drawText(time, left - 6 * dp, clockBaseline, clockPaint)
        var edge = left - 6 * dp + clockPaint.measureText(time)

        val date = DATE.format(now)
        canvas.drawText(date, left, clockBaseline - clockPaint.textSize * 0.72f - 26 * dp, datePaint)
        edge = maxOf(edge, left + datePaint.measureText(date))

        // Under the clock: the weather, when there is any.
        val wx = weather ?: return edge
        val icon = 30 * dp
        val sky = sky(wx.code)
        drawSky(canvas, sky, wx.day, left + icon / 2, bottom - 9 * dp, icon, Color.WHITE, 0xFFFFC94D.toInt())
        var x = left + icon + 12 * dp
        val temp = "${wx.temperature}°"
        canvas.drawText(temp, x, bottom, tempPaint)
        x += tempPaint.measureText(temp) + 16 * dp
        val note = wx.rain ?: listOfNotNull(sky.label, wx.high?.let { "H $it°" }, wx.low?.let { "L $it°" }).joinToString("  ·  ")
        canvas.drawText(note, x, bottom, notePaint)
        return maxOf(edge, x + notePaint.measureText(note))
    }

    /** Draws the caption right-aligned at [right] above [bottom]; returns the top of its first line. */
    private fun drawCaption(canvas: Canvas, caption: Caption, right: Float, bottom: Float, max: Float, alpha: Float): Float {
        var baseline = bottom
        caption.credit?.let {
            drawRight(canvas, it, right, baseline, creditPaint, max, alpha)
            baseline -= 25 * dp
        }
        drawRight(canvas, caption.title, right, baseline, captionPaint, max, alpha)
        return baseline - captionPaint.textSize * 0.75f
    }

    private fun drawTrack(canvas: Canvas, track: Track, right: Float, bottom: Float, room: Float, accent: Int) {
        val art = 92 * dp
        val artLeft = right - art
        val cy = bottom - art / 2
        val shape = cookie(artLeft + art / 2, cy, art / 2)
        val bitmap = track.art
        if (bitmap != null) {
            canvas.save()
            canvas.clipPath(shape)
            canvas.drawBitmap(bitmap, null, android.graphics.RectF(artLeft, cy - art / 2, right, cy + art / 2), artPaint)
            canvas.restore()
        } else {
            accentPaint.color = ColorUtils.setAlphaComponent(accent, 0x66)
            canvas.drawPath(shape, accentPaint)
        }

        // Title and artist to the left of the art, centred on it, with small bars in the accent colour.
        val textRight = artLeft - 20 * dp
        val max = minOf(460 * dp, room - art - 20 * dp - 40 * dp)
        drawRight(canvas, track.title, textRight, cy - 4 * dp, trackPaint, max, 1f)
        track.artist?.let { drawRight(canvas, it, textRight, cy + 26 * dp, artistPaint, max - 28 * dp, 1f) }
        val titleWidth = minOf(trackPaint.measureText(track.title), max)
        drawBars(canvas, textRight - titleWidth - 16 * dp, cy - 12 * dp, accent)
    }

    /** Three short bars, right edge at [right], vertically centred on [cy]: "playing". */
    private fun drawBars(canvas: Canvas, right: Float, cy: Float, accent: Int) {
        accentPaint.color = accent
        val bar = 4 * dp
        val heights = floatArrayOf(10f, 18f, 13f)
        for (i in heights.indices) {
            val x = right - (heights.size - i) * (bar + 3 * dp)
            val half = heights[i] * dp / 2
            canvas.drawRoundRect(x, cy - half, x + bar, cy + half, bar / 2, bar / 2, accentPaint)
        }
    }

    private fun drawRight(canvas: Canvas, s: String, right: Float, baseline: Float, paint: TextPaint, max: Float, alpha: Float) {
        if (alpha <= 0f) return
        val fitted = TextUtils.ellipsize(s, paint, max, TextUtils.TruncateAt.END).toString()
        val oldAlpha = paint.alpha
        paint.alpha = (oldAlpha * alpha).toInt()
        canvas.drawText(fitted, right - paint.measureText(fitted), baseline, paint)
        paint.alpha = oldAlpha
    }

    companion object {
        const val CROSSFADE_MS = 2_500L
        /** The widest the clock gets; the right column has the rest. */
        const val CLOCK_BOX_DP = 420
        private val DATE = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US)
        private val TIME_12 = DateTimeFormatter.ofPattern("h:mm", Locale.US)
        private val TIME_24 = DateTimeFormatter.ofPattern("H:mm", Locale.US)
    }
}
