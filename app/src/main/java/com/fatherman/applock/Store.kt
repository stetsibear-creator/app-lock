package com.fatherman.applock

import android.content.Context
import android.os.SystemClock

/** What is saved on the phone. */
class Store(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("lock", Context.MODE_PRIVATE)

    var apps: Set<String>
        get() = HashSet(p.getStringSet("apps", emptySet())!!)
        set(v) = p.edit().putStringSet("apps", HashSet(v)).apply()

    var relockMs: Long
        get() = p.getLong("relock", 0)
        set(v) = p.edit().putLong("relock", v).apply()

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
