package com.fatherman.applock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.hardware.Sensor
import android.hardware.SensorManager
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.fatherman.applock.Look.add
import com.fatherman.applock.Look.box
import com.fatherman.applock.Look.dp
import com.fatherman.applock.Look.pill
import com.fatherman.applock.Look.words
import java.util.Calendar

/**
 * The settings for one app (or App Lock itself). Laid out like the phone's own settings: a main page,
 * a page to pick options, and a page per option. Nothing is saved until the green button.
 */
class Editor(private val act: Activity, private val app: String, private val name: String, private val done: () -> Unit) {
    /** One step, with its own settings for each option in it. */
    private class Box(var steps: List<Step>, val id: Int, var after: Int, val key: String) {
        /** Ids of the saved sentences ticked for this step. */
        var picked = emptySet<String>()
        var percent = 100
        var code = ""
        val changed = HashMap<String, String>()
        /** Its "When it's needed" part is open. */
        var timing = false
        /** Added just now, so nothing is saved for it yet. */
        var isNew = false
    }

    private val store = Store(act)
    private val own = app == act.packageName
    /** Turning a lock on, new or again: it always starts from the same settings. */
    private val starting = !own && app !in store.apps

    init {
        if (starting) store.forget(app)
    }
    private val boxes: MutableList<Box>
    private var relock = store.relock(app)
    private var notes = store.hidesNotes(app)
    private var previews = store.hidesPreview(app)
    private var floating = store.hidesFloating(app)
    private var widgets = store.hidesWidgets(app)
    private var disguise = store.disguise(app)
    /** Which list is open in the disguise card: "picture", "style" or neither. */
    private var choosing = ""
    private var pinProblem = ""
    private var resetAt = store.reset(app)
    private val savedIds: List<Int>
    private var lastId: Int

    private var picking: Box? = null
    private var way: Step? = null
    private var mainY = 0
    private var fresh = false
    /** The "Lock it again" drop-down is open. */
    private var locking = false

    private var dialog: android.app.Dialog? = null
    private var scanner: CodeScanner? = null
    private var problem = ""
    val view = ScrollView(act)

    init {
        val start = store.rule(app)
        boxes = start.groups.map { g ->
            val key = wayKey(app, g.id)
            Box(g.steps, g.id, g.after, key).also {
                it.picked = store.picked(key)
                it.percent = store.accuracy(key)
                it.code = if (starting) "" else store.code(key)
            }
        }.toMutableList()
        savedIds = start.groups.map { it.id }
        lastId = savedIds.maxOrNull() ?: 0
        view.setBackgroundColor(Look.BG)
        render()
    }

    private fun rule() = Rule(boxes.map { Group(it.steps, it.id, it.after) }.filter { it.steps.isNotEmpty() })

    private fun Box.option(id: String) = changed[id] ?: if (isNew) null else store.option(key, id)
    private fun Box.num(n: Num) = n.read(option(n.name))

    fun render() {
        val y = if (fresh) 0 else view.scrollY
        fresh = false
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(act.dp(16), act.dp(12), act.dp(16), act.dp(32))
        val pick = picking
        val one = way
        when {
            one != null && pick != null -> col.wayPage(pick, one)
            pick != null -> col.pickPage(pick)
            else -> col.mainPage()
        }
        view.removeAllViews()
        view.addView(col)
        view.post { view.scrollY = y }
    }

    /** True if Back only had to close an inner page. */
    fun back(): Boolean {
        if (way == null && picking == null) return false
        closePage()
        return true
    }

    private fun closePage() {
        val pick = picking
        if (way == null && pick != null && pick.steps.isEmpty() && boxes.size > 1) boxes.remove(pick)
        way = null
        picking = null
        render()
        view.post { view.scrollY = mainY }
    }

    private fun openPage(pick: Box? = null, one: Step? = null) {
        mainY = view.scrollY
        picking = pick
        way = one
        problem = ""
        fresh = true
        render()
    }

    // ---- The pages ----

