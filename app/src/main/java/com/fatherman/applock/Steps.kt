package com.fatherman.applock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import com.fatherman.applock.Look.add
import com.fatherman.applock.Look.box
import com.fatherman.applock.Look.dp
import com.fatherman.applock.Look.pill
import com.fatherman.applock.Look.words
import kotlin.random.Random

/** Lets the automatic tests see what is on screen. Empty in the released app. */
object TestHooks {
    var note: ((String) -> Unit)? = null
    var walk: ((Int) -> Unit)? = null
    var scan: ((String) -> Unit)? = null

    fun mark(v: View, label: String) {
        val n = note ?: return
        v.viewTreeObserver.addOnGlobalLayoutListener {
            val xy = IntArray(2)
            v.getLocationOnScreen(xy)
            if (v.isAttachedToWindow && v.width > 0) n("at|$label|${xy[0] + v.width / 2} ${xy[1] + v.height / 2}")
        }
    }
}

/** Whether this phone can do a way right now. [app] is where its settings are saved, see [wayKey]. */
fun Context.canDo(step: Step, app: String = ""): Boolean = when (step) {
    Step.THUMB -> getSystemService(BiometricManager::class.java).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    Step.PHONE -> getSystemService(BiometricManager::class.java).canAuthenticate(DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
    Step.SENTENCE -> Store(this).sentences(app).isNotEmpty()
    Step.CODE -> Store(this).code(app).isNotEmpty() && has(Manifest.permission.CAMERA)
    Step.STEPS -> has(Manifest.permission.ACTIVITY_RECOGNITION) &&
        (TestHooks.note != null || getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) != null)
    else -> true
}

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** A text box that has to be typed in: pasting and whole chunks at once are thrown out. */
fun typingBox(ctx: Context, onText: (String) -> Unit): EditText {
    val e = object : EditText(ctx) {
        override fun onTextContextMenuItem(id: Int) =
            if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText || id == android.R.id.autofill) false
            else super.onTextContextMenuItem(id)
    }
    e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    e.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    e.isLongClickable = false
    e.setOnDragListener { _, _ -> true }
    e.setTextColor(Look.TEXT)
    e.textSize = 18f
    e.background = ctx.box(Look.SURFACE, 14, Look.EDGE)
    e.setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(12))
    e.addTextChangedListener(object : TextWatcher {
        private var before = ""
        private var undoing = false
        override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {
            if (!undoing) before = s.toString()
        }
        override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable) {
            if (undoing) return
            if (s.length - before.length > 2) {
                undoing = true
                s.replace(0, s.length, before)
                undoing = false
            }
            onText(s.toString())
        }
    })
    TestHooks.mark(e, "box")
    return e
}

fun EditText.openKeyboard() {
    requestFocus()
    postDelayed({ context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0) }, 200)
}

/** The screen for one way. [close] releases timers, sensors and the camera. */
class Challenge(val view: View, val close: () -> Unit = {})

