package com.fatherman.applock

import android.content.Context
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.TextView
import com.fatherman.applock.Look.add
import com.fatherman.applock.Look.box
import com.fatherman.applock.Look.dp
import com.fatherman.applock.Look.words

/** Four dots over a number pad. Calls [onPin] when four digits are in. */
class PinPad(ctx: Context, private val onPin: (String) -> Unit) : LinearLayout(ctx) {
    private var typed = ""
    private val dots: List<TextView>

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        dots = List(4) {
            TextView(ctx).also { d ->
                row.addView(d, LayoutParams(ctx.dp(16), ctx.dp(16)).also { it.setMargins(ctx.dp(9), 0, ctx.dp(9), 0) })
            }
        }
        add(row)
        listOf("123", "456", "789", " 0<").forEachIndexed { i, line ->
            val r = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
            for (c in line) {
                val key = ctx.words(if (c == '<') "\u232B" else c.toString(), 26f)
                key.gravity = Gravity.CENTER
                if (c != ' ') {
                    key.background = ctx.box(Look.RAISED, 36)
                    key.contentDescription = if (c == '<') "Delete" else c.toString()
                    TestHooks.mark(key, "key$c")
                    key.setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        press(c)
                    }
                }
                r.addView(key, LayoutParams(ctx.dp(72), ctx.dp(72)).also { it.setMargins(ctx.dp(10), 0, ctx.dp(10), 0) })
            }
            add(r, if (i == 0) 26 else 14)
        }
        draw()
    }

    fun clear() {
        typed = ""
        draw()
    }

    fun key(code: Int): Boolean {
        when (code) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> press('0' + (code - KeyEvent.KEYCODE_0))
            KeyEvent.KEYCODE_DEL -> press('<')
            else -> return false
        }
        return true
    }

    private fun press(c: Char) {
        if (!isEnabled) return
        if (c == '<') typed = typed.dropLast(1) else if (typed.length < 4) typed += c
        draw()
        if (typed.length == 4) {
            val pin = typed
            // Lets the last dot show before the answer.
            postDelayed({ if (typed == pin) { clear(); onPin(pin) } }, 90)
        }
    }

    private fun draw() = dots.forEachIndexed { i, d ->
        d.background = context.box(if (i < typed.length) Look.ACCENT else Look.BG, 8, Look.ACCENT)
    }
}
