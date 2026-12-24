package com.fatherman.applock

/** One way of proving you mean it. */
enum class Step(val title: String) {
    PIN("App PIN"),
    THUMB("Thumbprint"),
    PHONE("Phone lock"),
    SENTENCE("Type my sentence"),
    MATH("Math problems"),
    WAIT("Wait 30 seconds"),
    WHY("Say why"),
    MINUTES("Pick how many minutes"),
    MEMORY("Memory game"),
    STEPS("Walk 30 steps"),
    CODE("Scan my saved code"),
    LETTERS("Copy random letters");
}

/** A box of ways: all of them, or any one. */
data class Group(val all: Boolean, val steps: List<Step>) {
    fun met(done: Set<Step>) = if (all) done.containsAll(steps) else steps.any { it in done }
    fun words() = steps.joinToString(if (all) " and " else " or ") { it.title }
}

/** What it takes to open an app: every box, or any one box. No Android code, so it can be tested alone. */
data class Rule(val all: Boolean, val groups: List<Group>) {
    fun met(done: Set<Step>): Boolean {
        val real = groups.filter { it.steps.isNotEmpty() }
        if (real.isEmpty()) return false
        return if (all) real.all { it.met(done) } else real.any { it.met(done) }
    }

    val steps get() = groups.flatMap { it.steps }.distinct()

    /** A way this phone can't do right now is swapped for the app PIN, so nothing locks you out. */
    fun usable(can: (Step) -> Boolean) = copy(groups = groups.filter { it.steps.isNotEmpty() }.map { g ->
        g.copy(steps = g.steps.map { if (it == Step.PIN || can(it)) it else Step.PIN }.distinct())
    })

    fun words(): String {
        val real = groups.filter { it.steps.isNotEmpty() }
        if (real.size == 1) return real[0].words()
        return real.joinToString(if (all) " and " else " or ") { if (it.steps.size > 1) "(${it.words()})" else it.words() }
    }

    fun save() = (listOf(word(all)) + groups.filter { it.steps.isNotEmpty() }
        .map { g -> word(g.all) + ":" + g.steps.joinToString(",") { it.name } }).joinToString("/")

    companion object {
        val DEFAULT = Rule(false, listOf(Group(false, listOf(Step.PIN, Step.THUMB, Step.PHONE))))

        val OWN = Rule(false, listOf(Group(false, listOf(Step.PIN, Step.THUMB))))

        private fun word(all: Boolean) = if (all) "all" else "any"

        fun load(s: String?): Rule {
            val parts = s?.split("/") ?: return DEFAULT
            val groups = parts.drop(1).mapNotNull { p ->
                val names = p.substringAfter(':', "").split(",")
                val steps = names.mapNotNull { n -> Step.values().firstOrNull { it.name == n } }.distinct()
                if (steps.isEmpty()) null else Group(p.startsWith("all"), steps)
            }
            return if (groups.isEmpty()) DEFAULT else Rule(parts[0] == "all", groups)
        }
    }
}

/** Typed text counts as the same if only curly quotes or outer spaces differ. */
fun sameSentence(typed: String, wanted: String): Boolean {
    fun plain(s: String) = s.replace('\u2019', '\'').replace('\u2018', '\'')
        .replace('\u201C', '"').replace('\u201D', '"').trim()
    return wanted.isNotBlank() && plain(typed) == plain(wanted)
}
