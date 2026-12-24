package com.fatherman.applock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.hardware.Sensor
import android.hardware.SensorManager
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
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
    // Kept here until Save, so Cancel really changes nothing.
    private var sentence = store.sentence(app)
    private var accuracy = store.accuracy(app)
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
            add(act.words(if (own) "How to open App Lock" else "How to open $name", 24f, bold = true))
            val r = rule()
            add(act.panel {
                add(act.words("To open it you do:", 14f, Look.DIM))
                add(act.words(if (r.groups.isEmpty()) "Nothing picked yet." else r.words(), 18f, bold = true), 4)
            }, 10)
            if (!own && app !in store.apps) add(act.words("Filled in with what you saved last time. Change anything below.", 14f, Look.DIM), 10)
            if (boxes.size > 1) {
                add(act.words("With ${boxes.size} groups, you must finish:", 16f), 18)
                choice(if (boxes.size == 2) "Both groups" else "All groups", "Just one group", every) { every = it }
            }

            boxes.forEachIndexed { i, box ->
                add(act.panel {
                    add(act.words(if (boxes.size > 1) "Group ${i + 1}" else "Ways to open it", 18f, bold = true))
                    if (box.steps.isEmpty()) add(act.words("Nothing picked.", 16f, Look.DIM), 6)
                    for (s in box.steps) {
                        add(act.words(s.title, 16f), 8)
                        add(act.words(s.hint, 14f, Look.DIM))
                    }
                    if (box.steps.size > 1) {
                        add(act.words("In this group you must do:", 16f), 14)
                        choice("Just one of them", "All of them", !box.all) { box.all = !it }
                    }
                    button(if (box.steps.isEmpty()) "Pick ways" else "Change these ways", true, mark = "choose$i") { pickSteps(box) }
                    if (boxes.size > 1) button("Remove this group", mark = "remove$i") {
                        boxes.remove(box)
                        render()
                    }
                }, 14)
            }
            add(act.words("Only for mixes, like (PIN or thumbprint) and math:", 14f, Look.DIM), 18)
            button("Add another group", top = 6, mark = "addbox") {
                val first = boxes[0]
                // A second group only changes something as a mix: (a or b) and (c or d), or (a and b) or (c and d).
                if (boxes.size == 1) every = !first.all
                val box = Box(first.all, emptyList())
                boxes.add(box)
                render()
                pickSteps(box)
            }
            setup(r.steps)
            if (problem.isNotEmpty()) add(act.words(problem, 15f, Look.BAD), 14)
            val keep = context.pill(if (own || app in store.apps) "Save" else "Save and lock $name", true) { save() }
            keep.textSize = 22f
            keep.minHeight = act.dp(76)
            keep.background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), act.box(Look.SAVE, 38), null)
            TestHooks.mark(keep, "save")
            add(keep, 22)
            button("Cancel (change nothing)", mark = "cancel") { done() }
        }
        val y = view.scrollY
        view.removeAllViews()
        view.addView(col)
        view.post { view.scrollY = y }
    }

    private fun LinearLayout.setup(steps: List<Step>) {
        fun note(s: String) = add(act.words(s, 15f, Look.DIM), 14)
        if (Step.SENTENCE in steps) {
            val who = if (own) "App Lock" else name
            note(if (sentence.isBlank()) "Your sentence for $who: not set yet." else "Your sentence for $who: \"$sentence\"\nHow much must be right: $accuracy%")
            button(if (sentence.isBlank()) "Set my sentence" else "Change sentence or percent", top = 8) { askSentence() }
        }
        if (Step.CODE in steps) {
            val saved = store.code.isNotEmpty() && act.has(Manifest.permission.CAMERA)
            note(if (saved) "Code saved (same for every app)." else "Point the camera at any barcode or QR code in another room, for example on a box.")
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
            .setTitle("Tick the ways you want")
            .setMultiChoiceItems(all.map { "${it.title}\n${it.hint}" }.toTypedArray(), on) { _, i, v -> on[i] = v }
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
        e.setText(sentence)
        e.hint = "I know I'm about to doomscroll."
        val label = act.words("How much must be right: $accuracy%", 16f)
        val bar = SeekBar(act)
        bar.max = 50
        bar.progress = accuracy - 50
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                label.text = "How much must be right: ${p + 50}%"
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(act.dp(20), act.dp(8), act.dp(20), 0)
        col.add(e)
        col.add(label, 18)
        col.add(bar, 8)
        col.add(act.words("Slide from 50% to 100%. At 100% every letter must be right.", 13f, Look.DIM), 6)
        dialog?.dismiss()
        dialog = AlertDialog.Builder(act)
            .setTitle("The sentence you will type")
            .setView(col)
            .setPositiveButton("OK") { _, _ ->
                sentence = e.text.toString().replace('\n', ' ').trim()
                accuracy = bar.progress + 50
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
            Step.SENTENCE in r.steps && sentence.isBlank() -> "Set your sentence first, or take that way out."
            Step.CODE in r.steps && (store.code.isEmpty() || !act.has(Manifest.permission.CAMERA)) -> "Save a code first, or take that way out."
            Step.STEPS in r.steps && !act.has(Manifest.permission.ACTIVITY_RECOGNITION) -> "Allow step counting first, or take that way out."
            else -> ""
        }
        if (problem.isNotEmpty()) return render()
        store.setRule(app, r)
        if (Step.SENTENCE in r.steps) store.setSentence(app, sentence, accuracy)
        if (!own) store.apps = store.apps + app
        done()
    }

    fun close() {
        dialog?.dismiss()
        scanner?.stop()
    }
}
