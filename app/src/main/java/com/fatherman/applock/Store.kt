package com.fatherman.applock

import android.content.Context
import android.os.SystemClock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** What is saved on the phone. */
class Store(ctx: Context) {
    private val own = ctx.packageName
    private val p = ctx.applicationContext.getSharedPreferences("lock", Context.MODE_PRIVATE)

    var apps: Set<String>
        get() = HashSet(p.getStringSet("apps", emptySet())!!)
        set(v) = p.edit().putStringSet("apps", HashSet(v)).apply()

    /** When [app] locks again. */
    fun relock(app: String) = Relock.load(p.getString("relock:$app", null))

    fun setRelock(app: String, r: Relock) = p.edit().putString("relock:$app", r.save()).apply()

    /** One setting of one way, for one app. */
    fun option(app: String, id: String): String? = p.getString("opt:$app:$id", null)

    fun setOptions(app: String, changed: Map<String, String>) {
        val e = p.edit()
        for ((id, v) in changed) e.putString("opt:$app:$id", v)
        e.apply()
    }

    /** Show only the app's name in its notifications. Off unless ticked. */
    fun hidesNotes(app: String) = p.getBoolean("notes:$app", false)

    fun setHidesNotes(app: String, on: Boolean) = p.edit().putBoolean("notes:$app", on).apply()

    /** Hide its card on the recent apps screen. On unless unticked. */
    fun hidesPreview(app: String) = p.getBoolean("preview:$app", true)

    /** Hide its small floating video window. On unless unticked. */
    fun hidesFloating(app: String) = p.getBoolean("floating:$app", true)

    fun setHidesScreens(app: String, preview: Boolean, floating: Boolean) =
        p.edit().putBoolean("preview:$app", preview).putBoolean("floating:$app", floating).apply()

    /** Cover its home screen widgets. Off unless ticked. */
    fun hidesWidgets(app: String) = p.getBoolean("widgets:$app", false)

    fun setHidesWidgets(app: String, on: Boolean) = p.edit().putBoolean("widgets:$app", on).apply()

    fun disguise(app: String) = Disguise.Look(
        p.getBoolean("disguise:$app", false),
        p.getString("dname:$app", "") ?: "",
        p.getString("dicon:$app", null) ?: Disguise.PICTURES[0].id,
        p.getString("dstyle:$app", null) ?: Disguise.STYLES[0].id
    )

    fun setDisguise(app: String, look: Disguise.Look) = p.edit().putBoolean("disguise:$app", look.on)
        .putString("dname:$app", look.name).putString("dicon:$app", look.picture).putString("dstyle:$app", look.style).apply()

    fun num(app: String, n: Num) = n.read(option(app, n.name))

    fun code(app: String): String =
        p.getString("code:$app", null) ?: code

    fun setCode(app: String, value: String) {
        // Apps still using the last code keep it when another app gets a new one.
        val before = code
        val e = p.edit()
        for (other in apps + own) if (!p.contains("code:$other") && before.isNotEmpty()) e.putString("code:$other", before)
        e.putString("code:$app", value).putString("code", value).apply()
    }

