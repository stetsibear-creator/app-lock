package com.fatherman.applock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View

/** Where to cover, how round its corners are, and an icon on it to leave alone. Screen pixels. */
data class Cover(val area: Rect, val round: Float, val icon: Rect? = null)

/** A rounded "Locked" shape the size of what it hides. */
class CoverView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.SURFACE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Look.TEXT
        textAlign = Paint.Align.CENTER
        textSize = 18f * resources.displayMetrics.scaledDensity
    }

    var cover: Cover? = null
        set(v) {
            field = v
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val c = cover ?: return
        val shape = Path()
        shape.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), c.round, c.round, Path.Direction.CW)
        c.icon?.let {
            val hole = RectF(it)
            hole.offset(-c.area.left.toFloat(), -c.area.top.toFloat())
            val round = hole.width() * 0.35f
            val cut = Path()
            cut.addRoundRect(hole, round, round, Path.Direction.CW)
            shape.op(cut, Path.Op.DIFFERENCE)
        }
        canvas.drawPath(shape, fill)
        if (width > text.measureText("Locked")) {
            canvas.drawText("Locked", width / 2f, height / 2f - (text.ascent() + text.descent()) / 2, text)
        }
    }
}
