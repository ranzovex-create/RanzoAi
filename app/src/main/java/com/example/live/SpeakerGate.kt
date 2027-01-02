package com.example.live

/**
 * Sits between the microphone and Gemini. Sound is held on the phone until the voice is checked; only the owner's goes out.
 * Frames are 100 ms. Pure Kotlin: the check itself is passed in.
 */
class SpeakerGate(private val check: (audio: List<ByteArray>, short: Boolean) -> Boolean) {
    private val held = ArrayDeque<Pair<ByteArray, Boolean>>()   // frame, is it speech
    private val window = ArrayDeque<ByteArray>()                // speech frames since the last check, while sending
    private var voiced = 0
    private var quiet = 0

    fun reset() { held.clear(); window.clear(); voiced = 0; quiet = 0 }

    private fun speech() = held.filter { it.second }.map { it.first }

    /** Before anything is sent. Returns the held sound once the owner is recognised, otherwise null. */
    fun listen(frame: ByteArray, voice: Boolean): List<ByteArray>? {
        held.addLast(frame to voice)
        while (held.size > MAX_HELD) { if (held.removeFirst().second) voiced-- }
        if (voice) { voiced++; quiet = 0 } else quiet++
        val ended = quiet >= 6
        if (voiced >= ENOUGH || (ended && voiced >= 2)) {
            if (check(speech(), voiced < ENOUGH)) {
                val out = held.map { it.first }
                reset()
                return out
            }
            if (ended) reset() else {
                // Somebody else, perhaps with the owner about to speak: drop the oldest half and check again soon.
                while (held.size > MAX_HELD / 3) held.removeFirst()
                voiced = held.count { it.second }.coerceAtMost(ENOUGH - 8)
            }
        } else if (quiet >= 10) reset()
        return null
    }

    /** While sending: every two seconds of speech is checked again, so a TV cannot ride on the owner's sentence. */
    fun stillOwner(frame: ByteArray, voice: Boolean): Boolean {
        if (!voice) return true
        window.addLast(frame)
        if (window.size < 20) return true
        val ok = check(window.toList(), true)   // he was just verified, so the rest of his sentence gets some slack
        window.clear()
        return ok
    }

    private companion object {
        const val ENOUGH = 14      // 1.4 s of speech gives a dependable answer
        const val MAX_HELD = 45
    }
}
