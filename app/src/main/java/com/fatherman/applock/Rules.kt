package com.fatherman.applock

/** One way of proving you mean it. */
enum class Step(val title: String, val hint: String) {
    PIN("App PIN", "Type your 4-digit PIN, then press OK"),
    THUMB("Thumbprint", "Touch the fingerprint sensor"),
    PHONE("Phone lock", "Your phone's own screen lock"),
    SENTENCE("Type my sentence", "Type your own sentence, as exactly as you set"),
    MATH("Math problems", "Solve sums"),
    WAIT("Wait", "Sit through a countdown"),
    WHY("Say why", "Write why you are opening it"),
    MINUTES("Pick how many minutes", "Choose how long it stays open"),
    MEMORY("Memory game", "Tap the squares that lit up"),
    STEPS("Walk", "Get up and walk some steps"),
    CODE("Scan my saved code", "Go to a code you saved and scan it"),
    LETTERS("Copy random letters", "Type a string of random letters");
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

    /**
     * What to ask for right after something was finished: the first thing left in the first box that
     * still needs doing. With "any one box" that is the box he already started.
     */
    fun next(done: Set<Step>): Step? {
        val left = groups.filter { it.steps.isNotEmpty() && !it.met(done) }
        val box = if (all) left.firstOrNull() else left.firstOrNull { g -> g.steps.any { it in done } }
        return box?.steps?.firstOrNull { it !in done }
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
        val DEFAULT = Rule(false, listOf(Group(false, listOf(Step.PIN, Step.THUMB))))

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

/** Curly quotes and line breaks never count against him. */
fun plainText(s: String) = s.replace("\n", "").replace('\u2019', '\'').replace('\u2018', '\'')
    .replace('\u201C', '"').replace('\u201D', '"')

/** Percent of the sentence typed right, comparing letter 1 with letter 1, 2 with 2, and so on. */
fun accuracy(typed: String, wanted: String, caps: Boolean = true): Int {
    fun cased(s: String) = if (caps) s else s.map { it.lowercaseChar() }.joinToString("")
    val a = cased(plainText(typed).trimEnd())
    val b = cased(plainText(wanted).trim())
    if (b.isEmpty()) return 0
    val right = (0 until minOf(a.length, b.length)).count { a[it] == b[it] }
    return right * 100 / maxOf(a.length, b.length)
}
