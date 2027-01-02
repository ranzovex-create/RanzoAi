package com.example.tts

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * One shared record of EVERYTHING Jarvis says out loud: the voice service's answers AND the independent speech used for
 * notifications, calls and automations.
 *
 * Why it exists: notification announcements used the independent TTS path, which the voice service knew nothing about.
 * The microphone heard the announcement, treated it as the user's words and answered it. Now the microphone asks this
 * object two questions before it believes a sound: "is Jarvis talking right now?" and "did Jarvis just say these words?".
 */
object SpeechActivity {
    private data class Spoken(val text: String, val at: Long)

    private val recent = CopyOnWriteArrayList<Spoken>()
    private val independent = AtomicInteger(0)

    @Volatile private var independentStartedAt = 0L

    /** When the last independent (notification / call / automation) utterance ended. */
    @Volatile var lastEndAt: Long = 0L
        private set

    /** True while an independent utterance is being spoken (it expires by itself after 45 s in case a callback was lost). */
    val isSpeaking: Boolean
        get() = independent.get() > 0 && System.currentTimeMillis() - independentStartedAt < 45_000L

    fun begin(text: String) {
        independent.incrementAndGet()
        independentStartedAt = System.currentTimeMillis()
        remember(text)
    }

    fun end() {
        if (independent.decrementAndGet() < 0) independent.set(0)
        lastEndAt = System.currentTimeMillis()
    }

    /** Forget a stuck "speaking" state (used when speech is stopped on purpose). */
    fun reset() {
        independent.set(0)
        lastEndAt = System.currentTimeMillis()
    }

    /** Remember words Jarvis spoke so the microphone can recognise them as an echo. */
    fun remember(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val now = System.currentTimeMillis()
        recent.add(Spoken(t, now))
        // keep the last 12 lines and nothing older than two minutes
        while (recent.size > 12) recent.removeAt(0)
        recent.removeAll { now - it.at > 120_000L }
    }

    private fun tokens(s: String): List<String> =
        s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").split(Regex("\\s+")).filter { it.length > 1 }

    /**
     * True when most of [heard] consists of words that Jarvis itself said in the last [windowMs] milliseconds.
     * Short answers like "हाँ" or "रुको" are never treated as echo (they are too short to judge).
     */
    fun looksLikeRecentSpeech(heard: String, windowMs: Long = 40_000L): Boolean {
        val words = tokens(heard)
        if (words.size < 3) return false
        val now = System.currentTimeMillis()
        val spoken = recent.filter { now - it.at <= windowMs }.flatMap { tokens(it.text) }.toSet()
        if (spoken.isEmpty()) return false
        val hit = words.count { it in spoken }
        return hit.toDouble() / words.size.toDouble() >= 0.6
    }
}
