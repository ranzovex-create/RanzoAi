package com.example.live

import kotlin.math.sqrt

/** The owner's voice as a few number vectors, and the rule for "is this him". Pure Kotlin. */
class VoicePrint(val anchors: List<FloatArray>, val learned: List<FloatArray>, val threshold: Float) {

    /** Mean of the three closest samples: one odd sample neither lets a stranger in nor keeps the owner out. */
    fun score(v: FloatArray): Float = (anchors + learned).map { cosine(it, v) }.sortedDescending().take(3).average().toFloat()

    /**
     * [level] is strict, normal or loose. A very short word carries little voice, so it gets some slack only while the owner
     * was verified moments ago.
     */
    fun accepts(v: FloatArray, level: String, short: Boolean, recentlyVerified: Boolean): Boolean {
        val need = threshold + when (level) { "strict" -> 0.06f; "loose" -> -0.07f; else -> 0f }
        return score(v) >= if (short && recentlyVerified) need - 0.10f else need
    }

    /** A very clear match is kept too, so the print follows the voice (morning, cold, another room). The first samples never change. */
    fun learn(v: FloatArray): VoicePrint =
        if (score(v) < threshold + 0.2f) this else VoicePrint(anchors, (learned + listOf(v)).takeLast(6), threshold)

    fun encode(): String = "$threshold\n" + (anchors.map { "A" to it } + learned.map { "L" to it })
        .joinToString("\n") { (kind, v) -> kind + " " + v.joinToString(",") }

    companion object {
        const val SEGMENTS = 12
        private const val MIN_GOOD = 8

        fun cosine(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 0f
            var dot = 0f; var x = 0f; var y = 0f
            for (i in a.indices) { dot += a[i] * b[i]; x += a[i] * a[i]; y += b[i] * b[i] }
            return if (x == 0f || y == 0f) 0f else dot / sqrt(x * y)
        }

        fun decode(text: String): VoicePrint? = runCatching {
            val lines = text.lines().filter { it.isNotBlank() }
            fun vectors(kind: String) = lines.drop(1).filter { it.startsWith("$kind ") }.map { l -> l.substring(2).split(',').map { it.toFloat() }.toFloatArray() }
            VoicePrint(vectors("A"), vectors("L"), lines[0].toFloat()).takeIf { it.anchors.isNotEmpty() }
        }.getOrNull()

        /**
         * Builds a print from the recorded pieces. Pieces unlike the rest (noise, another person talking) are left out.
         * The pass mark comes from how alike the owner's own pieces are, kept inside limits measured for this model.
         */
        fun enroll(segments: List<FloatArray>): VoicePrint? {
            fun alike(v: FloatArray, others: List<FloatArray>) = others.filter { it !== v }.map { cosine(it, v) }.sortedDescending().take(3).average().toFloat()
            val good = segments.filter { alike(it, segments) >= 0.45f }
            if (good.size < MIN_GOOD) return null
            val own = good.map { alike(it, good) }.sorted()
            return VoicePrint(good, emptyList(), (own[own.size / 10] - 0.18f).coerceIn(0.42f, 0.52f))
        }
    }
}