    /** Apps kept at the top of the list. */
    var pinned: Set<String>
        get() = p.getStringSet("pinned", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("pinned", v).apply()

    /** What it takes to open [app]. App Lock's own screen uses its package name. */
    fun rule(app: String): Rule {
        var saved = p.getString("rule:$app", null)
        if (saved != null && !saved.startsWith(Rule.HEAD + "/")) saved = modern(app, saved)
        return if (saved == null && app == own) Rule.OWN else Rule.load(saved)
    }

    /** The lock of [app] in words. */
    fun words(app: String) = rule(app).words { sentences(wayKey(app, it)) }

    fun setRule(app: String, rule: Rule) = p.edit().putString("rule:$app", rule.save()).apply()

    /**
     * Older builds had "any" or "all" twice: inside a group, and between groups. Now every step is
     * needed and any one of its options is enough, so an old "all" group becomes several steps.
     */
    private fun modern(app: String, saved: String): String {
        val parts = saved.split("/")
        val old = parts.drop(1).mapNotNull { part -> Rule.group(part)?.let { it to part.startsWith("all") } }.toMutableList()
        // Before v 3.9 groups shared their settings. Give each its own.
        if ('~' !in saved) for (i in 1 until old.size) {
            old[i] = old[i].first.copy(id = i) to old[i].second
            copyWays(app, wayKey(app, i), old[i].first.steps)
        }
        var last = old.maxOfOrNull { it.first.id } ?: 0
        val out = ArrayList<Group>()
        var always = old.filter { it.first.after == 0 }
        if (parts[0] != "all" && always.size > 1) {
            if (always.all { !it.second || it.first.steps.size == 1 }) {
                // (a or b) or (c) is one step with three options.
                var one = always[0].first
                for ((g, _) in always.drop(1)) {
                    val more = g.steps.filter { it !in one.steps }
                    copyWays(wayKey(app, g.id), wayKey(app, one.id), more)
                    one = one.copy(steps = Step.values().filter { it in one.steps || it in more })
                }
                always = listOf(one to false)
            } else always = always.take(1)
        }
        for ((g, all) in always + old.filter { it.first.after > 0 }) {
            if (!all) out.add(g)
            else g.steps.forEachIndexed { i, step ->
                val id = if (i == 0) g.id else ++last
                if (i > 0) copyWays(wayKey(app, g.id), wayKey(app, id), listOf(step))
                out.add(Group(listOf(step), id, g.after))
            }
        }
        val rule = if (out.isEmpty()) Rule.DEFAULT else Rule(out)
        setRule(app, rule)
        return rule.save()
    }

    private fun copyWays(from: String, to: String, steps: List<Step>) {
        val e = p.edit()
        if (Step.SENTENCE in steps) e.putString("sentence:$to", sentence(from)).putInt("accuracy:$to", accuracy(from))
        if (Step.CODE in steps && code(from).isNotEmpty()) e.putString("code:$to", code(from))
        for ((key, v) in p.all) if (key.startsWith("opt:$from:") && v is String) {
            val id = key.substringAfterLast(':')
            val step = when (id) {
                MATH_LEVEL -> Step.MATH
                SENTENCE_CAPS -> Step.SENTENCE
                WHY_QUESTION -> Step.WHY
                else -> Num.values().firstOrNull { it.name == id }?.step
            }
            if (step in steps) e.putString("opt:$to:$id", v)
        }
        e.apply()
    }

    /** Drops the settings of a step that was removed. */
    fun forgetWays(key: String) {
        val e = p.edit()
        for (k in listOf("sentence", "picked", "accuracy", "code")) e.remove("$k:$key")
        for (k in p.all.keys) if (k.startsWith("opt:$key:")) e.remove(k)
        e.apply()
    }

    /** When the used time of [app] starts over, in minutes after midnight. */
    fun reset(app: String) = p.getInt("reset:$app", 4 * 60)

    fun setReset(app: String, minutes: Int) = p.edit().putInt("reset:$app", minutes).apply()

    /** The day that counts now for [app]. It begins at its reset time, not at midnight. */
    fun day(app: String): Long = LocalDateTime.now().minusMinutes(reset(app).toLong()).toLocalDate().toEpochDay()

    fun dayEnds(app: String): Long = LocalDate.ofEpochDay(day(app) + 1).atStartOfDay().plusMinutes(reset(app).toLong())
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun used(app: String) = Used(p.getLong("usedDay:$app", -1), p.getLong("used:$app", 0))

    fun setUsed(app: String, u: Used) = p.edit().putLong("usedDay:$app", u.day).putLong("used:$app", u.ms).apply()

    /** Drops everything chosen for [app], so turning its lock on starts from the same settings every time. */
    fun forget(app: String) {
        val e = p.edit()
        for (key in listOf("rule", "relock", "sentence", "picked", "accuracy", "code", "notes", "widgets", "preview", "floating", "reset", "disguise", "dname", "dicon", "dstyle")) e.remove("$key:$app")
        // The used time stays, so switching a lock off and on does not start it over.
        for (key in p.all.keys) if (key.startsWith("opt:$app:") || ":$app#" in key) e.remove(key)
        e.apply()
    }

    /** The one sentence older builds shared. Apps locked back then keep it until changed. */
    var sentence: String
        get() = p.getString("sentence", "")!!
        set(v) = p.edit().putString("sentence", v).apply()

    fun sentence(app: String): String =
        p.getString("sentence:$app", null) ?: if (app == own || app in apps) sentence else ""

    /** How much of the sentence has to be right, in percent. */
    fun accuracy(app: String) = p.getInt("accuracy:$app", 100)

    // ---- The list of saved sentences, shared by every app. Each has an id, so editing one changes it everywhere.

    private fun ids(key: String) = p.getString(key, "")!!.split(",").filter { it.isNotEmpty() }

    /** Every saved sentence: id to text, oldest first. */
    fun library(): Map<String, String> {
        if (!p.contains("library")) {
            // First time: take in the sentences chosen before there was a list.
            p.edit().putString("library", "").apply()
            for (app in apps + own) for (g in rule(app).groups) if (Step.SENTENCE in g.steps) picked(wayKey(app, g.id))
        }
        return ids("library").associateWith { p.getString("text:$it", "")!! }
    }

    /** Saves a sentence and gives its id. One that is already there is not saved twice. */
    fun saveSentence(text: String): String {
        library().entries.firstOrNull { it.value == text }?.let { return it.key }
        val id = p.getInt("textNext", 1)
        p.edit().putInt("textNext", id + 1).putString("text:$id", text)
            .putString("library", (ids("library") + id.toString()).joinToString(",")).apply()
        return id.toString()
    }

    fun editSentence(id: String, text: String) = p.edit().putString("text:$id", text).apply()

    fun dropSentence(id: String) =
        p.edit().remove("text:$id").putString("library", (ids("library") - id).joinToString(",")).apply()

    /** Apps whose saved lock can ask for this sentence. */
    fun usersOf(id: String): List<String> = (apps + own).filter { app ->
        rule(app).groups.any { Step.SENTENCE in it.steps && id in picked(wayKey(app, it.id)) }
    }

    /** The ids ticked for one step. */
    fun picked(key: String): Set<String> {
        val all = library()
        if (!p.contains("picked:$key")) {
            val old = sentence(key)
            if (old.isBlank()) return emptySet()
            p.edit().putString("picked:$key", saveSentence(old)).apply()
            return ids("picked:$key").toSet()
        }
        return ids("picked:$key").filter { it in all }.toSet()
    }

    /** The sentences one step picks from. */
    fun sentences(key: String): List<String> {
        val on = picked(key)
        return library().filterKeys { it in on }.values.filter { it.isNotBlank() }
    }

    fun setPicked(key: String, on: Set<String>, accuracy: Int) =
        p.edit().putString("picked:$key", on.joinToString(",")).putInt("accuracy:$key", accuracy).apply()

    /** The code saved last. Apps locked before codes were per app still use it. */
    var code: String
        get() = p.getString("code", "")!!
        set(v) = p.edit().putString("code", v).apply()

    // ---- Backup ----

    /** Every setting as it is now. */
    fun everything(): Map<String, *> {
        Session.saveUsed(this)
        return p.all
    }

    /** What [restore] would save for [file]. */
    fun afterRestoring(file: Map<String, Any>, never: Set<String>): Map<String, Any> {
        val timed = apps + everything().keys.filter { it.startsWith("used:") }.map { it.substringAfter(':') }
        val spent = timed.associateWith { Session.usedMs(this, it) }
        return Backup.restored(file, p.getString("pin", null), never, spent) { reset ->
            LocalDateTime.now().minusMinutes(reset.toLong()).toLocalDate().toEpochDay()
        }
    }

    /** Puts the whole of [file] in place in one write, so it is never left half done. The PIN stays. */
    fun restore(file: Map<String, Any>, never: Set<String>): Boolean {
        val next = afterRestoring(file, never)
        val e = p.edit().clear()
        for ((key, v) in next) when (v) {
            is String -> e.putString(key, v)
            is Int -> e.putInt(key, v)
            is Long -> e.putLong(key, v)
            is Boolean -> e.putBoolean(key, v)
            is Set<*> -> e.putStringSet(key, v.filterIsInstance<String>().toSet())
        }
        val done = e.commit()
        Session.forgetUsed()
        return done
    }

    val hasPin get() = p.contains("pin")

    fun setPin(pin: String) = p.edit().putString("pin", PinHash.make(pin)).apply()

    fun pinIs(pin: String) = PinHash.matches(pin, p.getString("pin", "")!!)
}

/** Under what name the way settings of one group are saved. The first group uses the app's own name. */
fun wayKey(app: String, group: Int) = if (group == 0) app else "$app#$group"

/** How long an app was used on one day. */
data class Used(val day: Long, val ms: Long)

/** What is remembered only while the app is running. A restart locks everything. */
object Session {
    val gate = Gate()

