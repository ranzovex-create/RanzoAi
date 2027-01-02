package com.example.engine

import android.os.SystemClock
import android.util.Log

/**
 * Where does the time go? Every voice request is timed stage by stage (context, Gemini, doing the task, wording the reply).
 * The last turns are kept so the user can ask "Jarvis, तुम धीमे क्यों हो?" and Gemini answers from real numbers, and so a slow stage is visible in the log.
 */
object PerfTrace {

    private const val TAG = "PerfTrace"
    private const val KEEP = 30

    data class Turn(val total: Long, val stages: List<Pair<String, Long>>)

    private var startedAt = 0L
    private var lastMark = 0L
    private var stages = ArrayList<Pair<String, Long>>()
    private val done = ArrayDeque<Turn>()

    @Synchronized fun begin() {
        startedAt = SystemClock.elapsedRealtime(); lastMark = startedAt; stages = ArrayList()
    }

    /** Time since the previous mark is credited to [stage]. */
    @Synchronized fun mark(stage: String) {
        if (startedAt == 0L) return
        val now = SystemClock.elapsedRealtime()
        stages.add(Pair(stage, now - lastMark))
        lastMark = now
    }

    @Synchronized fun end(label: String = "") {
        if (startedAt == 0L) return
        val total = SystemClock.elapsedRealtime() - startedAt
        done.addLast(Turn(total, stages.toList()))
        while (done.size > KEEP) done.removeFirst()
        Log.i(TAG, "turn ${total}ms $label: " + stages.joinToString(", ") { "${it.first}=${it.second}ms" })
        startedAt = 0L
    }

    /** Pure (unit-tested): the numbers as plain facts for Gemini to explain. */
    fun summarize(turns: List<Turn>): String {
        if (turns.isEmpty()) return "no commands have been timed yet"
        val avg = turns.map { it.total }.average().toLong()
        val worst = turns.maxByOrNull { it.total }!!
        val perStage = HashMap<String, MutableList<Long>>()
        turns.forEach { t -> t.stages.forEach { perStage.getOrPut(it.first) { mutableListOf() }.add(it.second) } }
        val avgStage = perStage.mapValues { it.value.average().toLong() }.entries.sortedByDescending { it.value }
        val slowest = avgStage.firstOrNull()
        return "last ${turns.size} commands: average ${avg} ms, slowest ${worst.total} ms; average per stage: " +
            avgStage.joinToString(", ") { "${it.key} ${it.value} ms" } +
            (if (slowest != null) "; the stage that costs most on average is '${slowest.key}'" else "")
    }

    @Synchronized fun summary(): String = summarize(done.toList())
}
