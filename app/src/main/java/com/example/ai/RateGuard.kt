package com.example.ai

/**
 * Keeps the app's own text calls under the free per-minute limits, so Google does not have to refuse them.
 * A model that answered 429 rests, and the next one (with its own limit) is used. Pure Kotlin.
 */
object RateGuard {
    const val BACKUP = "gemini-3.1-flash-lite"
    const val PER_MINUTE = 10          // the free limit seen for the lite models is 15
    private const val REST_MS = 60_000L
    private val calls = HashMap<String, ArrayDeque<Long>>()
    private val resting = HashMap<String, Long>()

    /** The first model that may be called now, counted as one call. Null when all are busy: the caller does without. */
    @Synchronized fun take(models: List<String>, now: Long = System.currentTimeMillis()): String? {
        for (m in models.distinct()) {
            if ((resting[m] ?: 0L) > now) continue
            val q = calls.getOrPut(m) { ArrayDeque() }
            while (q.isNotEmpty() && now - q.first() >= 60_000L) q.removeFirst()
            if (q.size >= PER_MINUTE) continue
            q.addLast(now)
            return m
        }
        return null
    }

    @Synchronized fun refused(model: String, now: Long = System.currentTimeMillis()) { resting[model] = now + REST_MS }
}
