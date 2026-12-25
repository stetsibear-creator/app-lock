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

    /** Cover its home screen widgets. Off unless ticked. */
    fun hidesWidgets(app: String) = p.getBoolean("widgets:$app", false)

    fun setHidesWidgets(app: String, on: Boolean) = p.edit().putBoolean("widgets:$app", on).apply()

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
    fun words(app: String) = rule(app).words { sentence(wayKey(app, it)) }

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
        for (k in listOf("sentence", "accuracy", "code")) e.remove("$k:$key")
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
        for (key in listOf("rule", "relock", "sentence", "accuracy", "code", "notes", "widgets", "reset")) e.remove("$key:$app")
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

    fun setSentence(app: String, text: String, accuracy: Int) =
        p.edit().putString("sentence:$app", text).putInt("accuracy:$app", accuracy).apply()

    /** The code saved last. Apps locked before codes were per app still use it. */
    var code: String
        get() = p.getString("code", "")!!
        set(v) = p.edit().putString("code", v).apply()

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

    var wrong = 0
    var waitUntil = 0L

    /** Apps with a group that comes on after some use, and those moments in milliseconds. */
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
        limits = rules.mapValues { (_, r) -> r.groups.filter { it.after > 0 }.map { it.after * 60_000L } }.filterValues { it.isNotEmpty() }
        dayEnds = limits.keys.minOfOrNull { s.dayEnds(it) } ?: Long.MAX_VALUE
        // An app whose groups all wait for a limit is not locked until then.
        gate.locked = rules.filter { (app, r) -> app !in limits || r.active(usedMs(s, app)).groups.isNotEmpty() }.keys
        gate.rules = apps.associateWith { s.relock(it) }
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
