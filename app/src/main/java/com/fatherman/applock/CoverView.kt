package com.fatherman.applock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View

/** Something lying on top of what gets covered, which must stay visible. */
data class Hole(val at: Rect, val round: Float)

/**
 * What to cover, in screen pixels. [whole] is the full shape, [area] the part of it that shows.
 * [slant] is how much its top and bottom edges close in towards the right, per pixel.
 */
data class Cover(val area: Rect, val whole: Rect, val round: Float, val holes: List<Hole> = emptyList(), val slant: Float = 0f)

/** A "Locked" shape exactly over what it hides. */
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

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(shape, fill)
        if (width > text.measureText("Locked") * 1.2f && height > text.textSize * 1.5f) {
            canvas.drawText("Locked", width / 2f, height / 2f - (text.ascent() + text.descent()) / 2, text)
        }
    }
}
