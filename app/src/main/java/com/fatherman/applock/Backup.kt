package com.fatherman.applock

import org.json.JSONArray
import org.json.JSONObject

/**
 * The backup file: every saved setting except the PIN, in one piece of text. No Android code, so
 * it can be tested alone. A new kind of setting has to be added to [kind], or it is not saved.
 */
object Backup {
    private const val APP = "com.fatherman.applock"
    private const val FORMAT = 1

    /** [at] is when the file was saved. */
    class Saved(val at: Long, val settings: Map<String, Any>)

    private enum class Kind { TEXT, NUMBER, LONG, YES, SET }

    /** What is saved under [key]. Null for the PIN and for anything that isn't a setting. */
    private fun kind(key: String): Kind? = when {
        key == "apps" || key == "pinned" -> Kind.SET
        key == "code" || key == "sentence" || key == "library" -> Kind.TEXT
        key == "textNext" -> Kind.NUMBER
        ':' !in key -> null
        else -> when (key.substringBefore(':')) {
            "relock", "opt", "code", "rule", "sentence", "picked", "text", "dname", "dicon", "dstyle" -> Kind.TEXT
            "reset", "accuracy" -> Kind.NUMBER
            "used", "usedDay" -> Kind.LONG
            "notes", "preview", "floating", "widgets", "disguise" -> Kind.YES
            else -> null
        }
    }

    fun write(all: Map<String, *>, at: Long): String {
        val settings = JSONObject()
        for ((key, value) in all) {
            if (kind(key) == null || value == null) continue
            settings.put(key, if (value is Set<*>) JSONArray(value.toList()) else value)
        }
        return JSONObject().put("app", APP).put("format", FORMAT).put("saved", at).put("settings", settings).toString()
    }

    /** Null if this is not a whole backup of this app. */
    fun read(text: String): Saved? = try {
        val file = JSONObject(text)
        if (file.get("app") != APP || file.get("format") != FORMAT) null else {
            val from = file.getJSONObject("settings")
            val settings = HashMap<String, Any>()
            var good = true
            for (key in from.keys()) {
                val v = from.get(key)
                val read: Any? = when (kind(key)) {
                    Kind.TEXT -> v as? String
                    Kind.NUMBER -> (v as? Int)?.let { fit(key, it) }
                    Kind.LONG -> if (v is Int || v is Long) (v as Number).toLong() else null
                    Kind.YES -> v as? Boolean
                    Kind.SET -> (v as? JSONArray)?.let { a ->
                        val items = (0 until a.length()).map { a.get(it) }
                        if (items.all { it is String }) items.map { it as String }.toSet() else null
                    }
                    null -> null
                }
                if (read == null) good = false else settings[key] = read
            }
            if (good && "apps" in settings) Saved(file.getLong("saved"), settings) else null
        }
    } catch (_: Exception) {
        null
    }

    private fun fit(key: String, n: Int) = when {
        key.startsWith("accuracy:") -> n.coerceIn(50, 100)
        key.startsWith("reset:") -> n.coerceIn(0, 24 * 60 - 1)
        else -> n
    }

    /**
     * What gets saved on the phone when [file] is restored. The PIN stays as it is, apps in [never]
     * are not locked, and time already used today ([spent]) never goes down. [day] gives the day that
     * counts now for a reset time.
     */
    fun restored(
        file: Map<String, Any>, pin: String?, never: Set<String>, spent: Map<String, Long>, day: (reset: Int) -> Long
    ): Map<String, Any> {
        val next = HashMap(file)
        next.remove("pin")
        if (pin != null) next["pin"] = pin
        next["apps"] = (file["apps"] as? Set<*>).orEmpty().filterIsInstance<String>().filter { it !in never }.toSet()
        val timed = spent.keys + file.keys.filter { it.startsWith("used:") }.map { it.substringAfter(':') }
        for (app in timed) {
            val today = day(next["reset:$app"] as? Int ?: (4 * 60))
            val old = if (next["usedDay:$app"] == today) next["used:$app"] as? Long ?: 0 else 0
            next["usedDay:$app"] = today
            next["used:$app"] = maxOf(old, spent[app] ?: 0)
        }
        return next
    }

    /** Whether something about how [app] is locked differs between two sets of settings. */
    fun differs(app: String, a: Map<String, *>, b: Map<String, *>): Boolean {
        fun of(m: Map<String, *>) = m.filterKeys { key ->
            val kind = key.substringBefore(':')
            val rest = key.substringAfter(':', "")
            kind != "used" && kind != "usedDay" && kind != "text" &&
                (rest == app || rest.startsWith("$app#") || (kind == "opt" && (rest.startsWith("$app:") || rest.startsWith("$app#"))))
        }
        return of(a) != of(b)
    }
}
