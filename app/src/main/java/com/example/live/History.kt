package com.example.live

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Past talk stays on the phone. Only the part that is asked for goes to the model, in a small size. Pure Kotlin. */
object History {
    class Line(val time: Long, val role: String, val text: String)

    private fun show(l: Line, chars: Int) =
        "${SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH).format(Date(l.time))} ${if (l.role == "user") "Boss" else "Jarvis"}: ${l.text.replace('\n', ' ').take(chars)}"

    /** [lines] are oldest first. Too much is thinned evenly, so the whole period is still covered, not only its end. */
    fun select(lines: List<Line>, query: String, maxChars: Int = 3000): String {
        if (lines.isEmpty()) return "nothing was said in that period"
        val words = query.lowercase().split(Regex("[\\s,]+")).filter { it.length > 2 }
        // Only the lines that match the most words: one common word must not bury the line that was meant.
        val score = lines.map { l -> words.count { l.text.lowercase().contains(it) } }
        val best = score.maxOrNull() ?: 0
        var picked = if (best == 0) emptyList() else lines.filterIndexed { i, l ->
            score[i] == best || (l.role != "user" && i > 0 && score[i - 1] == best)
        }
        var note = ""
        if (picked.isEmpty()) { picked = lines; if (words.isNotEmpty()) note = "(no line has those words; here is the period)\n" }
        var shown = picked.map { show(it, 160) }
        if (shown.sumOf { it.length + 1 } > maxChars) {
            // Long periods: what the boss said is enough to tell the topics.
            val mine = picked.filter { it.role == "user" }.ifEmpty { picked }
            shown = mine.map { show(it, 80) }
            var step = 2
            val all = shown
            while (shown.sumOf { it.length + 1 } > maxChars && shown.size > 1) shown = all.filterIndexed { i, _ -> i % step == 0 }.also { step++ }
            note += "(long period, shortened)\n"
        }
        return note + shown.joinToString("\n")
    }

    private fun ago(ms: Long): String {
        val minutes = ms / 60_000L
        return if (minutes < 1) "less than a minute" else if (minutes < 60) "$minutes minutes" else "${minutes / 60} hours ${minutes % 60} minutes"
    }

    /** What a new connection starts with: how long ago the last talk was and its last lines. Empty after 12 hours. */
    fun recap(lines: List<Line>, now: Long): String {
        val recent = lines.filter { now - it.time < 12 * 60 * 60_000L && it.text.isNotBlank() }.takeLast(6)
        if (recent.isEmpty()) return ""
        return "The last talk ended ${ago(now - recent.last().time)} ago.\n" + recent.joinToString("\n") { show(it, 100) }
    }
}
