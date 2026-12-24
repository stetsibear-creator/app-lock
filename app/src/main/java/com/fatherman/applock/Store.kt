package com.fatherman.applock

import android.content.Context
import android.os.SystemClock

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
        val saved = p.getString("rule:$app", null)
        return if (saved == null && app == own) Rule.OWN else Rule.load(saved)
    }

    fun setRule(app: String, rule: Rule) = p.edit().putString("rule:$app", rule.save()).apply()

    /** Drops everything chosen for [app], so turning its lock on starts from the same settings every time. */
    fun forget(app: String) {
        val e = p.edit()
        for (key in listOf("rule", "relock", "sentence", "accuracy", "code", "notes", "widgets")) e.remove("$key:$app")
        for (key in p.all.keys) if (key.startsWith("opt:$app:")) e.remove(key)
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

/** What is remembered only while the app is running. A restart locks everything. */
object Session {
    val gate = Gate()

    /** App Lock's own settings: open until this moment. */
    var settingsOpenUntil = 0L

    var wrong = 0
    var waitUntil = 0L

    fun load(ctx: Context) {
        val s = Store(ctx)
        // Without a PIN there would be no way back in, so nothing locks yet.
        gate.locked = if (s.hasPin) s.apps else emptySet()
        gate.rules = s.apps.associateWith { s.relock(it) }
    }

    fun now() = SystemClock.elapsedRealtime()
}
