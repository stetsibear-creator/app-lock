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

    var relockMs: Long
        get() = p.getLong("relock", 0)
        set(v) = p.edit().putLong("relock", v).apply()

    /** Apps kept at the top of the list. */
    var pinned: Set<String>
        get() = p.getStringSet("pinned", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("pinned", v).apply()

    /** What it takes to open [app]. App Lock's own screen uses its package name. */
    fun rule(app: String): Rule {
        val saved = p.getString("rule:$app", null)
        return if (saved == null && app == own) Rule.OWN else Rule.load(saved)
    }

    fun setRule(app: String, rule: Rule) = p.edit().putString("rule:$app", rule.save()).putString("last", rule.save()).apply()

    /** The rule saved last, offered for the next app. */
    val lastRule get() = Rule.load(p.getString("last", null))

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

    /** The barcode or QR code he saved. */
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
        gate.relockMs = s.relockMs
    }

    fun lockAll() {
        gate.lockAll()
        settingsOpenUntil = 0
    }

    fun now() = SystemClock.elapsedRealtime()
}
