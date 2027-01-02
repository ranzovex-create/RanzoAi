package com.example.live

/** Jobs that are not finished yet. They outlive the connection and the app. Pure Kotlin: stored as one "id TAB goal TAB note" line each. */
object Goals {
    const val KEY = "live_goals"
    const val MAX = 10
    class Goal(val id: Int, val text: String, val note: String)
    private val secret = Regex("(?i)(\\bpin\\b|password|\\botp\\b|पासवर्ड|पिन)")

    private fun clean(s: String, max: Int) = s.replace(Regex("[\\t\\r\\n]+"), " ").trim().take(max)

    fun parse(stored: String): List<Goal> = stored.lineSequence().mapNotNull { line ->
        val p = line.split('\t')
        val id = p[0].toIntOrNull()
        if (id == null || p.size < 2) null else Goal(id, p[1], p.getOrElse(2) { "" })
    }.toList()

    private fun format(list: List<Goal>) = list.joinToString("\n") { "${it.id}\t${it.text}\t${it.note}" }

    /** New stored text, or null when nothing may be added (empty, secret, or the list is full). The same goal is not added twice. */
    fun add(stored: String, goal: String): String? {
        val text = clean(goal, 200)
        val list = parse(stored)
        if (text.isBlank() || secret.containsMatchIn(text)) return null
        if (list.any { it.text.equals(text, true) }) return stored
        if (list.size >= MAX) return null
        return format(list + Goal((list.maxOfOrNull { it.id } ?: 0) + 1, text, ""))
    }

    fun update(stored: String, id: Int, note: String): String? {
        val list = parse(stored)
        if (list.none { it.id == id } || secret.containsMatchIn(note)) return null
        return format(list.map { if (it.id == id) Goal(id, it.text, clean(note, 120)) else it })
    }

    fun remove(stored: String, id: Int): String? {
        val list = parse(stored)
        return if (list.none { it.id == id }) null else format(list.filter { it.id != id })
    }

    fun describe(stored: String) = parse(stored).joinToString("\n") { "${it.id}. ${it.text}${if (it.note.isEmpty()) "" else " (so far: ${it.note})"}" }
}
