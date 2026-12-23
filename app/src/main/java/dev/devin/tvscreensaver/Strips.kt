package dev.devin.tvscreensaver

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.view.Choreographer
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import java.io.File

private const val COLUMNS = 5
private const val PIXELS_PER_SECOND = 30f // on a 1080-high screen
private const val SECONDS = 68 // a little longer than an image stays, fades included

/** How far down each strip starts, as parts of the screen's height, so that no two line up. */
private val starts = floatArrayOf(0.2f, 0.06f, 0.3f, 0.11f, 0.25f)

private fun gap(width: Int) = width / 80
private fun columnWidth(width: Int) = (width - gap(width) * (COLUMNS + 1)) / COLUMNS
private fun travel(height: Int) = PIXELS_PER_SECOND * SECONDS * height / 1080

/** Many vertical photos at once, in strips across the screen. */
class Strips(val columns: List<List<Bitmap>>) {
    fun recycle() = columns.forEach { c -> c.forEach { it.recycle() } }
}

/**
 * Fills strips with as many of [files] as it takes, in order, or returns null if there aren't enough. The bitmaps live
 * only in graphics memory ([hardware]), rather than there and in the app's, except in tests, which can't draw those.
 */
fun loadStrips(files: List<File>, width: Int, height: Int, hardware: Boolean = true): Photo? {
    val w = columnWidth(width)
    val columns = List(COLUMNS) { mutableListOf<Bitmap>() }
    val left = FloatArray(COLUMNS) { height * (1 + starts[it]) + travel(height) }
    val colours = mutableListOf<Int>()
    var accent = 0
    for (file in files) {
        val c = left.indices.maxBy { left[it] }
        if (left[c] <= 0f) break
        val photo = BitmapFactory.decodeFile(file.path) ?: continue
        val h = photo.height * w / photo.width
        val card = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(w.toFloat() / photo.width, h.toFloat() / photo.height) })
        }
        Canvas(card).drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), w / 10f, w / 10f, paint)
        if (colours.isEmpty()) accent = accentOf(photo)
        if (colours.size < 4) colours += Bitmap.createScaledBitmap(photo, 1, 1, true).getPixel(0, 0)
        photo.recycle()
        columns[c] += (if (hardware) card.copy(Bitmap.Config.HARDWARE, false)?.also { card.recycle() } else null) ?: card
        left[c] -= h + gap(width)
    }
    val strips = Strips(columns)
    if (left.any { it > 0f }) { strips.recycle(); return null }
    // Between the strips: a dark glow of a few of the photos' colours.
    val dots = Bitmap.createBitmap(IntArray(4) { ColorUtils.blendARGB(colours[it % colours.size], 0xFF000000.toInt(), 0.78f) }, 4, 1, Bitmap.Config.ARGB_8888)
    return Photo(Bitmap.createScaledBitmap(dots, 64, 36, true), null, accent, Placement(), strips = strips)
}

/** Draws [photo]'s strips, drifting up and down by turns. Only their positions change, so nothing is drawn anew. */
@SuppressLint("ViewConstructor")
class StripsView(context: Context, val photo: Photo) : FrameLayout(context), Choreographer.FrameCallback {
    private val strips = photo.strips!!
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint()
    private val all = Rect()
    private var began = 0L

    /** How long they've been drifting. Settable for renders. */
    var seconds = 0f
        set(value) { field = value; place() }

    private inner class Column(val photos: List<Bitmap>) : View(context) {
        override fun onDraw(canvas: Canvas) {
            var y = 0f
            for (p in photos) { canvas.drawBitmap(p, 0f, y, paint); y += p.height + gap(this@StripsView.width) }
        }
    }

    init {
        setWillNotDraw(false)
        for (c in strips.columns) addView(Column(c))
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = columnWidth(width)
        for (i in 0 until childCount) {
            val x = gap(width) + i * (w + gap(width))
            getChildAt(i).layout(x, 0, x + w, strips.columns[i].sumOf { it.height + gap(width) })
        }
        all.set(0, 0, width, height)
        // Something is always passing behind the clock, so its corner is darker than the usual shading makes it.
        shade.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0x8C000000.toInt(), 0x64000000, 0x28000000, 0), floatArrayOf(0f, 0.5f, 0.8f, 1f), Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(width * 0.47f, height * 0.52f); postTranslate(width * 0.22f, height * 0.77f) })
        }
        place()
    }

    private fun place() {
        val far = travel(height)
        val gone = (seconds / SECONDS).coerceAtMost(1f) * far
        for (i in 0 until childCount) getChildAt(i).translationY = -starts[i] * height - if (i % 2 == 0) gone else far - gone
    }

    override fun onDraw(canvas: Canvas) = canvas.drawBitmap(photo.bitmap, null, all, paint)

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        canvas.drawRect(0f, height * 0.25f, width * 0.69f, height.toFloat(), shade)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        began = 0
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this)
        super.onDetachedFromWindow()
    }

    override fun doFrame(nanos: Long) {
        if (began == 0L) began = nanos
        seconds = (nanos - began) / 1e9f
        if (seconds < SECONDS) Choreographer.getInstance().postFrameCallback(this)
    }
}
