package com.fatherman.applock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.hardware.Sensor
import android.hardware.SensorManager
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.fatherman.applock.Look.add
import com.fatherman.applock.Look.box
import com.fatherman.applock.Look.dp
import com.fatherman.applock.Look.panel
import com.fatherman.applock.Look.pill
import com.fatherman.applock.Look.words

/** Where he picks what it takes to open one app (or App Lock itself). */
class Editor(private val act: Activity, private val app: String, private val name: String, private val done: () -> Unit) {
    private class Box(var all: Boolean, var steps: List<Step>)

    private val store = Store(act)
    private val own = app == act.packageName
    private var every: Boolean
    private val boxes: MutableList<Box>
    private var dialog: AlertDialog? = null
    private var scanner: CodeScanner? = null
    private var problem = ""
    val view = ScrollView(act)

    init {
        val start = if (app in store.apps || own) store.rule(app) else store.lastRule
        every = start.all
        boxes = start.groups.map { Box(it.all, it.steps) }.toMutableList()
        view.setBackgroundColor(Look.BG)
        render()
    }

    private fun rule() = Rule(every, boxes.map { Group(it.all, it.steps) }.filter { it.steps.isNotEmpty() })

    private fun LinearLayout.button(label: String, main: Boolean = false, top: Int = 10, mark: String = label, on: () -> Unit) {
        val b = context.pill(label, main, on)
        TestHooks.mark(b, mark)
        add(b, top)
    }

    private fun LinearLayout.choice(first: String, second: String, firstOn: Boolean, pick: (Boolean) -> Unit) {
        val row = LinearLayout(context)
        for ((i, label) in listOf(first, second).withIndex()) {
            val mine = i == 0
            val b = context.pill(label, mine == firstOn) {
                pick(mine)
                render()
            }
            b.textSize = 14f
            TestHooks.mark(b, label)
            row.addView(b, LinearLayout.LayoutParams(0, act.dp(50), 1f).also { if (i > 0) it.marginStart = act.dp(8) })
        }
        add(row, 10)
    }

    fun render() {
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(act.dp(18), act.dp(18), act.dp(18), act.dp(32))
        with(col) {
            add(act.words(if (own) "App Lock opens after" else "$name opens after", 24f, bold = true))
            val r = rule()
            add(act.words(if (r.groups.isEmpty()) "Nothing picked yet." else r.words(), 17f, Look.GOOD), 6)
            if (boxes.size > 1) choice("Every box", "Any one box", every) { every = it }

            boxes.forEachIndexed { i, box ->
                add(act.panel {
                    add(act.words("Box ${i + 1}", 18f, bold = true))
                    add(act.words(if (box.steps.isEmpty()) "Empty" else box.steps.joinToString("\n") { it.title }, 16f, Look.DIM), 4)
                    if (box.steps.size > 1) choice("Any one of these", "All of these", !box.all) { box.all = !it }
                    button("Choose ways", true, mark = "choose$i") { pickSteps(box) }
                    if (boxes.size > 1) button("Remove this box", mark = "remove$i") {
                        boxes.remove(box)
                        render()
                    }
                }, 14)
            }
            button("Add another box (for and / or mixes)", top = 14, mark = "addbox") {
                val first = boxes[0]
                // A second box only changes something as a mix: (a or b) and (c or d), or (a and b) or (c and d).
                if (boxes.size == 1) every = !first.all
                val box = Box(first.all, emptyList())
                boxes.add(box)
                render()
                pickSteps(box)
            }
            setup(r.steps)
            if (problem.isNotEmpty()) add(act.words(problem, 15f, Look.BAD), 14)
            button(if (own || app in store.apps) "Save" else "Lock $name", true, 18, "save") { save() }
            button("Cancel", mark = "cancel") { done() }
        }
        val y = view.scrollY
        view.removeAllViews()
        view.addView(col)
        view.post { view.scrollY = y }
    }

