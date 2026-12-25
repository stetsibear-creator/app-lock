package com.fatherman.applock

/**
 * When one app locks again. Each number is how long after that moment, in milliseconds;
 * 0 is right away and [OFF] means that moment does not lock it.
 */
data class Relock(val leave: Long = 5 * 60_000L, val swipe: Long = 0, val screen: Long = 0) {
    fun save() = "$leave,$swipe,$screen"

    companion object {
        const val OFF = -1L

        fun load(s: String?): Relock {
            val n = s?.split(",")?.mapNotNull { it.toLongOrNull() } ?: return Relock()
            return if (n.size == 3) Relock(n[0], n[1], n[2]) else Relock()
        }
    }
}

/** Decides which apps are open right now and when they lock again. No Android code, so it can be tested alone. */
class Gate(var locked: Set<String> = emptySet(), var relockMs: Long = 0) {

    /** Each app's own choice of when to lock again. */
    var rules: Map<String, Relock> = emptyMap()

    private class Pass(
        val givenAt: Long, val until: Long, var seen: Boolean = false,
        var leftAt: Long? = null, var swipedAt: Long? = null, var offAt: Long? = null
    )

    private val passes = HashMap<String, Pass>()

    private fun ruleFor(pkg: String) = rules[pkg] ?: Relock(relockMs, 0, 0)

    /** [until] ends the pass at that moment even while the app is in use. */
    fun unlock(pkg: String, now: Long, until: Long = Long.MAX_VALUE) {
        passes[pkg] = Pass(now, until)
    }

    /** The next moment a timed pass runs out. */
    fun nextEnd(now: Long): Long? = passes.values.map { it.until }.filter { it != Long.MAX_VALUE && it > now }.minOrNull()

    /** Locks this one now, even while it is in use. */
    fun lock(pkg: String) {
        passes.remove(pkg)
    }

    fun lockAll() = passes.clear()

    /** Apps that are still unlocked. */
    fun open(now: Long): List<String> = passes.filter { !over(it.key, it.value, now) }.keys.toList()

    /** Set to lock right away on leaving. */
    fun leaveLocks(pkg: String) = ruleFor(pkg).leave == 0L

    fun swipeLocks(pkg: String) = ruleFor(pkg).swipe >= 0

    /** He swiped it off the recent apps screen. */
    fun swiped(pkg: String, now: Long) {
        val p = passes[pkg] ?: return
        if (p.swipedAt == null) p.swipedAt = now
    }

    /** The phone was locked. That also counts as leaving. */
    fun screenOff(now: Long) = passes.values.forEach {
        if (it.leftAt == null) it.leftAt = now
        if (it.offAt == null) it.offAt = now
    }

    /**
     * True while an unlocked app has not been left yet. Android does not always say when an app
     * comes or goes, so the screen has to be looked at again until then.
     */
    fun watching(now: Long) = passes.values.any { p -> p.leftAt.let { it == null || now - it <= BLINK_MS } }

    /** Call with every app now on screen. */
    fun seen(visible: Set<String>, now: Long) {
        val each = passes.entries.iterator()
        while (each.hasNext()) {
            val (pkg, pass) = each.next()
            if (over(pkg, pass, now)) {
                each.remove()
            } else if (pkg in visible) {
                pass.seen = true
                pass.leftAt = null
                pass.swipedAt = null
                pass.offAt = null
            } else if (!pass.seen) {
                // Unlocked but not on screen yet: give it a moment to appear.
                if (now - pass.givenAt > ARRIVE_MS) each.remove()
            } else if (pass.leftAt == null) {
                pass.leftAt = now
            }
        }
    }

    private fun over(pkg: String, p: Pass, now: Long): Boolean {
        val r = ruleFor(pkg)
        fun due(since: Long?, wait: Long) = wait >= 0 && since != null && now - since >= wait
        return now >= p.until ||
            (r.leave >= 0 && p.leftAt.let { it != null && now - it > maxOf(r.leave, BLINK_MS) }) ||
            due(p.swipedAt, r.swipe) || due(p.offAt, r.screen)
    }

    fun blocked(pkg: String, now: Long) = pkg in locked && passes[pkg]?.let { over(pkg, it, now) } != false

    companion object {
        /** Screen changes can hide an app for an instant; that is not leaving it. */
        const val BLINK_MS = 1500L
        const val ARRIVE_MS = 10_000L
    }
}