    private fun LinearLayout.mainPage() {
        header(if (own) "App Lock" else name, null, icon = true) { done() }
        add(act.words(rule().words { id -> texts(boxes.first { it.id == id }) }, 15f), 10)

        section("Steps to open it")
        boxes.forEachIndexed { i, b ->
            if (i > 0) between("and")
            card { step(i, b) }
        }
        wide("Add a step", "addbox", 12) {
            lastId++
            val b = Box(emptyList(), lastId, 0, wayKey(app, lastId))
            b.isNew = true
            boxes.add(b)
            openPage(pick = b)
        }

        if (!own) {
            section("Daily use")
            card {
                row("Used today", null, act.words(spent((Session.usedMs(store, app) / 60_000L).toInt()), 17f, bold = true))
                line()
                row("New day starts at", null, act.words(clock(resetAt), 17f, bold = true), "resetAt") { pickReset() }
            }
        }

        if (own) {
            add(act.words("App Lock always locks as soon as you leave it.", 14f, Look.DIM), 18)
        } else {
            card {
                row("When it locks again", relockWords(), act.words(if (locking) "\u25B4" else "\u25BE", 22f, Look.DIM), "relock") {
                    locking = !locking
                    render()
                }
                if (!locking) return@card
                line()
                timing("After I leave it", "I haven't been back to it", relock.leave, 5) { relock = relock.copy(leave = it) }
                line()
                timing("After I swipe it away", "From the recent apps screen. It may miss sometimes.", relock.swipe, 0) { relock = relock.copy(swipe = it) }
                line()
                timing("After the phone locks", "Screen off", relock.screen, 0) { relock = relock.copy(screen = it) }
                add(act.words("Whichever happens first locks it.", 14f, Look.DIM), 8)
            }
            section("What to hide while it's locked")
            card {
                checkbox("Recent apps preview", "Its card says \"Locked\"", "previews", previews) { previews = !previews }
                line()
                checkbox("Notifications", "They say only \"Locked app\", or its fake name", "notes", notes) { notes = !notes }
                line()
                checkbox("Home screen widgets", "They say \"Locked\"", "widgets", widgets) { widgets = !widgets }
                line()
                checkbox("Floating video", "The small window that stays on top of other apps", "floating", floating) { floating = !floating }
            }
            section("Disguise")
            card { disguiseCard() }
        }

        if (problem.isNotEmpty()) add(act.words(problem, 16f, Look.OFF), 14)
        val keep = act.pill(if (own || app in store.apps) "Save" else "Save and lock $name", true) { save() }
        keep.textSize = 22f
        keep.minHeight = act.dp(76)
        keep.background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), act.box(Look.SAVE, 38), null)
        TestHooks.mark(keep, "save")
        add(keep, 22)
        wide("Cancel", "cancel", 10) { done() }
    }

    private fun LinearLayout.disguiseCard() {
        switchRow("Disguise this app", disguise.on) {
            disguise = disguise.copy(on = it)
            choosing = ""
        }
        if (!disguise.on) return
        line()
        val sample = ImageView(act)
        sample.setImageBitmap(Disguise.draw(act, disguise.picture, disguise.style, act.dp(64)))
        sample.contentDescription = "How it will look"
        add(sample, 14, act.dp(64))
        add(act.words(disguise.name.ifBlank { "No name yet" }, 14f, if (disguise.name.isBlank()) Look.DIM else Look.TEXT).also { it.gravity = Gravity.CENTER }, 6)

        add(act.words("Name", 14f, Look.DIM), 10)
        val field = act.words(disguise.name.ifBlank { "Type a name" }, 17f, if (disguise.name.isBlank()) Look.DIM else Look.TEXT)
        field.background = act.box(Look.BG, 14, Look.EDGE)
        field.setPadding(act.dp(14), act.dp(12), act.dp(14), act.dp(12))
        field.setOnClickListener {
            askText("Name it goes by", disguise.name, false) { disguise = disguise.copy(name = it) }
        }
        TestHooks.mark(field, "dname")
        add(field, 4)

        fun open(id: String, title: String, now: String) {
            row(title, now, act.words(if (choosing == id) "\u25B4" else "\u25BE", 22f, Look.DIM), id) {
                choosing = if (choosing == id) "" else id
                render()
            }
        }
        open("picture", "Picture", Disguise.picture(disguise.picture).title)
        if (choosing == "picture") tiles(Disguise.PICTURES.map { it.id to it.title }, disguise.picture, { it to disguise.style }) {
            disguise = disguise.copy(picture = it)
        }
        line()
        open("style", "Style", Disguise.STYLES.first { it.id == disguise.style }.title)
        if (choosing == "style") tiles(Disguise.STYLES.map { it.id to it.title }, disguise.style, { disguise.picture to it }) {
            disguise = disguise.copy(style = it)
        }

        val there = Disguise.onHome(act, app)
        wide(if (there) "Update home screen icon" else "Add home screen icon", "pin", 10) {
            pinProblem = when {
                disguise.name.isBlank() -> "Type a name for the disguise first."
                there -> { Disguise.refresh(act, app, disguise); "" }
                !Disguise.addToHome(act, app, disguise) -> "This home screen can't add icons."
                else -> ""
            }
            if (there && pinProblem.isEmpty()) Toast.makeText(act, "Home screen icon updated", Toast.LENGTH_SHORT).show()
            render()
        }
        if (pinProblem.isNotEmpty()) add(act.words(pinProblem, 14f, Look.OFF), 6)
    }

    /** Four to a row. Each is an id and its name; [look] gives the picture and style to draw it with. */
    private fun LinearLayout.tiles(all: List<Pair<String, String>>, picked: String, look: (String) -> Pair<String, String>, pick: (String) -> Unit) {
        val grid = LinearLayout(act)
        grid.orientation = LinearLayout.VERTICAL
        grid.background = act.box(Look.BG, 14, Look.EDGE)
        grid.setPadding(act.dp(6), act.dp(6), act.dp(6), act.dp(6))
        for (four in all.chunked(4)) {
            val r = LinearLayout(act)
            for (i in 0 until 4) {
                val cell = LinearLayout(act)
                cell.orientation = LinearLayout.VERTICAL
                cell.gravity = Gravity.CENTER_HORIZONTAL
                cell.setPadding(0, act.dp(8), 0, act.dp(6))
                four.getOrNull(i)?.let { (id, title) ->
                    val (picture, style) = look(id)
                    val image = ImageView(act)
                    image.setImageBitmap(Disguise.draw(act, picture, style, act.dp(48)))
                    cell.addView(image, LinearLayout.LayoutParams(act.dp(48), act.dp(48)))
                    val words = act.words(title, 12f, if (id == picked) Look.TEXT else Look.DIM)
                    words.gravity = Gravity.CENTER
                    cell.addView(words, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    if (id == picked) cell.background = act.box(Look.RAISED, 12, Look.TEXT)
                    cell.contentDescription = title
                    cell.setOnClickListener {
                        pick(id)
                        choosing = ""
                        render()
                    }
                }
                r.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
            grid.addView(r)
        }
        add(grid, 4)
    }

    private fun LinearLayout.pickPage(b: Box) {
        header("Step ${boxes.indexOf(b) + 1}", "Pick one or more. When it opens, any one is enough.") { closePage() }
        val kinds = listOf(
            "Prove it's you" to listOf(Step.PIN, Step.THUMB, Step.PHONE),
            "Slow down" to listOf(Step.WAIT, Step.WHY, Step.MINUTES, Step.SENTENCE),
            "Do a task" to listOf(Step.MATH, Step.MEMORY, Step.LETTERS, Step.STEPS, Step.CODE)
        )
        for ((kind, steps) in kinds) {
            section(kind)
            card {
                steps.forEachIndexed { i, s ->
                    if (i > 0) line()
                    val on = s in b.steps
                    val flip = {
                        b.steps = Step.values().filter { if (it == s) !on else it in b.steps }
                        render()
                    }
                    val t = Toggle(act)
                    t.isOn = on
                    t.contentDescription = s.title
                    t.setOnClickListener { flip() }
                    row(s.title, s.hint, t, "way${s.name}") { flip() }
                    if (on) {
                        val inner = LinearLayout(act)
                        inner.orientation = LinearLayout.VERTICAL
                        inner.background = act.box(Look.BG, 14, Look.EDGE)
                        inner.setPadding(act.dp(12), act.dp(2), act.dp(12), act.dp(8))
                        inner.settings(b, s)
                        add(inner, 4)
                    }
                }
            }
        }
        finished()
    }

    /** One step on the main page: its options, and when it is needed. */
    private fun LinearLayout.step(i: Int, b: Box) {
        val head = LinearLayout(act)
        head.gravity = Gravity.CENTER_VERTICAL
        head.minimumHeight = act.dp(48)
        val title = act.words("Step ${i + 1}" + if (b.steps.size > 1) ": any one of these" else "", 14f, Look.DIM, bold = true)
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (boxes.size > 1) {
            val bin = ImageView(act)
            bin.setImageResource(R.drawable.ic_trash)
            bin.scaleType = ImageView.ScaleType.CENTER
            bin.background = act.box(Look.RAISED, 12, Look.EDGE)
            bin.contentDescription = "Remove step ${i + 1}"
            bin.setOnClickListener {
                boxes.remove(b)
                problem = ""
                render()
            }
            TestHooks.mark(bin, "remove$i")
            head.addView(bin, LinearLayout.LayoutParams(act.dp(40), act.dp(36)))
        }
        add(head, 2)
        b.steps.forEachIndexed { n, s ->
            if (n > 0) between("or")
            row(s.title, b.summary(s), arrow()) { openPage(b, s) }
        }
        wide(if (b.steps.isEmpty()) "Pick an option" else "Add or change options", "choose$i", 6) { openPage(pick = b) }
        if (own) return
        row("When it's needed", if (b.after == 0) "Always" else "After ${spent(b.after)} of use each day",
            act.words(if (b.timing) "\u25B4" else "\u25BE", 22f, Look.DIM), "needed${b.id}") {
            b.timing = !b.timing
            render()
        }
        if (!b.timing) return
        val inner = LinearLayout(act)
        inner.orientation = LinearLayout.VERTICAL
        inner.background = act.box(Look.BG, 14, Look.EDGE)
        inner.setPadding(act.dp(12), act.dp(4), act.dp(12), act.dp(10))
        inner.segments(listOf("Always", "After some use"), if (b.after == 0) 0 else 1) {
            b.after = if (it == 0) 0 else if (b.after > 0) b.after else 60
        }
        if (b.after > 0) {
            inner.stepper("Hours", b.after / 60, 0, 23, 1) { b.after = maxOf(it * 60 + b.after % 60, 1) }
            inner.stepper("Minutes", b.after % 60, 0, 59, 5) { b.after = maxOf(b.after / 60 * 60 + it, 1) }
        }
        add(inner, 2)
    }

    /** "and" between steps, "or" between options. */
    private fun LinearLayout.between(word: String) {
        val r = LinearLayout(act)
        r.gravity = Gravity.CENTER_VERTICAL
        fun rule() = View(act).also {
            it.setBackgroundColor(Look.EDGE)
            r.addView(it, LinearLayout.LayoutParams(0, act.dp(1), 1f))
        }
        rule()
        r.addView(act.words(word, 14f, if (word == "and") Look.TEXT else Look.DIM, bold = word == "and").also { it.setPadding(act.dp(12), 0, act.dp(12), 0) })
        rule()
        add(r, if (word == "and") 8 else 0)
    }

    private fun clock(minutes: Int): String =
        DateFormat.getTimeFormat(act).format(Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
        }.time)

    private fun pickReset() {
        dialog?.dismiss()
        dialog = TimePickerDialog(act, android.R.style.Theme_Material_Dialog_Alert, { _, h, m ->
            resetAt = h * 60 + m
            render()
        }, resetAt / 60, resetAt % 60, DateFormat.is24HourFormat(act)).also { it.show() }
    }

    private fun LinearLayout.wayPage(b: Box, s: Step) {
        header(s.title, s.hint) { closePage() }
        card { settings(b, s) }
        finished()
    }

    private fun LinearLayout.finished() {
        val b = act.pill("Done", true) { closePage() }
        b.textSize = 18f
        b.minHeight = act.dp(60)
        TestHooks.mark(b, "Done")
        add(b, 20)
    }

    // ---- The settings of each way ----

    private fun texts(b: Box) = store.library().filterKeys { it in b.picked }.values.toList()

    /** The sentence whose trash can was tapped once, or that can't go because a lock uses it. */
    private var deleting = ""
    private var inUse = ""

    /** The saved sentences, the same list in every app. Ticked ones can come up in this step. */
    private fun LinearLayout.sentences(b: Box) {
        val all = store.library()
        add(act.words("Saved sentences", 17f), 10)
        if (all.isNotEmpty()) add(act.words(
            when (texts(b).size) {
                0 -> "Tick at least one"
                1 -> "1 ticked. Tick more for a random one each time."
                else -> "${texts(b).size} ticked. One is picked at random each time."
            }, 14f, Look.DIM), 2)
        for ((id, text) in all) {
            val r = LinearLayout(act)
            r.gravity = Gravity.CENTER_VERTICAL
            r.minimumHeight = act.dp(52)
            val flip = {
                b.picked = if (id in b.picked) b.picked - id else b.picked + id
                deleting = ""
                inUse = ""
                problem = ""
                render()
            }
            val tick = CheckBox(act)
            tick.isChecked = id in b.picked
            tick.buttonTintList = ColorStateList.valueOf(Look.TEXT)
            tick.contentDescription = text
            tick.setOnClickListener { flip() }
            r.addView(tick)
            r.addView(act.words(text, 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also {
                it.setMargins(act.dp(4), act.dp(8), act.dp(8), act.dp(8))
            })
            r.setOnClickListener { flip() }
            r.addView(small(R.drawable.ic_edit, "Edit", false) {
                askText("Edit this sentence", text, false) { if (it.isNotBlank()) store.editSentence(id, it) }
            }, LinearLayout.LayoutParams(act.dp(38), act.dp(36)))
            r.addView(small(R.drawable.ic_trash, "Delete", deleting == id) {
                val users = store.usersOf(id)
                when {
                    users.isNotEmpty() -> inUse = id
                    deleting != id -> deleting = id
                    else -> {
                        store.dropSentence(id)
                        for (x in boxes) x.picked = x.picked - id
                        deleting = ""
                    }
                }
                render()
            }, LinearLayout.LayoutParams(act.dp(38), act.dp(36)).also { it.marginStart = act.dp(6) })
            add(r)
            if (inUse == id) add(act.words("Still used by " + store.usersOf(id).joinToString(", ") { appName(it) } + ". Untick it there and save first.", 14f, Look.OFF), 2)
            if (deleting == id) add(act.words("Tap the trash can again to delete it for good.", 14f, Look.OFF), 2)
        }
        wide("Add a sentence", "addSentence", 8) {
            askText("New sentence", "", false) { if (it.isNotBlank()) b.picked = b.picked + store.saveSentence(it) }
        }
    }

    private fun appName(pkg: String) = if (pkg == act.packageName) "App Lock" else try {
        act.packageManager.getApplicationLabel(act.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        "a removed app"
    }

    private fun small(icon: Int, label: String, hot: Boolean, tap: () -> Unit) = ImageView(act).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER
        background = act.box(if (hot) Look.OFF else Look.RAISED, 12, Look.EDGE)
        contentDescription = label
        setOnClickListener { tap() }
    }

    private fun LinearLayout.settings(b: Box, s: Step) {
        fun note(text: String) = add(act.words(text, 14f, Look.DIM), 8)
        fun number(n: Num) = stepper(n.label, b.num(n), n.min, n.max, n.by) { b.changed[n.name] = it.toString() }
        when (s) {
            Step.PIN -> {
                number(Num.PIN_TRIES)
                number(Num.PIN_WAIT)
            }
            Step.THUMB -> {
                number(Num.THUMB_TOUCHES)
                if (!act.canDo(Step.THUMB)) note("No thumbprint is set up on this phone, so the App PIN is asked instead.")
            }
            Step.PHONE -> {
                number(Num.PHONE_PAUSE)
                if (!act.canDo(Step.PHONE)) note("This phone has no screen lock, so the App PIN is asked instead.")
            }
            Step.SENTENCE -> {
                sentences(b)
                stepper("Percent you must get right", b.percent, 50, 100, 5) { b.percent = it }
                switchRow("Capital letters count", b.option(SENTENCE_CAPS) != "0") { b.changed[SENTENCE_CAPS] = if (it) "1" else "0" }
            }
            Step.MATH -> {
                number(Num.MATH_COUNT)
                val level = b.option(MATH_LEVEL)?.toIntOrNull() ?: 1
                segments(listOf("Easy", "Medium", "Hard"), level) { b.changed[MATH_LEVEL] = it.toString() }
                note("Like " + listOf("47 + 35", "47 \u00D7 6 + 35", "47 \u00D7 63 + 35")[level.coerceIn(0, 2)])
            }
            Step.WAIT -> number(Num.WAIT_SECONDS)
            Step.WHY -> {
                val q = b.option(WHY_QUESTION) ?: WHY_DEFAULT
                row("Question it asks", q, arrow(), "question") {
                    askText("Question it asks", q, false) { b.changed[WHY_QUESTION] = it.ifBlank { WHY_DEFAULT } }
                }
                number(Num.WHY_LETTERS)
            }
            Step.MINUTES -> {
                number(Num.MINUTES_MAX)
                note("You choose from: " + minuteChoices(b.num(Num.MINUTES_MAX)).joinToString(", ") + " minutes")
            }
            Step.MEMORY -> {
                number(Num.MEMORY_SQUARES)
                number(Num.MEMORY_SECONDS)
            }
            Step.LETTERS -> number(Num.LETTERS_COUNT)
            Step.STEPS -> {
                number(Num.WALK_STEPS)
                if (!act.has(Manifest.permission.ACTIVITY_RECOGNITION)) {
                    wide("Allow step counting", "allowSteps", 8) {
                        act.requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), 1)
                    }
                } else if (act.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) == null) {
                    note("This phone has no step counter, so the App PIN is asked instead.")
                }
            }
            Step.CODE -> {
                val saved = b.code.isNotEmpty() && act.has(Manifest.permission.CAMERA)
                row("Code to scan", if (saved) "Saved. Tap to scan a different one." else "None yet. Tap to scan one.", arrow(), "code") { saveCode(b) }
                note("Any barcode or QR code in another room, for example on a box.")
            }
        }
    }

    private fun Box.summary(s: Step): String = when (s) {
        Step.PIN -> "${num(Num.PIN_WAIT)}s wait after ${num(Num.PIN_TRIES)} wrong tries"
        Step.THUMB -> num(Num.THUMB_TOUCHES).let { if (it == 1) "1 touch" else "$it touches in a row" }
        Step.PHONE -> num(Num.PHONE_PAUSE).let { if (it == 0) "No pause" else "${it}s pause first" }
        Step.SENTENCE -> texts(this).let {
            when (it.size) {
                0 -> "No sentence ticked yet"
                1 -> "$percent% right: \"${it[0]}\""
                else -> "$percent% right: a random one of ${it.size} sentences"
            }
        }
        Step.MATH -> "${num(Num.MATH_COUNT)} " + listOf("easy", "medium", "hard")[(option(MATH_LEVEL)?.toIntOrNull() ?: 1).coerceIn(0, 2)] + " problems"
        Step.WAIT -> "${num(Num.WAIT_SECONDS)} seconds"
        Step.WHY -> "At least ${num(Num.WHY_LETTERS)} letters"
        Step.MINUTES -> "Up to ${num(Num.MINUTES_MAX)} minutes"
        Step.MEMORY -> "${num(Num.MEMORY_SQUARES)} squares, ${num(Num.MEMORY_SECONDS)}s to look"
        Step.STEPS -> "${num(Num.WALK_STEPS)} steps"
        Step.CODE -> if (code.isEmpty()) "No code saved yet" else "Code saved"
        Step.LETTERS -> "${num(Num.LETTERS_COUNT)} letters"
    }

    private fun relockWords(): String {
        val on = listOf(relock.leave to "I leave it", relock.swipe to "I swipe it away", relock.screen to "the phone locks").filter { it.first >= 0 }
        if (on.isEmpty()) return "Never. Turn something on."
        val now = on.filter { it.first == 0L }.joinToString(" or ") { it.second }
        val later = on.filter { it.first > 0 }.map { "${spent((it.first / 60_000L).toInt())} after ${it.second}" }
        return (listOf(now).filter { it.isNotEmpty() }.map { "Right away when $it" } + later).joinToString("\n")
    }

    // ---- The pieces the pages are made of ----

    private fun LinearLayout.header(title: String, sub: String?, icon: Boolean = false, back: () -> Unit) {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        val arrow = act.words("\u2190", 26f)
        arrow.gravity = Gravity.CENTER
        arrow.contentDescription = "Back"
        arrow.setOnClickListener { back() }
        row.addView(arrow, LinearLayout.LayoutParams(act.dp(48), act.dp(48)))
        if (icon && !own) {
            val image = ImageView(act)
            try {
                if (own) image.setImageResource(R.mipmap.ic_launcher) else image.setImageDrawable(act.packageManager.getApplicationIcon(app))
            } catch (_: Exception) {
            }
            row.addView(image, LinearLayout.LayoutParams(act.dp(40), act.dp(40)).also { it.marginStart = act.dp(4) })
        }
        val words = LinearLayout(act)
        words.orientation = LinearLayout.VERTICAL
        words.add(act.words(title, 22f, bold = true))
        if (sub != null) words.add(act.words(sub, 14f, Look.DIM))
        row.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.marginStart = act.dp(10) })
        add(row)
    }

    private fun LinearLayout.section(title: String) = add(act.words(title, 14f, Look.DIM, bold = true), 22)

    private fun LinearLayout.card(build: LinearLayout.() -> Unit) {
        val c = LinearLayout(act)
        c.orientation = LinearLayout.VERTICAL
        c.background = act.box(Look.SURFACE, 20)
        c.setPadding(act.dp(16), act.dp(4), act.dp(16), act.dp(8))
        c.build()
        add(c, 8)
    }

    private fun LinearLayout.line() {
        val v = View(act)
        v.setBackgroundColor(Look.RAISED)
        addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, act.dp(1)))
    }

    private fun arrow(): TextView = act.words("\u203A", 26f, Look.DIM)

    /** One line of a settings list: a title, what it is set to, and something at the right. */
    private fun LinearLayout.row(title: String, sub: String?, end: View?, mark: String = title, tap: (() -> Unit)? = null) {
        val r = LinearLayout(act)
        r.gravity = Gravity.CENTER_VERTICAL
        r.minimumHeight = act.dp(60)
        val words = LinearLayout(act)
        words.orientation = LinearLayout.VERTICAL
        words.add(act.words(title, 17f))
        if (sub != null) words.add(act.words(sub, 14f, Look.DIM), 2)
        r.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also {
            it.topMargin = act.dp(8)
            it.bottomMargin = act.dp(8)
        })
        if (end != null) r.addView(end, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also {
            it.marginStart = act.dp(10)
        })
        if (tap != null) r.setOnClickListener { tap() }
        TestHooks.mark(r, mark)
        add(r)
    }

    private fun LinearLayout.switchRow(title: String, on: Boolean, set: (Boolean) -> Unit) {
        val flip = {
            set(!on)
            render()
        }
        val t = Toggle(act)
        t.isOn = on
        t.contentDescription = title
        t.setOnClickListener { flip() }
        row(title, null, t) { flip() }
    }

    /** A row of choices with one picked. */
    private fun LinearLayout.segments(labels: List<String>, picked: Int, pick: (Int) -> Unit) {
        val r = LinearLayout(act)
        labels.forEachIndexed { i, label ->
            val b = act.pill(label, i == picked) {
                pick(i)
                render()
            }
            b.textSize = 13f
            b.minHeight = 0
            b.minimumHeight = 0
            b.setPadding(act.dp(4), 0, act.dp(4), 0)
            TestHooks.mark(b, label)
            r.addView(b, LinearLayout.LayoutParams(0, act.dp(36), 1f).also { if (i > 0) it.marginStart = act.dp(8) })
        }
        add(r, 8)
    }

    /** Minus, a number, plus. Tap the number to type one. */
    private fun LinearLayout.stepper(label: String, value: Int, min: Int, max: Int, by: Int, set: (Int) -> Unit) {
        val change = { v: Int ->
            set(v.coerceIn(min, max))
            render()
        }
        val r = LinearLayout(act)
        r.gravity = Gravity.CENTER_VERTICAL
        r.minimumHeight = act.dp(48)
        r.addView(act.words(label, 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun key(text: String, says: String, tap: () -> Unit) {
            val k = act.words(text, 18f)
            k.gravity = Gravity.CENTER
            k.background = act.box(Look.RAISED, 17, Look.EDGE)
            k.contentDescription = says
            k.setOnClickListener { tap() }
            r.addView(k, LinearLayout.LayoutParams(act.dp(34), act.dp(34)))
        }
        key("\u2212", "Less: $label") { change(value - by) }
        val shown = act.words(value.toString(), 17f, bold = true)
        shown.gravity = Gravity.CENTER
        shown.contentDescription = "$label: $value. Tap to type."
        shown.setOnClickListener {
            askText("$label ($min to $max)", value.toString(), true) { typed -> typed.toIntOrNull()?.let { set(it.coerceIn(min, max)) } }
        }
        r.addView(shown, LinearLayout.LayoutParams(act.dp(48), act.dp(34)))
        key("+", "More: $label") { change(value + by) }
        add(r)
    }

    /** "After I leave it": on or off, and if on, right away or so many minutes later. */
    private fun LinearLayout.timing(title: String, sub: String, ms: Long, usual: Int, set: (Long) -> Unit) {
        val on = ms >= 0
        val flip = {
            set(if (on) Relock.OFF else usual * 60_000L)
            render()
        }
        val t = Toggle(act)
        t.isOn = on
        t.contentDescription = title
        t.setOnClickListener { flip() }
        row(title, sub, t) { flip() }
        if (!on) return
        segments(listOf("Right away", "After a delay"), if (ms == 0L) 0 else 1) {
            set(if (it == 0) 0L else maxOf(ms, 5 * 60_000L))
        }
        if (ms > 0) stepper("Minutes", (ms / 60_000L).toInt(), 1, 720, 1) { set(it * 60_000L) }
    }

    private fun LinearLayout.wide(label: String, mark: String, top: Int, tap: () -> Unit) {
        val b = act.pill(label, false) { tap() }
        TestHooks.mark(b, mark)
        add(b, top)
    }

    private fun askText(title: String, value: String, number: Boolean, ok: (String) -> Unit) {
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.background = act.box(Look.SURFACE, 24)
        col.setPadding(act.dp(20), act.dp(20), act.dp(20), act.dp(16))
        col.add(act.words(title, 18f, bold = true))
        val e = EditText(act)
        e.inputType = if (number) InputType.TYPE_CLASS_NUMBER
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        e.setText(value)
        e.setSelectAllOnFocus(number)
        e.setTextColor(Look.TEXT)
        e.background = act.box(Look.BG, 14, Look.EDGE)
        e.setPadding(act.dp(14), act.dp(12), act.dp(14), act.dp(12))
        col.add(e, 14)
        val buttons = LinearLayout(act)
        val cancel = act.pill("Cancel") { dialog?.dismiss() }
        val save = act.pill("OK", true) {
            dialog?.dismiss()
            ok(e.text.toString().replace('\n', ' ').trim())
            problem = ""
            render()
        }
        buttons.addView(cancel, LinearLayout.LayoutParams(0, act.dp(52), 1f))
        buttons.addView(save, LinearLayout.LayoutParams(0, act.dp(52), 1f).also { it.marginStart = act.dp(8) })
        col.add(buttons, 16)
        show(col)
        e.requestFocus()
    }

    private fun show(content: View) {
        dialog?.dismiss()
        dialog = AlertDialog.Builder(act).setView(content).create().also {
            it.window?.setBackgroundDrawableResource(android.R.color.transparent)
            it.show()
        }
    }

    private fun saveCode(b: Box) {
        if (!act.has(Manifest.permission.CAMERA)) return act.requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(act.dp(20), act.dp(20), act.dp(20), act.dp(12))
        col.background = act.box(Look.SURFACE, 24)
        col.add(act.words("Scan the code to save", 18f, bold = true).also { it.gravity = Gravity.CENTER })
        val cam = CodeScanner(act) {
            b.code = it
            problem = ""
            dialog?.dismiss()
            render()
        }
        scanner = cam
        col.add(cam, 14, act.dp(260))
        col.add(act.pill("Cancel") { dialog?.dismiss() }, 14)
        show(col)
        dialog?.setOnDismissListener { cam.stop() }
    }

    private fun save() {
        val r = rule()
        problem = when {
            r.groups.isEmpty() -> "Pick at least one option."
            boxes.any { it.steps.isEmpty() } -> "Step ${boxes.indexOfFirst { it.steps.isEmpty() } + 1} is empty. Pick an option for it, or remove it."
            boxes.any { Step.SENTENCE in it.steps && texts(it).isEmpty() } -> "Step ${boxes.indexOfFirst { Step.SENTENCE in it.steps && texts(it).isEmpty() } + 1} has no sentence ticked. Tick one, or remove that option."
            boxes.any { Step.CODE in it.steps && (it.code.isEmpty() || !act.has(Manifest.permission.CAMERA)) } -> "Save a code first, or remove that option."
            Step.STEPS in r.steps && !act.has(Manifest.permission.ACTIVITY_RECOGNITION) -> "Allow step counting first, or remove that option."
            !own && disguise.on && disguise.name.isBlank() -> "Type a name for the disguise, or turn it off."
            !own && relock == Relock(Relock.OFF, Relock.OFF, Relock.OFF) -> "Turn on at least one switch under \"When it locks again\"."
            else -> ""
        }
        if (problem.isNotEmpty()) return render()
        store.setRule(app, r)
        for (id in savedIds) if (boxes.none { it.id == id }) store.forgetWays(wayKey(app, id))
        for (b in boxes) {
            if (b.isNew) store.forgetWays(b.key)
            if (Step.SENTENCE in b.steps) store.setPicked(b.key, b.picked, b.percent)
            if (Step.CODE in b.steps) store.setCode(b.key, b.code)
            store.setOptions(b.key, b.changed)
        }
        if (!own) {
            if (resetAt != store.reset(app)) Session.setReset(store, app, resetAt)
            store.setRelock(app, relock)
            store.setHidesNotes(app, notes)
            store.setHidesWidgets(app, widgets)
            store.setHidesScreens(app, previews, floating)
            store.setDisguise(app, disguise)
            Disguise.refresh(act, app, disguise)
            // A name-only notification already up would keep the old name.
            NoteService.clear(act, app)
            store.apps = store.apps + app
        }
        done()
    }

    private fun LinearLayout.checkbox(title: String, about: String, id: String, on: Boolean, flip: () -> Unit) {
        val go = {
            flip()
            render()
        }
        val tick = CheckBox(act)
        tick.isChecked = on
        tick.buttonTintList = ColorStateList.valueOf(Look.TEXT)
        tick.contentDescription = title
        tick.setOnClickListener { go() }
        row(title, about, tick, id) { go() }
    }

    fun close() {
        dialog?.dismiss()
        scanner?.stop()
    }
}
