package dev.devin.tvscreensaver

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * Draws the whole screensaver, in layers: the image (crossfading to the next); a motion photo's clip while it plays;
 * then shading, the clock with the date and weather, and Now Playing over the image's caption. Where those go depends on
 * the image, to stay off its subject (see Placement).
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
            redraw()
        }

    /** How far the clock has rolled from the minute before to this one, 0 to 1. Settable for renders. */
    var roll = 1f
        set(value) { field = value; redraw() }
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
        swapper?.cancel()
        super.onDetachedFromWindow()
    }
    var is24h = false
        set(value) { field = value; redraw() }
    var weather: Weather? = null
        set(value) { field = value; redraw() }
    var track: Track? = null
        set(value) {
            if (value === field) return
            leaving = field
            field = value
            val before = leaving?.art
            sameCover = before != null && value?.art?.sameAs(before) == true
            swapper?.cancel()
            if (isAttachedToWindow) swapper = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SWAP_MS
                interpolator = LinearInterpolator()
                addUpdateListener { swap = it.animatedValue as Float }
                start()
            } else swap = 1f
        }

    /** The track before, while it fades out, and how far that has gone, 0 to 1. Settable for renders. */
    private var leaving: Track? = null
    private var swapper: ValueAnimator? = null
    private var sameCover = false
    var swap = 1f
        set(value) {
            field = value
            if (value == 1f && swapper != null) leaving = null
            bars.visibility = if (track == null && leaving == null) GONE else VISIBLE
            redraw()
        }

    private val bars = BarsView(context).apply { visibility = GONE }

    /** Everything over the image, as its own layer so that a playing clip can go between the two. */
    private val overlay = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawOverlay(canvas)
    }

    private fun redraw() { invalidate(); overlay.invalidate() }

    init {
        setWillNotDraw(false)
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(bars, LayoutParams((BarsView.WIDTH_DP * dp).toInt(), (BarsView.HEIGHT_DP * dp).toInt()))
    }

    private val clip = ClipPlayer(this)
    /** Photos in strips, while they're on screen or fading. */
    private var strips: StripsView? = null

    private fun addStrips(photo: Photo) {
        removeStrips()
        if (photo.strips != null) strips = StripsView(context, photo).also { addView(it, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
        fadeStrips()
    }

    private fun removeStrips() { strips?.let { removeView(it) }; strips = null }

    private fun fadeStrips() {
        val v = strips ?: return
        v.alpha = if (incoming == null) 1f else if (v.photo === incoming) fade else 1f - fade
    }
    private var current: Photo? = null
    /** How many steps the text has wandered. Starts somewhere new each time. */
    private var wandered = now.toEpochSecond() / 60
    private var incoming: Photo? = null
    private var onFaded: ((Photo) -> Unit)? = null
    private var animator: ValueAnimator? = null

    /** How far the crossfade from the current image to the incoming one has gone, 0 to 1. Settable for renders. */
    var fade = 0f
        set(value) { field = value; fadeStrips(); redraw() }

    /**
     * Shows [photo], crossfading from the one on screen. When the fade ends, the old one is handed to [done] so the
     * caller can recycle it: at most two images are held at once.
     */
    fun show(photo: Photo, animate: Boolean = true, done: (Photo) -> Unit = {}) {
        finishFade()
        clip.stop()
        if (current == null || !animate) {
            current?.let(done)
            current = photo
            addStrips(photo)
            redraw()
            return
        }
        incoming = photo
        onFaded = done
        fade = 0f
        if (photo.strips != null) addStrips(photo)
        // A motion photo comes in as its clip, which ends on the still: showing the still first would give it away.
        val file = photo.clip ?: return startFade(CROSSFADE_MS)
        clip.play(
            file,
            onShowing = { clipLeads = true; startFade(CLIP_FADE_MS) },
            onFailed = { if (clipLeads) { clipLeads = false; redraw() } else if (incoming === photo) startFade(CROSSFADE_MS) },
        )
    }

    /** The incoming image is being shown by its clip, so the still isn't drawn yet. */
    private var clipLeads = false

    private fun startFade(ms: Long) {
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            // The TV's own setting runs animations at double speed. That suits the rest, but a clip's fade has to keep
            // time with the clip.
            val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            duration = if (clipLeads && scale > 0f) (ms / scale).toLong() else ms
            interpolator = if (clipLeads) AccelerateDecelerateInterpolator() else DecelerateInterpolator(1.2f)
            addUpdateListener { fade = it.animatedValue as Float; if (clipLeads) clip.alpha = if (strips != null) 1f else fade }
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

    /** For renders: put [to] partway in over what's on screen. */
    fun showMidFade(to: Photo, progress: Float) { incoming = to; fade = progress }

    private fun finishFade() {
        animator?.let { animator = null; it.removeAllListeners(); it.cancel() }
        val next = incoming ?: return
        val old = current
        current = next
        incoming = null
        wandered++
        if (strips?.photo === old) removeStrips()
        fade = 0f
        if (old != null) onFaded?.invoke(old)
        onFaded = null
        // From here the still waits under the clip, for when it ends.
        if (clipLeads) { clipLeads = false; clip.alpha = 1f }
    }

    /** Everything still held, for the caller to recycle when the dream ends. */
    fun release(): List<Photo> {
        clip.stop()
        removeStrips()
        clipLeads = false
        animator?.let { animator = null; it.removeAllListeners(); it.cancel() }
        return listOfNotNull(current, incoming).also { current = null; incoming = null; redraw() }
    }

    // ---- Paints -------------------------------------------------------------------------------------------------

    private fun text(size: Float, font: Int, color: Int = Color.WHITE) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(font)
        textSize = size * dp
        this.color = color
        shadow(this, 1f)
    }

    // The launcher's fonts: rounded Google Sans Flex for the clock, Manrope for everything else.
    private val clockPaint = text(CLOCK_DP, R.font.gsf_clock).apply {
        letterSpacing = -0.075f
        fontFeatureSettings = "tnum" // digits all as wide as each other, so the colon stays put as they change
    }
    private val datePaint = text(25f, R.font.manrope_500)
    private val tempPaint = text(25f, R.font.manrope_600)
    private val notePaint = text(21f, R.font.manrope_400, 0xC8FFFFFF.toInt())
    private val trackPaint = text(18f, R.font.manrope_600)
    private val artistPaint = text(15f, R.font.manrope_400, 0xC8FFFFFF.toInt())
    private val captionPaint = text(17f, R.font.manrope_500, 0xDDFFFFFF.toInt())
    private val creditPaint = text(14.5f, R.font.manrope_400, 0xC8FFFFFF.toInt())
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint()
    private val topScrimPaint = Paint()
    private val emptyPaint = Paint()
    private val artPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x73FFFFFF }
    private val matrix = Matrix()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Darkens the half where the text sits, so it reads on any image.
        val shades = intArrayOf(0x00000000, 0x55000000, 0xB0000000.toInt())
        val stops = floatArrayOf(0f, 0.45f, 1f)
        scrimPaint.shader = LinearGradient(0f, h * 0.42f, 0f, h.toFloat(), shades, stops, Shader.TileMode.CLAMP)
        topScrimPaint.shader = LinearGradient(0f, h * 0.55f, 0f, 0f, shades, stops, Shader.TileMode.CLAMP)
        emptyPaint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF1B2330.toInt(), 0xFF0B0E14.toInt(), Shader.TileMode.CLAMP)
    }

    // ---- Drawing ------------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val from = current
        val to = incoming
        if (from == null) canvas.drawRect(0f, 0f, w, h, emptyPaint) else drawPhoto(canvas, from, 255)
        // Strips fade themselves, over whatever is drawn here.
        if (to != null && !clipLeads && to.strips == null) drawPhoto(canvas, to, if (from?.strips != null && fade > 0f) 255 else (fade * 255).toInt())
    }

    private fun drawOverlay(canvas: Canvas) {
        val from = current
        val to = incoming
        val here = from?.placement ?: Placement()
        val next = to?.placement ?: here
        val accent = when {
            from == null -> Color.WHITE
            to == null -> from.accent
            else -> ColorUtils.blendARGB(from.accent, to.accent, fade)
        }

        fun shade(paint: Paint, before: Float, after: Float) {
            val strength = before + (after - before) * fade
            paint.alpha = (255 * strength).toInt()
            if (strength > 0f) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
        val playing = if (track != null && (leaving != null || swap == 1f)) 1f else if (track != null) swap else if (leaving != null) 1f - swap else 0f
        /** How much an edge has to be darkened for the text there, if any. */
        fun need(top: Boolean, p: Placement, photo: Photo?) = when {
            p.beside != null -> 0f
            p.clockTop == top || (p.infoTop == top && photo?.caption != null) -> 1f
            p.infoTop == top -> playing
            else -> 0f
        }
        shade(scrimPaint, need(false, here, from), need(false, next, to ?: from))
        shade(topScrimPaint, 0.8f * need(true, here, from), 0.8f * need(true, next, to ?: from))

        // Halfway through the fade, what has to move or change crosses over: it fades out, then in at its new place.
        val late = to != null && fade >= 0.5f
        val place = if (late) next else here
        val crossing = if (to == null) 1f else kotlin.math.abs(fade - 0.5f) * 2
        val clockAlpha = if (here.clockTop == next.clockTop && here.clockRight == next.clockRight && here.beside?.edge == next.beside?.edge) 1f else crossing
        val infoAlpha = if (here.infoRight == next.infoRight && here.infoTop == next.infoTop && here.beside?.edge == next.beside?.edge) 1f else crossing

        // Burn-in: the text wanders a few dp, one step an image, never repeating soon. It glides there during the
        // crossfade, where it isn't noticed, and never while the clock rolls. With no images it goes by the minute.
        val step = if (from == null) now.toEpochSecond() / 60.0 else wandered + if (to != null) fade.toDouble() else 0.0
        val dx = (14 * dp * sin(2 * PI * step / 37)).toFloat()
        val dy = (8 * dp * sin(2 * PI * step / 23)).toFloat()
        val bottom = height - 46 * dp + dy
        val margin = 60 * dp

        val besideEdge = place.beside?.let { it.edge * width + dx }
        val besideRoom = place.beside?.let { it.room * width }

        var clockWidth = 0f
        layer(canvas, clockAlpha) {
            val clockBottom = if (place.clockTop) 46 * dp + clockHeight() + dy else bottom
            clockWidth = drawClock(canvas, besideEdge ?: if (place.clockRight) width - margin + dx else margin + dx, place.clockRight, clockBottom, accent, besideRoom ?: (width - 2 * margin))
        }

        // The rest gets whatever the clock leaves, so long titles shorten rather than run into it.
        val edge = besideEdge ?: if (place.infoRight) width - margin + dx else margin + dx
        val room = besideRoom ?: width - 2 * margin - if (place.clockTop != place.infoTop) 0f else clockWidth + 72 * dp
        val caption = (if (late) to else from)?.caption
        layer(canvas, infoAlpha) {
            // The caption is nearest the screen's edge, so it stays put when the music starts or stops.
            val captionBottom = if (place.infoTop) 46 * dp + dy + captionPaint.textSize * 0.75f + if (caption?.credit != null) 25 * dp else 0f else bottom
            var top = captionBottom
            if (caption != null) top = drawCaption(canvas, caption, edge, place.infoRight, captionBottom, minOf(room, 620 * dp), if (infoAlpha < 1f) 1f else crossing)
            val artBottom = when {
                place.infoTop -> 92 * dp + if (caption != null) captionBottom + 28 * dp else 46 * dp + dy
                caption != null -> top - 34 * dp
                else -> bottom
            }
            drawNowPlaying(canvas, edge, place.infoRight, artBottom, room, accent, infoAlpha)
        }
    }

    /** Draws a group of things faded as one. */
    private inline fun layer(canvas: Canvas, alpha: Float, draw: () -> Unit) {
        val saved = if (alpha < 1f) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (alpha * 255).toInt()) else -1
        draw()
        if (saved >= 0) canvas.restoreToCount(saved)
    }

    private fun drawPhoto(canvas: Canvas, photo: Photo, alpha: Int) {
        val b = photo.bitmap
        val scale = maxOf(width.toFloat() / b.width, height.toFloat() / b.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate((width - b.width * scale) / 2, (height - b.height * scale) / 2)
        bitmapPaint.alpha = alpha
        canvas.drawBitmap(b, matrix, bitmapPaint)
    }

    /** Today's high and low, as "61/46". */
    private fun highLow(high: Int?, low: Int?) = if (high != null && low != null) "$high/$low" else null

    /** The middle of [text]'s ink, from where it's drawn. */
    private fun middle(paint: Paint, text: String): Float {
        paint.getTextBounds(text, 0, text.length, bounds)
        return bounds.exactCenterX()
    }

    private val bounds = android.graphics.Rect()

    /** From the clock's baseline to the weather's last one. */
    private fun weatherHeight() = weather?.let { if (highLow(it.high, it.low) != null) 70 * dp else 46 * dp } ?: 0f

    /** From the top of the date to the last line's baseline. */
    private fun clockHeight() = weatherHeight() + clockPaint.textSize * 0.72f + 26 * dp + datePaint.textSize * 0.72f

    /** Date, clock and weather, stacked up from [bottom], against the left or right [edge]. Returns the width it took. */
    private fun drawClock(canvas: Canvas, edge: Float, toRight: Boolean, bottom: Float, accent: Int, room: Float): Float {
        fun start(width: Float) = if (toRight) edge - width else edge
        val format = if (is24h) TIME_24 else TIME_12
        val time = format.format(now)
        clockPaint.color = accent
        // Without weather the clock takes the bottom line itself.
        val clockBaseline = bottom - weatherHeight()
        val timeWidth = clockPaint.measureText(time)
        fun timeStart(width: Float) = start(width) - if (toRight) 0f else 1 * dp
        val timeLeft = timeStart(timeWidth)
        if (roll == 1f) canvas.drawText(time, timeLeft, clockBaseline, clockPaint)
        else {
            val before = format.format(now.minusMinutes(1))
            drawRoll(canvas, before, time, timeStart(clockPaint.measureText(before)), timeLeft, clockBaseline)
        }

        val date = DATE.format(now)
        val dateWidth = datePaint.measureText(date)
        canvas.drawText(date, start(dateWidth), clockBaseline - clockPaint.textSize * 0.72f - 26 * dp, datePaint)

        // Under the clock: the weather, when there is any.
        val wx = weather ?: return maxOf(timeWidth, dateWidth)
        val icon = 30 * dp
        val sky = sky(wx.code)
        // Fahrenheit and Celsius side by side, a line between them, each over its own high and low.
        val columns = listOfNotNull(
            "${wx.temperature}°${if (wx.celsius != null) "F" else ""}" to highLow(wx.high, wx.low),
            wx.celsius?.let { "${it.temperature}°C" to highLow(it.high, it.low) },
        )
        val widths = columns.map { (temp, range) -> maxOf(tempPaint.measureText(temp), range?.let(artistPaint::measureText) ?: 0f) }
        val columnsAt = icon + 14 * dp
        val gap = 28 * dp
        val noteAt = columnsAt + widths.sum() + gap * (columns.size - 1) + 20 * dp
        // Beside two photos there may not be room for "Storms likely around 12 PM".
        val note = (wx.rain ?: sky.label).let { if (noteAt + notePaint.measureText(it) > room) it.replace("likely ", "") else it }
        val weatherWidth = noteAt + notePaint.measureText(note)
        val left = start(weatherWidth)
        val line = clockBaseline + 46 * dp
        drawSky(canvas, sky, wx.day, left + icon / 2, line - 9 * dp, icon, Color.WHITE, 0xFFFFC94D.toInt())
        var x = left + columnsAt
        columns.forEachIndexed { i, (temp, range) ->
            if (i > 0) canvas.drawRect(x - gap / 2 - 0.75f * dp, line - 19 * dp, x - gap / 2 + 0.75f * dp, bottom, dividerPaint)
            val centre = x + widths[i] / 2
            canvas.drawText(temp, centre - middle(tempPaint, temp), line, tempPaint)
            if (range != null) canvas.drawText(range, centre - middle(artistPaint, range), bottom, artistPaint)
            x += widths[i] + gap
        }
        canvas.drawText(note, left + noteAt, line, notePaint)
        return maxOf(timeWidth, dateWidth, weatherWidth)
    }

    /**
     * The digits that changed roll up into place; the rest stay still. When the time gets wider or narrower, as from
     * 9:59 to 10:00, all of it rolls, colon included: nothing ever slides sideways.
     */
    private fun drawRoll(canvas: Canvas, old: String, new: String, oldLeft: Float, newLeft: Float, baseline: Float) {
        val step = clockPaint.textSize * 0.45f
        val all = old.length != new.length
        fun roll(time: String, other: String, left: Float, y: Float, alpha: Float) {
            for (i in time.indices) if (all || time[i] != other[i]) {
                faded(clockPaint, alpha) { canvas.drawText(time, i, i + 1, left + clockPaint.measureText(time, 0, i), baseline + y, it) }
            }
        }
        roll(old, new, oldLeft, -roll * step, 1f - roll * 1.6f)
        if (!all) for (i in new.indices) if (new[i] == old[i]) {
            canvas.drawText(new, i, i + 1, newLeft + clockPaint.measureText(new, 0, i), baseline, clockPaint)
        }
        roll(new, old, newLeft, (1f - roll) * step, roll * 1.6f - 0.6f)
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

    /** Draws the caption up from [bottom], against the left or right [edge]; returns the top of its first line. */
    private fun drawCaption(canvas: Canvas, caption: Caption, edge: Float, toRight: Boolean, bottom: Float, max: Float, alpha: Float): Float {
        var baseline = bottom
        caption.credit?.let {
            drawLine(canvas, it, edge, toRight, baseline, creditPaint, max, alpha)
            baseline -= 25 * dp
        }
        if (caption.other == null) drawLine(canvas, caption.title, edge, toRight, baseline, captionPaint, max, alpha)
        else {
            // Side by side in the photos' order, a line between them like the temperatures'.
            val gap = 28 * dp
            val each = (max - gap) / 2
            val first = minOf(captionPaint.measureText(caption.title), each)
            val left = if (toRight) edge - first - gap - minOf(captionPaint.measureText(caption.other), each) else edge
            drawLine(canvas, caption.title, left, false, baseline, captionPaint, each, alpha)
            drawLine(canvas, caption.other, left + first + gap, false, baseline, captionPaint, each, alpha)
            val x = left + first + gap / 2
            val full = dividerPaint.alpha
            dividerPaint.alpha = (full * alpha).toInt()
            canvas.drawRect(x - 0.75f * dp, baseline - 14 * dp, x + 0.75f * dp, baseline + 3 * dp, dividerPaint)
            dividerPaint.alpha = full
        }
        return baseline - captionPaint.textSize * 0.75f
    }

    /**
     * The track, or the change from one to the next, in the manner of Material 3 Expressive: the words roll up like the
     * clock's digits, and the new cover arrives small and round, then springs open into a rounded square. What stays the
     * same from one track to the next, such as the cover within an album, stays still.
     */
    private fun drawNowPlaying(canvas: Canvas, edge: Float, toRight: Boolean, bottom: Float, room: Float, accent: Int, alpha: Float) {
        val new = track
        val old = if (swap < 1f) leaving else null
        val seconds = swap * SWAP_MS / 1000f
        val gone = (seconds / 0.22f).coerceIn(0f, 1f)
        val come = ((seconds - 0.16f) / 0.22f).coerceIn(0f, 1f)
        val spring = if (swap == 1f) 1f else spring(seconds - 0.16f)

        val art = 92 * dp
        val artLeft = if (toRight) edge - art else edge
        val top = bottom - art
        if (sameCover && new != null) drawArt(canvas, new.art, artLeft, top, art, accent, 1f, 1f)
        else {
            if (old != null) drawArt(canvas, old.art, artLeft, top, art, accent, 1f - gone, 1f - 0.3f * gone)
            if (new != null) drawArt(canvas, new.art, artLeft, top, art, accent, come, spring)
        }

        // Title and artist beside the art, on the side away from the screen's edge, then the bars beyond the title.
        val textEdge = if (toRight) artLeft - 20 * dp else artLeft + art + 20 * dp
        val max = minOf(340 * dp, room - art - 20 * dp - 40 * dp)
        fun words(t: Track, y: Float, alpha: Float) {
            drawLine(canvas, t.title, textEdge, toRight, y - 3 * dp, trackPaint, max, alpha)
            t.artist?.let { drawLine(canvas, it, textEdge, toRight, y + 20 * dp, artistPaint, max, alpha) }
        }
        val cy = bottom - art / 2
        val step = 22 * dp
        val sameWords = old != null && old.title == new?.title && old.artist == new.artist
        if (sameWords && new != null) words(new, cy, 1f)
        else {
            if (old != null) words(old, cy - step * gone, 1f - gone)
            if (new != null) words(new, cy + step * (1f - spring), come)
        }

        // Moves the bars' view; setting a translation doesn't redraw this one. They slide from one title's end to the next's:
        // out ahead of a longer title, and in only after a longer one has gone, so they never cross the words.
        fun reach(t: Track) = minOf(trackPaint.measureText(t.title), max) + 12 * dp
        val beyond = if (old != null && new != null) {
            val slide = if (reach(new) > reach(old)) spring(seconds) else spring
            reach(old) + (reach(new) - reach(old)) * slide
        } else reach(new ?: old ?: return)
        bars.color = accent
        bars.translationX = if (toRight) textEdge - beyond - bars.width else textEdge + beyond
        bars.translationY = cy - 9 * dp - bars.height / 2f
        bars.alpha = alpha * if (old != null && new != null) 1f else if (new != null) come else 1f - gone
    }

    /** A spring let go at 0 and settling at 1, [t] seconds on: the launcher's, slowed for a bigger, farther screen. */
    private fun spring(t: Float): Float {
        if (t <= 0f) return 0f
        val damping = 0.65f
        val speed = 13f
        val swing = speed * kotlin.math.sqrt(1 - damping * damping)
        return 1f - kotlin.math.exp(-damping * speed * t) * (kotlin.math.cos(swing * t) + damping * speed / swing * kotlin.math.sin(swing * t))
    }

    /** The cover, [open] from 0 (small and round) to 1 (full size, a rounded square); a spring may take it a little past. */
    private fun drawArt(canvas: Canvas, bitmap: Bitmap?, left: Float, top: Float, full: Float, accent: Int, alpha: Float, open: Float) {
        if (alpha <= 0f) return
        val size = full * (0.55f + 0.45f * open)
        val inset = (full - size) / 2
        val x = left + inset
        val y = top + inset
        val corner = (size / 2 + (14 * dp - size / 2) * open).coerceIn(8 * dp, size / 2)
        if (bitmap != null) {
            // Filled with the cover rather than clipped to the shape, which would leave jagged corners.
            matrix.setScale(size / bitmap.width, size / bitmap.height)
            matrix.postTranslate(x, y)
            artPaint.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
            artPaint.alpha = (255 * alpha).toInt()
            canvas.drawRoundRect(x, y, x + size, y + size, corner, corner, artPaint)
            artPaint.shader = null
        } else {
            accentPaint.color = ColorUtils.setAlphaComponent(accent, (0x66 * alpha).toInt())
            canvas.drawRoundRect(x, y, x + size, y + size, corner, corner, accentPaint)
        }
    }

    private fun drawLine(canvas: Canvas, s: String, edge: Float, toRight: Boolean, baseline: Float, paint: TextPaint, max: Float, alpha: Float) {
        val fitted = TextUtils.ellipsize(s, paint, max, TextUtils.TruncateAt.END).toString()
        faded(paint, alpha) { canvas.drawText(fitted, if (toRight) edge - it.measureText(fitted) else edge, baseline, it) }
    }

    companion object {
        const val CROSSFADE_MS = 2_500L
        /** The desktop holds a clip's first frame for 0.7 s (.dev/tv-photos), so it starts moving halfway through this fade; a short one's longer. */
        private const val CLIP_FADE_MS = 1_500L
        private const val ROLL_MS = 800L
        private const val SWAP_MS = 1_000L
        /** Devin wants the clock to take no more than a sixth of the screen: this makes the digits under 90 of its 540 dp. */
        private const val CLOCK_DP = 120f
        private val DATE = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US)
        private val TIME_12 = DateTimeFormatter.ofPattern("h:mm", Locale.US)
        private val TIME_24 = DateTimeFormatter.ofPattern("H:mm", Locale.US)
    }
}
