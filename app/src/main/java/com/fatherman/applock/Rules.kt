package com.fatherman.applock

/** One way of proving you mean it. */
enum class Step(val title: String, val hint: String, val short: String) {
    PIN("App PIN", "Type your 4-digit PIN, then press OK", "your App PIN"),
    THUMB("Thumbprint", "Touch the fingerprint sensor", "your thumbprint"),
    PHONE("Phone lock", "Your phone's own screen lock", "your phone lock"),
    SENTENCE("Type my sentence", "Type a sentence of yours, or a random one from several", "typing your sentence"),
    MATH("Math problems", "Solve sums", "math problems"),
    WAIT("Wait", "Sit through a countdown", "a wait"),
    WHY("Say why", "Write why you are opening it", "saying why"),
    MINUTES("Pick how many minutes", "Choose how long it stays open", "picking the minutes"),
    MEMORY("Memory game", "Tap the squares that lit up", "a memory game"),
    STEPS("Walk", "Get up and walk some steps", "a walk"),
    CODE("Scan my saved code", "Go to a code you saved and scan it", "scanning your code"),
    LETTERS("Copy random letters", "Type a string of random letters", "copying letters");
}

/** Options that prove it is him. Done once, they count for every step. */
val PROOF = setOf(Step.PIN, Step.THUMB, Step.PHONE)

/** One thing to do: an option of one step. Two steps can each ask for their own sentence. */
data class Need(val step: Step, val group: Int)

/**
 * What he sees as one step: any one of its options is enough. [id] tells its settings apart from
 * other steps of the same app. [after] is 0 if it is always needed, or the minutes of use that bring it in.
 */
data class Group(val steps: List<Step>, val id: Int = 0, val after: Int = 0) {
    fun need(s: Step) = Need(s, if (s in PROOF) 0 else id)
    val needs get() = steps.map { need(it) }
    fun met(done: Set<Need>) = needs.any { it in done }
}

/** What it takes to open an app: every step, by any one option of each. No Android code, so it can be tested alone. */
data class Rule(val groups: List<Group>) {
    private val real get() = groups.filter { it.steps.isNotEmpty() }

    /** Only the steps that are needed once the app has been used for [usedMs]. */
    fun active(usedMs: Long) = Rule(real.filter { it.after == 0 || usedMs >= it.after * 60_000L })

    fun met(done: Set<Need>) = real.isNotEmpty() && real.all { it.met(done) }

    /** What to ask for next: the first option of the first step that is not done. */
    fun next(done: Set<Need>): Need? = real.firstOrNull { !it.met(done) }?.needs?.firstOrNull()

    val steps get() = groups.flatMap { it.steps }.distinct()
    val needs get() = groups.flatMap { it.needs }.distinct()

    /** The step whose settings an option uses. */
    fun home(need: Need) = groups.firstOrNull { need in it.needs }?.id ?: 0

    /** An option this phone can't do right now is swapped for the app PIN, so nothing locks you out. */
    fun usable(can: (Step, Int) -> Boolean) = Rule(real.map { g ->
        g.copy(steps = g.steps.map { if (it == Step.PIN || can(it, g.id)) it else Step.PIN }.distinct())
    })

    /** The whole lock in one or two sentences. [sentences] gives the ones a step picks from. */
    fun words(sentences: (Int) -> List<String>): String {
        fun say(g: Group) = g.steps.joinToString(" or ") { s ->
            val from = if (s == Step.SENTENCE) sentences(g.id) else emptyList()
            val own = from.firstOrNull().orEmpty().trim().trimEnd('.', ',')
            if (own.isEmpty()) s.short
            else if (from.size > 1) "typing 1 of ${from.size} sentences, picked at random"
            else "typing \"" + (if (own.length > 28) own.take(27).trim() + "\u2026" else own) + "\""
        }
        val now = real.filter { it.after == 0 }
        val later = real.filter { it.after > 0 }.groupBy { it.after }.toSortedMap()
        if (real.isEmpty()) return "Nothing picked yet."
        val first = if (now.isEmpty()) "Not locked at first." else "Opens with " + now.joinToString(", then ") { say(it) } + "."
        return first + later.entries.joinToString("") { (after, them) ->
            "\nAfter ${spent(after)} of use, " + (if (now.isEmpty()) "opens with " else "also needs ") + them.joinToString(", then ") { say(it) } + "."
        }
    }

    fun save() = (listOf(HEAD) + real.map { g -> "any~${g.id}~${g.after}:" + g.steps.joinToString(",") { it.name } }).joinToString("/")

    companion object {
        /** How a rule saved by v 4.0 or later begins. */
        const val HEAD = "steps"

        val DEFAULT = Rule(listOf(Group(listOf(Step.PIN, Step.THUMB))))
        val OWN = DEFAULT

        fun load(s: String?): Rule {
            val groups = s?.split("/")?.drop(1)?.mapNotNull { group(it) } ?: return DEFAULT
            return if (groups.isEmpty()) DEFAULT else Rule(groups)
        }

        fun group(part: String): Group? {
            val steps = part.substringAfter(':', "").split(",").mapNotNull { n -> Step.values().firstOrNull { it.name == n } }.distinct()
            val head = part.substringBefore(':').split("~")
            return if (steps.isEmpty()) null else Group(steps, head.getOrNull(1)?.toIntOrNull() ?: 0, head.getOrNull(2)?.toIntOrNull() ?: 0)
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