    /** App Lock's own settings: open until this moment. */
    var settingsOpenUntil = 0L

    /** The phone's file page is open over App Lock, to save or restore. */
    var pickingFile = false

    var wrong = 0
    var waitUntil = 0L

    /** Every app on the list, with the moments in milliseconds at which another step comes in. Often none. */
    var limits: Map<String, List<Long>> = emptyMap()
        private set
    private val used = HashMap<String, Used>()
    private val unsaved = HashMap<String, Long>()
    private var dayEnds = Long.MAX_VALUE

    fun load(ctx: Context) {
        val s = Store(ctx)
        // Without a PIN there would be no way back in, so nothing locks yet.
        val apps = if (s.hasPin) s.apps else emptySet()
        val rules = apps.associateWith { s.rule(it) }
        limits = rules.mapValues { (_, r) -> r.groups.filter { it.after > 0 }.map { it.after * 60_000L } }
        dayEnds = limits.keys.minOfOrNull { s.dayEnds(it) } ?: Long.MAX_VALUE
        // An app whose groups all wait for a limit is not locked until then.
        gate.locked = rules.filter { (app, r) -> r.active(usedMs(s, app)).groups.isNotEmpty() }.keys
        gate.rules = apps.associateWith { s.relock(it) }
    }

    /** The sentence drawn for each step. Kept until the app is unlocked, so backing out doesn't draw a new one. */
    private val drawn = HashMap<String, String>()

