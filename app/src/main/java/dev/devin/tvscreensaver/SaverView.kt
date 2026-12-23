package dev.devin.tvscreensaver

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapShader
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
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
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
 * Plain Views rather than Compose: the TV is slow and short on memory, and nearly everything only changes once a
 * minute, on a new image or on a new track. The playing bars, which move constantly, are their own small view, so
 * only they are redrawn.
 */
class SaverView(context: Context) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density

    var now: ZonedDateTime = ZonedDateTime.now()
        set(value) {
            val before = field
            field = value
            // Only for a single minute passing: after a longer gap the clock just shows the time.
            if (isAttachedToWindow && value.toEpochSecond() / 60 == before.toEpochSecond() / 60 + 1) startRoll()
            invalidate()
        }

    /** How far the clock has rolled from the minute before to this one, 0 to 1. Settable for renders. */
    var roll = 1f
        set(value) { field = value; invalidate() }
    private var roller: ValueAnimator? = null

    private fun startRoll() {
        roller?.cancel()
        roller = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ROLL_MS
            interpolator = OvershootInterpolator(1.1f) // digits land with a little spring
            addUpdateListener { roll = it.animatedValue as Float }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        roller?.cancel()
        roll = 1f
        super.onDetachedFromWindow()
    }
    var is24h = false
        set(value) { field = value; invalidate() }
    var weather: Weather? = null
        set(value) { field = value; invalidate() }
    var track: Track? = null
        set(value) { field = value; bars.visibility = if (value == null) GONE else VISIBLE; invalidate() }

    private val bars = BarsView(context).apply { visibility = GONE }

    init {
        setWillNotDraw(false)
        addView(bars, LayoutParams((BarsView.WIDTH_DP * dp).toInt(), (BarsView.HEIGHT_DP * dp).toInt()))
    }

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

    private fun text(size: Float, font: Int, color: Int = Color.WHITE) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(font)
        textSize = size * dp
        this.color = color
        shadow(this, 1f)
    }

    // The launcher's fonts: rounded Google Sans Flex for the clock, Manrope for everything else.
    private val clockPaint = text(CLOCK_DP, R.font.gsf_clock).apply { letterSpacing = -0.04f }
    private val datePaint = text(25f, R.font.manrope_500)
    private val tempPaint = text(25f, R.font.manrope_600)
    private val notePaint = text(21f, R.font.manrope_400, 0xC8FFFFFF.toInt())
    private val trackPaint = text(18f, R.font.manrope_600)
    private val artistPaint = text(15f, R.font.manrope_400, 0xC8FFFFFF.toInt())
    private val captionPaint = text(17f, R.font.manrope_500, 0xDDFFFFFF.toInt())
    private val creditPaint = text(14.5f, R.font.manrope_400, 0x9EFFFFFF.toInt())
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

        // Burn-in: the text wanders a few dp, one step a minute, never repeating soon. It glides there as the clock rolls.
        val minute = now.toEpochSecond() / 60 - 1 + roll.toDouble()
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
        val format = if (is24h) TIME_24 else TIME_12
        val time = format.format(now)
        clockPaint.color = accent
        // Without weather the clock takes the bottom line itself.
        val clockBaseline = if (weather == null) bottom else bottom - 46 * dp
        if (roll == 1f) canvas.drawText(time, left - 1 * dp, clockBaseline, clockPaint)
        else drawRoll(canvas, format.format(now.minusMinutes(1)), time, left - 1 * dp, clockBaseline)
        var edge = left - 1 * dp + clockPaint.measureText(time)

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

    /** The digits that changed roll up into place, as on the launcher's clock; the rest stay still. */
    private fun drawRoll(canvas: Canvas, old: String, new: String, left: Float, baseline: Float) {
        val step = clockPaint.textSize * 0.45f
        fun digits(of: String, other: String, y: Float, changedAlpha: Float, stillToo: Boolean) {
            for (i in of.indices) {
                // Matched from the right, so 9:59 to 10:00 lines the minutes up.
                val changed = other.getOrNull(i - of.length + other.length) != of[i]
                if (!changed && !stillToo) continue
                val x = left + clockPaint.measureText(of, 0, i)
                faded(clockPaint, if (changed) changedAlpha else 1f) { canvas.drawText(of, i, i + 1, x, if (changed) baseline + y else baseline, it) }
            }
        }
        digits(old, new, -roll * step, 1f - roll * 1.6f, stillToo = false)
        digits(new, old, (1f - roll) * step, roll * 1.6f - 0.6f, stillToo = true)
    }

    /** Draws with [paint] faded to [alpha], its shadow included (Android leaves a see-through shadow colour as it is). */
    private inline fun faded(paint: TextPaint, alpha: Float, draw: (TextPaint) -> Unit) {
        if (alpha <= 0f) return
        val a = alpha.coerceAtMost(1f)
        val full = paint.alpha
        paint.alpha = (full * a).toInt()
        if (a < 1f) shadow(paint, a)
        draw(paint)
        paint.alpha = full
        if (a < 1f) shadow(paint, 1f)
    }

    private fun shadow(paint: TextPaint, alpha: Float) = paint.setShadowLayer(10 * dp, 0f, 1 * dp, (0x55 * alpha).toInt() shl 24)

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
        val corner = 14 * dp
        val bitmap = track.art
        if (bitmap != null) {
            // Filled with the cover rather than clipped to the shape, which would leave jagged corners.
            matrix.setScale(art / bitmap.width, art / bitmap.height)
            matrix.postTranslate(artLeft, cy - art / 2)
            artPaint.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
            canvas.drawRoundRect(artLeft, cy - art / 2, right, cy + art / 2, corner, corner, artPaint)
            artPaint.shader = null
        } else {
            accentPaint.color = ColorUtils.setAlphaComponent(accent, 0x66)
            canvas.drawRoundRect(artLeft, cy - art / 2, right, cy + art / 2, corner, corner, accentPaint)
        }

        // Title and artist to the left of the art, centred on it, with small bars in the accent colour.
        val textRight = artLeft - 20 * dp
        val max = minOf(340 * dp, room - art - 20 * dp - 40 * dp)
        drawRight(canvas, track.title, textRight, cy - 3 * dp, trackPaint, max, 1f)
        track.artist?.let { drawRight(canvas, it, textRight, cy + 20 * dp, artistPaint, max, 1f) }
        val titleWidth = minOf(trackPaint.measureText(track.title), max)
        // Moves the bars' view beside the title; setting a translation doesn't redraw this one.
        bars.color = accent
        bars.translationX = textRight - titleWidth - 12 * dp - bars.width
        bars.translationY = cy - 9 * dp - bars.height / 2f
    }

    private fun drawRight(canvas: Canvas, s: String, right: Float, baseline: Float, paint: TextPaint, max: Float, alpha: Float) {
        val fitted = TextUtils.ellipsize(s, paint, max, TextUtils.TruncateAt.END).toString()
        faded(paint, alpha) { canvas.drawText(fitted, right - it.measureText(fitted), baseline, it) }
    }

    companion object {
        const val CROSSFADE_MS = 2_500L
        private const val ROLL_MS = 800L
        /** Devin wants the clock to take no more than a sixth of the screen: this makes the digits under 90 of its 540 dp. */
        private const val CLOCK_DP = 120f
        private val DATE = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US)
        private val TIME_12 = DateTimeFormatter.ofPattern("h:mm", Locale.US)
        private val TIME_24 = DateTimeFormatter.ofPattern("H:mm", Locale.US)
    }
}
