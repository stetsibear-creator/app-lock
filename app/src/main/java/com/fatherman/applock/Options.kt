package com.fatherman.applock

/** The number settings each way has. Saved separately for every app. */
enum class Num(val step: Step, val label: String, val min: Int, val max: Int, val def: Int, val by: Int = 1) {
    PIN_TRIES(Step.PIN, "Wrong tries before a wait", 3, 10, 5),
    PIN_WAIT(Step.PIN, "Seconds to wait after that", 10, 600, 30, 10),
    THUMB_TOUCHES(Step.THUMB, "Touches in a row", 1, 5, 1),
    PHONE_PAUSE(Step.PHONE, "Pause first, in seconds", 0, 120, 0, 5),
    MATH_COUNT(Step.MATH, "Problems to solve", 1, 20, 3),
    WAIT_SECONDS(Step.WAIT, "Seconds to wait", 5, 900, 30, 5),
    WHY_LETTERS(Step.WHY, "Letters to write", 5, 300, 15, 5),
    MINUTES_MAX(Step.MINUTES, "Most minutes", 1, 180, 30, 5),
    MEMORY_SQUARES(Step.MEMORY, "Squares to remember", 3, 10, 5),
    MEMORY_SECONDS(Step.MEMORY, "Seconds to look", 1, 8, 3),
    WALK_STEPS(Step.STEPS, "Steps to walk", 5, 1000, 30, 5),
    LETTERS_COUNT(Step.LETTERS, "Letters to copy", 6, 60, 16, 2);

    fun read(saved: String?) = saved?.toIntOrNull()?.coerceIn(min, max) ?: def
}

/** The other settings. */
const val MATH_LEVEL = "MATH_LEVEL"
const val SENTENCE_CAPS = "SENTENCE_CAPS"
const val WHY_QUESTION = "WHY_QUESTION"
const val WHY_DEFAULT = "Why are you opening it?"

/** The minute choices offered when the most he allows is [max]. */
fun minuteChoices(max: Int) = listOf(1, 5, 10, 15, 30, 45, 60, 90, 120).filter { it < max } + max
