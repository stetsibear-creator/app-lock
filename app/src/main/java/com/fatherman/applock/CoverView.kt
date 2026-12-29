package com.fatherman.applock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View

/** Something lying on top of what gets covered, which must stay visible. */
data class Hole(val at: Rect, val round: Float)

/** The app's real last screen, for one that is not locked. [at] is its card, [skip] what the card cuts off at the top. */
data class Picture(val image: Bitmap, val at: Rect, val skip: Float)

/**
 * What to cover, in screen pixels. [whole] is the full shape, [area] the part of it that shows.
 * [slant] is how much its top and bottom edges close in towards the right, per pixel.
 */
data class Cover(val area: Rect, val whole: Rect, val round: Float, val holes: List<Hole> = emptyList(), val slant: Float = 0f, val picture: Picture? = null, val badge: Bitmap? = null)

/** "Locked", or the real picture of an app that is not, exactly in the shape of its card. */
class CoverView(context: Context, val cover: Cover) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.SURFACE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Look.TEXT
        textAlign = Paint.Align.CENTER
        textSize = 18f * resources.displayMetrics.scaledDensity
    }

    private val shape = Path().also { p ->
        val w = RectF(cover.whole)
        p.addRoundRect(w, cover.round, cover.round, Path.Direction.CW)
        if (cover.slant > 0f) {
            val drop = w.width() * cover.slant
            val edge = Path()
            edge.moveTo(w.left, w.top)
            edge.lineTo(w.right, w.top + drop)
            edge.lineTo(w.right, w.bottom - drop)
            edge.lineTo(w.left, w.bottom)
            edge.close()
            p.op(edge, Path.Op.INTERSECT)
        }
        for (h in cover.holes) {
            val cut = Path()
            cut.addRoundRect(RectF(h.at), h.round, h.round, Path.Direction.CW)
            p.op(cut, Path.Op.DIFFERENCE)
        }
        p.offset(-cover.area.left.toFloat(), -cover.area.top.toFloat())
    }

    private fun draw(p: Picture, canvas: Canvas) {
        val image = if (canvas.isHardwareAccelerated) p.image else p.image.copy(Bitmap.Config.ARGB_8888, false) ?: return
        val at = RectF(p.at)
        val drop = at.width() * cover.slant
        val tilt = Matrix()
        tilt.setPolyToPoly(
            floatArrayOf(at.left, at.top, at.right, at.top, at.right, at.bottom, at.left, at.bottom), 0,
            floatArrayOf(at.left, at.top, at.right, at.top + drop, at.right, at.bottom - drop, at.left, at.bottom), 0, 4
        )
        val size = at.width() / image.width
        canvas.save()
        canvas.clipPath(shape)
        canvas.translate(-cover.area.left.toFloat(), -cover.area.top.toFloat())
        canvas.concat(tilt)
        val top = at.top - p.skip * image.height * size
        canvas.drawBitmap(image, null, RectF(at.left, top, at.right, top + image.height * size), smooth)
        canvas.restore()
    }

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun paint(canvas: Canvas) = onDraw(canvas)

    override fun onDraw(canvas: Canvas) {
        cover.badge?.let {
            canvas.drawBitmap(it, (cover.whole.left - cover.area.left).toFloat(), (cover.whole.top - cover.area.top).toFloat(), smooth)
            return
        }
        cover.picture?.let { return draw(it, canvas) }
        canvas.drawPath(shape, fill)
        if (width > text.measureText("Locked") * 1.2f && height > text.textSize * 1.5f) {
            canvas.drawText("Locked", width / 2f, height / 2f - (text.ascent() + text.descent()) / 2, text)
        }
    }
}