/** Every way except the PIN, thumbprint and phone lock. */
fun challenge(ctx: Context, step: Step, app: String, done: (minutes: Int?) -> Unit): Challenge {
    val col = LinearLayout(ctx)
    col.orientation = LinearLayout.VERTICAL
    col.gravity = Gravity.CENTER_HORIZONTAL
    fun say(s: String, size: Float = 16f, color: Int = Look.DIM) =
        ctx.words(s, size, color).also { it.gravity = Gravity.CENTER }
    fun button(label: String, main: Boolean = false, on: () -> Unit) =
        ctx.pill(label, main, on).also { TestHooks.mark(it, label) }
    var close: () -> Unit = {}
    val store = Store(ctx)
    fun set(n: Num) = store.num(app, n)

    when (step) {
        Step.SENTENCE -> {
            val wanted = Session.sentenceFor(store, app)
            val need = store.accuracy(app)
            val caps = store.option(app, SENTENCE_CAPS) != "0"
            col.add(say("Type this:"))
            val shown = say(wanted, 20f, Look.TEXT)
            col.add(shown, 12)
            // What he has passed turns grey, or red where he typed something else; the letter to type now is a white block.
            fun follow(typed: String) {
                val t = SpannableString(wanted)
                val n = minOf(typed.length, wanted.length)
                val goal = plainText(wanted)
                fun mark(span: Any, from: Int, to: Int) = t.setSpan(span, from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (n > 0) {
                    mark(BackgroundColorSpan(Look.RAISED), 0, n)
                    mark(ForegroundColorSpan(Look.DIM), 0, n)
                }
                for (i in 0 until minOf(n, goal.length)) if (!typed[i].equals(goal[i], ignoreCase = !caps)) {
                    mark(BackgroundColorSpan(Look.OFF), i, i + 1)
                    mark(ForegroundColorSpan(Look.TEXT), i, i + 1)
                }
                if (n < wanted.length) {
                    mark(BackgroundColorSpan(Look.ACCENT), n, n + 1)
                    mark(ForegroundColorSpan(Look.BG), n, n + 1)
                }
                shown.text = t
            }
            follow("")
            val note = say("Type all ${wanted.trim().length} characters, $need% right. " + if (caps) "Capital letters and punctuation count." else "Punctuation counts.", 14f)
            val unlock = button("Unlock", true) { done(null) }
            fun allow(yes: Boolean) {
                unlock.isEnabled = yes
                unlock.alpha = if (yes) 1f else 0.35f
            }
            allow(false)
            val box = typingBox(ctx) {
                follow(plainText(it))
                val right = accuracy(it, wanted, caps)
                // Every character has to be typed, however many mistakes are allowed. Spaces at the end don't count.
                val left = plainText(wanted).trim().length - plainText(it).trimEnd().length
                note.text = when {
                    left > 0 -> "$left more to type"
                    left < 0 -> "${-left} too many"
                    else -> "$right% right. Need $need%."
                }
                allow(left == 0 && right >= need)
            }
            col.add(box, 16)
            col.add(note, 8)
            col.add(unlock, 14, LinearLayout.LayoutParams.WRAP_CONTENT)
            box.openKeyboard()
        }
        Step.LETTERS -> {
            val wanted = (1..set(Num.LETTERS_COUNT)).map { "abcdefghjkmnpqrstuvwxyz".random() }.joinToString("")
            TestHooks.note?.invoke("letters|$wanted")
            col.add(say("Type these letters:"))
            col.add(say(wanted.chunked(4).joinToString("  "), 26f, Look.TEXT), 12)
            col.add(say("No spaces needed.", 14f), 8)
            val box = typingBox(ctx) { if (it.filterNot(Char::isWhitespace).equals(wanted, true)) done(null) }
            col.add(box, 16)
            box.openKeyboard()
        }
        Step.WHY -> {
            val need = set(Num.WHY_LETTERS)
            col.add(say(store.option(app, WHY_QUESTION) ?: WHY_DEFAULT, 20f, Look.TEXT))
            val note = say("Write at least $need letters.", 14f)
            var text = ""
            val box = typingBox(ctx) { text = it }
            col.add(box, 16)
            col.add(note, 8)
            col.add(button("That's why", true) {
                if (text.count(Char::isLetter) >= need) done(null) else note.setTextColor(Look.BAD)
            }, 14, LinearLayout.LayoutParams.WRAP_CONTENT)
            box.openKeyboard()
        }
        Step.MINUTES -> {
            col.add(say("How many minutes?", 20f, Look.TEXT))
            col.add(say("It locks again when the time is up.", 14f), 8)
            for (m in minuteChoices(set(Num.MINUTES_MAX))) {
                col.add(button(if (m == 1) "1 minute" else "$m minutes") { done(m) }, 10)
            }
        }
        Step.WAIT -> {
            var left = set(Num.WAIT_SECONDS)
            val count = say(left.toString(), 56f, Look.TEXT)
            col.add(say("Do you still want to open it?"))
            col.add(count, 12)
            val tick = object : Runnable {
                override fun run() {
                    // Only counts while this screen is being looked at.
                    if (count.hasWindowFocus()) left--
                    count.text = left.toString()
                    if (left <= 0) done(null) else count.postDelayed(this, 1000)
                }
            }
            count.postDelayed(tick, 1000)
            col.keepScreenOn = true
            close = { count.removeCallbacks(tick) }
        }
        Step.MATH -> {
            var solved = 0
            var answer = 0
            var typed = ""
            val total = set(Num.MATH_COUNT)
            val level = store.option(app, MATH_LEVEL)?.toIntOrNull() ?: 1
            val progress = say("Problem 1 of $total", 14f)
            val problem = say("", 30f, Look.TEXT)
            val shown = say(" ", 30f, Look.ACCENT)
            fun next() {
                val a = Random.nextInt(12, 100)
                val b = if (level == 2) Random.nextInt(12, 100) else Random.nextInt(3, 10)
                val c = Random.nextInt(11, 100)
                answer = if (level == 0) a + c else a * b + c
                typed = ""
                problem.text = if (level == 0) "$a + $c" else "$a \u00D7 $b + $c"
                shown.text = " "
                TestHooks.note?.invoke("math|$answer")
            }
            col.add(progress)
            col.add(problem, 8)
            col.add(shown, 8)
            for (line in listOf("123", "456", "789", "<0=")) {
                val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
                for (ch in line) {
                    val label = when (ch) { '<' -> "\u232B"; '=' -> "OK"; else -> ch.toString() }
                    val key = say(label, 22f, if (ch == '=') Look.BG else Look.TEXT)
                    key.background = ctx.box(if (ch == '=') Look.ACCENT else Look.RAISED, 30)
                    key.setOnClickListener {
                        when (ch) {
                            '<' -> typed = typed.dropLast(1)
                            '=' -> if (typed.toIntOrNull() == answer) {
                                solved++
                                if (solved == total) return@setOnClickListener done(null)
                                progress.text = "Problem ${solved + 1} of $total"
                                next()
                            } else {
                                progress.text = "Not right. Here is a new one (${solved + 1} of $total)."
                                next()
                            }
                            else -> if (typed.length < 5) typed += ch
                        }
                        shown.text = typed.ifEmpty { " " }
                    }
                    TestHooks.mark(key, "math$ch")
                    row.addView(key, LinearLayout.LayoutParams(ctx.dp(72), ctx.dp(58)).also { it.setMargins(ctx.dp(8), 0, ctx.dp(8), 0) })
                }
                col.add(row, 10)
            }
            next()
        }
        Step.MEMORY -> {
            val note = say("Watch the lit squares.", 18f, Look.TEXT)
            col.add(note)
            val grid = GridLayout(ctx).apply { columnCount = 4 }
            val squares = set(Num.MEMORY_SQUARES)
            val look = set(Num.MEMORY_SECONDS) * 1000L
            var wanted = setOf<Int>()
            val picked = HashSet<Int>()
            var open = false
            val tiles = List(16) { i ->
                View(ctx).also { t ->
                    t.contentDescription = "Square ${i + 1}"
                    TestHooks.mark(t, "tile$i")
                    grid.addView(t, GridLayout.LayoutParams().apply {
                        width = ctx.dp(66)
                        height = ctx.dp(66)
                        setMargins(ctx.dp(5), ctx.dp(5), ctx.dp(5), ctx.dp(5))
                    })
                }
            }
            fun paint(lit: Set<Int>) = tiles.forEachIndexed { i, t ->
                t.background = ctx.box(if (i in lit) Look.ACCENT else Look.RAISED, 12)
            }
            val hide = Runnable {
                paint(emptySet())
                open = true
                note.text = "Now tap the $squares squares that were lit."
            }
            val show = Runnable {
                wanted = (0 until 16).shuffled().take(squares).toSet()
                picked.clear()
                TestHooks.note?.invoke("tiles|${wanted.joinToString(" ")}")
                paint(wanted)
                note.text = "Watch the lit squares."
                grid.postDelayed(hide, look)
            }
            tiles.forEachIndexed { i, t ->
                t.setOnClickListener {
                    if (!open) return@setOnClickListener
                    if (i !in wanted) {
                        open = false
                        note.text = "Not one of them. New pattern coming."
                        grid.postDelayed(show, 1200)
                    } else {
                        picked.add(i)
                        paint(picked)
                        if (picked.size == wanted.size) {
                            open = false
                            done(null)
                        }
                    }
                }
            }
            paint(emptySet())
            col.add(grid, 16, LinearLayout.LayoutParams.WRAP_CONTENT)
            grid.postDelayed(show, 800)
            close = {
                grid.removeCallbacks(show)
                grid.removeCallbacks(hide)
            }
        }
        Step.STEPS -> {
            var taken = 0
            val goal = set(Num.WALK_STEPS)
            col.add(say("Walk $goal steps with the phone.", 18f, Look.TEXT))
            val count = say("0 / $goal", 48f, Look.TEXT)
            col.add(count, 16)
            col.add(say("Keep this screen open while you walk.", 14f), 8)
            fun walked(n: Int) {
                if (taken >= goal) return
                taken = minOf(goal, taken + n)
                count.text = "$taken / $goal"
                if (taken >= goal) done(null)
            }
            val sensors = ctx.getSystemService(SensorManager::class.java)
            val listener = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) = walked(1)
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            sensors.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.let {
                sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
            }
            TestHooks.walk = ::walked
            col.keepScreenOn = true
            close = {
                sensors.unregisterListener(listener)
                TestHooks.walk = null
            }
        }
        Step.CODE -> {
            val saved = store.code(app)
            col.add(say("Go scan the code you saved.", 18f, Look.TEXT))
            val note = say("Hold it steady inside the picture.", 14f)
            val scanner = CodeScanner(ctx) {
                if (it == saved) done(null) else note.text = "That is a different code."
            }
            col.add(scanner, 16, ctx.dp(270))
            col.add(note, 8)
            col.keepScreenOn = true
            close = scanner::stop
        }
        Step.PIN, Step.THUMB, Step.PHONE -> {}
    }
    return Challenge(col, close)
}
