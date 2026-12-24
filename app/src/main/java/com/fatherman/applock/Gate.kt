package com.fatherman.applock

/** Decides which apps are open right now and when they lock again. No Android code, so it can be tested alone. */
class Gate(var locked: Set<String> = emptySet(), var relockMs: Long = 0) {

    private class Pass(val givenAt: Long, var seen: Boolean = false, var leftAt: Long? = null)

    private val passes = HashMap<String, Pass>()

    fun unlock(pkg: String, now: Long) {
        passes[pkg] = Pass(now)
    }

    fun lockAll() = passes.clear()

    /** Call with every app now on screen. */
    fun seen(visible: Set<String>, now: Long) {
        val each = passes.entries.iterator()
        while (each.hasNext()) {
            val (pkg, pass) = each.next()
            if (pkg in visible) {
                if (pass.over(now)) {
                    each.remove()
                } else {
                    pass.seen = true
                    pass.leftAt = null
                }
            } else if (!pass.seen) {
                // Unlocked but not on screen yet: give it a moment to appear.
                if (now - pass.givenAt > ARRIVE_MS) each.remove()
            } else if (pass.leftAt == null) {
                pass.leftAt = now
            }
        }
    }

    private fun Pass.over(now: Long) = leftAt.let { it != null && now - it > maxOf(relockMs, BLINK_MS) }

    fun blocked(pkg: String, now: Long) = pkg in locked && passes[pkg]?.over(now) != false

    companion object {
        /** Screen changes can hide an app for an instant; that is not leaving it. */
        const val BLINK_MS = 1500L
        const val ARRIVE_MS = 10_000L
    }
}