    fun sentenceFor(s: Store, key: String): String {
        val from = s.sentences(key)
        drawn[key]?.takeIf { it in from }?.let { return it }
        // Two steps of one app don't ask for the same sentence, if there is another to pick.
        val others = drawn.filterKeys { it != key && it.substringBefore('#') == key.substringBefore('#') }.values
        val pick = from.filter { it !in others }.ifEmpty { from }.randomOrNull() ?: return ""
        drawn[key] = pick
        return pick
    }

    fun drawAgain(app: String) {
        drawn.keys.removeAll { it.substringBefore('#') == app }
    }

    /** How long [app] was used since its last reset. */
    fun usedMs(s: Store, app: String): Long {
        val u = used.getOrPut(app) { s.used(app) }
        if (u.day >= s.day(app)) return u.ms
        used[app] = Used(s.day(app), 0)
        unsaved.remove(app)
        s.setUsed(app, used.getValue(app))
        return 0
    }

    /** Read it fresh next time. */
    fun forgetUsed() {
        used.clear()
        unsaved.clear()
    }

    /** The used time starts over on its own when the reset time comes. */
    fun newDay(ctx: Context) {
        if (System.currentTimeMillis() >= dayEnds) load(ctx)
    }

    /** Adds time spent in [app]. True if that switched on another group, which locks it now. */
    fun spend(ctx: Context, app: String, ms: Long): Boolean {
        val s = Store(ctx)
        val before = usedMs(s, app)
        val after = before + ms
        used[app] = Used(s.day(app), after)
        unsaved[app] = (unsaved[app] ?: 0) + ms
        val passed = limits[app].orEmpty().any { before < it && after >= it }
        if (passed || unsaved.getValue(app) >= 10_000) saveUsed(s)
        if (passed) {
            gate.lock(app)
            load(ctx)
        }
        return passed
    }

    fun saveUsed(s: Store) {
        for (app in unsaved.keys) used[app]?.let { s.setUsed(app, it) }
        unsaved.clear()
    }

    /** A new reset time. What was used so far today still counts. */
    fun setReset(s: Store, app: String, minutes: Int) {
        val ms = usedMs(s, app)
        s.setReset(app, minutes)
        used[app] = Used(s.day(app), ms)
        s.setUsed(app, used.getValue(app))
    }

    fun now() = SystemClock.elapsedRealtime()
}
