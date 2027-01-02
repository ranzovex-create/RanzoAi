package com.example.live

/** How a job was done in an app after it first went wrong, kept on the phone. Sent only when that app is opened. Pure Kotlin. */
object Lessons {
    const val KEY = "live_lessons"
    const val MAX = 30
    private val secret = Regex("(?i)(\\bpin\\b|password|\\botp\\b|पासवर्ड|पिन)")

    private fun clean(s: String, max: Int) = s.replace(Regex("[\\t\\r\\n]+"), " ").trim().take(max)
    private fun parse(stored: String) = stored.lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }

    /** New stored text, or null when refused. The newest lesson for a topic replaces the old one; an empty one removes it. */
    fun save(stored: String, topic: String, how: String): String? {
        val t = clean(topic, 40).lowercase()
        val h = clean(how, 200)
        if (t.isEmpty() || secret.containsMatchIn(h) || secret.containsMatchIn(t)) return null
        val rest = parse(stored).filter { it.first != t }
        val next = if (h.isEmpty()) rest else (rest + (t to h)).takeLast(MAX)
        return next.joinToString("\n") { "${it.first}\t${it.second}" }
    }

    /** Lessons whose topic starts with the app's name ("youtube: play a short"). */
    fun find(stored: String, app: String): String {
        val a = app.trim().lowercase()
        if (a.length < 3) return ""
        return parse(stored).filter { it.first.startsWith(a) }.takeLast(3).joinToString("\n") { "- ${it.first}: ${it.second}" }
    }
}
