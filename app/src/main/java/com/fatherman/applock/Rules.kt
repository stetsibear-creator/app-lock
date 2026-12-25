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

/** Ways that prove it is him. Done once, they count for every group. */
val PROOF = setOf(Step.PIN, Step.THUMB, Step.PHONE)

/** One thing to do: a way, in one group. Two groups can each ask for their own sentence. */
data class Need(val step: Step, val group: Int)

/**
 * A box of ways: all of them, or any one. [id] tells its settings apart from other groups of the
 * same app. [after] is 0 for a group that always counts, or the minutes of use that switch it on.
 */
data class Group(val all: Boolean, val steps: List<Step>, val id: Int = 0, val after: Int = 0) {
    fun need(s: Step) = Need(s, if (s in PROOF) 0 else id)
    val needs get() = steps.map { need(it) }
    fun met(done: Set<Need>) = if (all) done.containsAll(needs) else needs.any { it in done }
    fun words() = steps.joinToString(if (all) " and " else " or ") { it.title }
}

/**
 * What it takes to open an app: every box, or any one box. Groups that came on after some use are
 * always needed on top of that. No Android code, so it can be tested alone.
 */
data class Rule(val all: Boolean, val groups: List<Group>) {
    private val real get() = groups.filter { it.steps.isNotEmpty() }
    private val always get() = real.filter { it.after == 0 }
    private val extra get() = real.filter { it.after > 0 }

    /** Only the groups that count once the app has been used for [usedMs]. */
    fun active(usedMs: Long) = copy(groups = real.filter { it.after == 0 || usedMs >= it.after * 60_000L })

    private fun alwaysMet(done: Set<Need>) =
        always.isEmpty() || if (all) always.all { it.met(done) } else always.any { it.met(done) }

    fun met(done: Set<Need>) = real.isNotEmpty() && alwaysMet(done) && extra.all { it.met(done) }

    /**
     * What to ask for right after something was finished: the first thing left in the first box that
     * still needs doing. With "any one box" that is the box he already started.
     */
    fun next(done: Set<Need>): Need? {
        val box = if (!alwaysMet(done)) {
            val left = always.filter { !it.met(done) }
            if (all || left.size == 1) left.firstOrNull() else left.firstOrNull { g -> g.needs.any { it in done } }
        } else extra.firstOrNull { !it.met(done) }
        return box?.needs?.firstOrNull { it !in done }
    }

    val steps get() = groups.flatMap { it.steps }.distinct()
    val needs get() = groups.flatMap { it.needs }.distinct()

    /** The group whose settings a way uses. */
    fun home(need: Need) = groups.firstOrNull { need in it.needs }?.id ?: 0

    /** A way this phone can't do right now is swapped for the app PIN, so nothing locks you out. */
    fun usable(can: (Step, Int) -> Boolean) = copy(groups = real.map { g ->
        g.copy(steps = g.steps.map { if (it == Step.PIN || can(it, g.id)) it else Step.PIN }.distinct())
    })

    fun words(): String {
        val now = always
        val base = if (now.size == 1) now[0].words()
        else now.joinToString(if (all) " and " else " or ") { if (it.steps.size > 1) "(${it.words()})" else it.words() }
        val later = extra.sortedBy { it.after }.map { "after ${spent(it.after)}: ${it.words()}" }
        return (listOf(base).filter { it.isNotEmpty() } + later).joinToString(", ").replaceFirstChar { it.uppercase() }
    }

    fun save() = (listOf(word(all)) + real
        .map { g -> "${word(g.all)}~${g.id}~${g.after}:" + g.steps.joinToString(",") { it.name } }).joinToString("/")

    companion object {
        val DEFAULT = Rule(false, listOf(Group(false, listOf(Step.PIN, Step.THUMB))))

        val OWN = Rule(false, listOf(Group(false, listOf(Step.PIN, Step.THUMB))))

        private fun word(all: Boolean) = if (all) "all" else "any"

        fun load(s: String?): Rule {
            val parts = s?.split("/") ?: return DEFAULT
            val groups = parts.drop(1).mapNotNull { p ->
                val names = p.substringAfter(':', "").split(",")
                val steps = names.mapNotNull { n -> Step.values().firstOrNull { it.name == n } }.distinct()
                val head = p.substringBefore(':').split("~")
                if (steps.isEmpty()) null
                else Group(head[0] == "all", steps, head.getOrNull(1)?.toIntOrNull() ?: 0, head.getOrNull(2)?.toIntOrNull() ?: 0)
            }
            return if (groups.isEmpty()) DEFAULT else Rule(parts[0] == "all", groups)
        }
    }
}

/** Minutes as he would say them: "45 min", "1 h", "1 h 30 min". */
fun spent(minutes: Int): String = listOfNotNull(
    (minutes / 60).takeIf { it > 0 }?.let { "$it h" },
    (minutes % 60).takeIf { it > 0 || minutes == 0 }?.let { "$it min" }
).joinToString(" ")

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