    private fun LinearLayout.setup(steps: List<Step>) {
        fun note(s: String) = add(act.words(s, 15f, Look.DIM), 14)
        if (Step.SENTENCE in steps) {
            val s = store.sentence
            note(if (s.isBlank()) "Your sentence: not set yet." else "Your sentence: \"$s\"")
            button(if (s.isBlank()) "Set my sentence" else "Change my sentence", top = 8) { askSentence() }
        }
        if (Step.CODE in steps) {
            val saved = store.code.isNotEmpty() && act.has(Manifest.permission.CAMERA)
            note(if (saved) "Code saved." else "Point the camera at any barcode or QR code in another room, for example on a box.")
            button(if (saved) "Save a different code" else "Save a code", top = 8) { saveCode() }
        }
        if (Step.STEPS in steps) {
            if (!act.has(Manifest.permission.ACTIVITY_RECOGNITION)) {
                button("Allow step counting", top = 14) {
                    act.requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 1)
                }
            } else if (act.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) == null) {
                note("This phone has no step counter, so the app PIN is asked instead.")
            }
        }
        if (Step.THUMB in steps && !act.canDo(Step.THUMB)) note("No thumbprint is set up on this phone, so the app PIN is asked instead.")
        if (Step.PHONE in steps && !act.canDo(Step.PHONE)) note("This phone has no screen lock, so the app PIN is asked instead.")
    }

    private fun pickSteps(box: Box) {
        val all = Step.values()
        val on = BooleanArray(all.size) { all[it] in box.steps }
        dialog?.dismiss()
        dialog = AlertDialog.Builder(act)
            .setTitle("Ways in this box")
            .setMultiChoiceItems(all.map { it.title }.toTypedArray(), on) { _, i, v -> on[i] = v }
            .setPositiveButton("Done") { _, _ ->
                box.steps = all.filterIndexed { i, _ -> on[i] }
                if (box.steps.isEmpty() && boxes.size > 1) boxes.remove(box)
                problem = ""
                render()
            }
            .setNegativeButton("Cancel") { _, _ ->
                if (box.steps.isEmpty() && boxes.size > 1) boxes.remove(box)
                render()
            }
            .setCancelable(false)
            .show()
    }

    private fun askSentence() {
        val e = EditText(act)
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        e.setText(store.sentence)
        e.hint = "I know I'm about to doomscroll."
        dialog?.dismiss()
        dialog = AlertDialog.Builder(act)
            .setTitle("The sentence you will type")
            .setView(e)
            .setPositiveButton("Save") { _, _ ->
                store.sentence = e.text.toString().replace('\n', ' ').trim()
                problem = ""
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveCode() {
        if (!act.has(Manifest.permission.CAMERA)) return act.requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(act.dp(20), act.dp(20), act.dp(20), act.dp(12))
        col.background = act.box(Look.SURFACE, 24)
        col.add(act.words("Scan the code to save", 18f, bold = true).also { it.gravity = Gravity.CENTER })
        val cam = CodeScanner(act) {
            store.code = it
            problem = ""
            dialog?.dismiss()
            render()
        }
        scanner = cam
        col.add(cam, 14, act.dp(260))
        col.add(act.pill("Cancel") { dialog?.dismiss() }, 14)
        dialog?.dismiss()
        dialog = AlertDialog.Builder(act).setView(col).create().also {
            it.window?.setBackgroundDrawableResource(android.R.color.transparent)
            it.setOnDismissListener { cam.stop() }
            it.show()
        }
    }

    private fun save() {
        val r = rule()
        problem = when {
            r.groups.isEmpty() -> "Pick at least one way first."
            Step.SENTENCE in r.steps && store.sentence.isBlank() -> "Set your sentence first, or take that way out."
            Step.CODE in r.steps && (store.code.isEmpty() || !act.has(Manifest.permission.CAMERA)) -> "Save a code first, or take that way out."
            Step.STEPS in r.steps && !act.has(Manifest.permission.ACTIVITY_RECOGNITION) -> "Allow step counting first, or take that way out."
            else -> ""
        }
        if (problem.isNotEmpty()) return render()
        store.setRule(app, r)
        if (!own) store.apps = store.apps + app
        done()
    }

    fun close() {
        dialog?.dismiss()
        scanner?.stop()
    }
}
