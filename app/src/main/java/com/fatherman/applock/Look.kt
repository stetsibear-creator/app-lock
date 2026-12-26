package com.fatherman.applock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Colors and shared pieces of every screen. */
object Look {
    const val EDGE = 0xFF454545.toInt()
    const val BG = 0xFF000000.toInt()
    const val SURFACE = 0xFF141414.toInt()
    const val RAISED = 0xFF262626.toInt()
    const val ACCENT = 0xFFFFFFFF.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val DIM = 0xFFA8A8A8.toInt()
    const val GOOD = 0xFFFFFFFF.toInt()
    const val BAD = 0xFFFFFFFF.toInt()
    const val SAVE = 0xFF2ECC71.toInt()
    const val ON = 0xFF2ECC71.toInt()
    const val WARN = 0xFFFF9F1C.toInt()
    const val OFF = 0xFFE5484D.toInt()

    fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun Context.box(color: Int, radius: Int, edge: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (edge != 0) setStroke(dp(1), edge)
    }

    fun Context.words(s: String, size: Float = 16f, color: Int = TEXT, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun Context.pill(s: String, main: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        textSize = 16f
        stateListAnimator = null
        minHeight = dp(50)
        setPadding(dp(18), dp(8), dp(18), dp(8))
        paintPill(this, main)
        setOnClickListener { onClick() }
    }

    fun paintPill(b: Button, main: Boolean) {
        val c = b.context
        b.setTextColor(if (main) BG else TEXT)
        b.background = RippleDrawable(
            ColorStateList.valueOf(0x44FFFFFF), c.box(if (main) ACCENT else RAISED, 26, if (main) 0 else EDGE), null
        )
    }

    fun Context.panel(build: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(SURFACE, 22)
        setPadding(dp(18), dp(16), dp(18), dp(18))
        build()
    }

    fun LinearLayout.add(v: View, top: Int = 0, width: Int = LinearLayout.LayoutParams.MATCH_PARENT) {
        addView(v, LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT).also {
            it.topMargin = context.dp(top)
            it.gravity = Gravity.CENTER_HORIZONTAL
        })
    }
}

/** A switch: green when on, red when off. */
class Toggle(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var isOn = false
        set(v) {
            field = v
            stateDescription = if (v) "On" else "Off"
            invalidate()
        }

    init {
        isClickable = true
        isOn = false
    }

    private fun d(v: Int) = v * resources.displayMetrics.density

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(d(64).toInt(), d(48).toInt())

    override fun onDraw(c: Canvas) {
        val left = (width - d(54)) / 2
        val top = (height - d(30)) / 2
        paint.color = if (isOn) Look.ON else Look.OFF
        c.drawRoundRect(left, top, left + d(54), top + d(30), d(15), d(15), paint)
        paint.color = Look.TEXT
        c.drawCircle(if (isOn) left + d(39) else left + d(15), top + d(15), d(12), paint)
    }
}
