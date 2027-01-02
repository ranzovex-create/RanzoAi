package com.example.engine

import android.content.Context
import com.example.learning.PhraseBank
import com.example.learning.StyleLearner

/**
 * Backchannel: the small spoken sounds a person makes while thinking or listening ("हम्म...", "अच्छा...", "okay...").
 *
 * Nothing is hard-coded: the sounds are written by Gemini in the user's style (PhraseBank) and mixed with the little words the
 * user says often (StyleLearner).
 */
object Backchannel {
    @Volatile private var lastPick: String = ""

    /** Words the user says that are short enough to be used as a sound by Jarvis. */
    private fun learnedShort(context: Context): List<String> =
        StyleLearner.userFillers(context)
            .filter { it.length <= 7 && it !in listOf("yaar", "bhai", "bro", "यार", "भाई", "बॉस") }
            .map { "$it..." }

    /**
     * A thinking sound for a sentence that needs some thought, or null when the sentence is a quick command
     * (a command gets its answer fast; chatter before it would only slow it down).
     */
    fun thinkingFiller(context: Context, userText: String): String? {
        if (!needsThought(userText)) return null
        val own = learnedShort(context).filter { it != lastPick }
        // Mostly Gemini-written sounds; now and then one of the user's own little words.
        val pick = (if (own.isNotEmpty() && kotlin.random.Random.nextInt(4) == 0) own.random() else PhraseBank.pick("filler", context))
            ?: own.randomOrNull() ?: return null
        lastPick = pick
        return pick
    }

    /** What Jarvis says right after the user told it to stop: written by Gemini ahead of time, or silence. */
    fun acknowledgement(context: Context): String? = PhraseBank.pick("ack", context)

    /** Questions and longer sentences take thought; short imperative commands do not. Pure, unit-tested. */
    fun needsThought(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val words = t.split(Regex("\\s+")).size
        val lower = t.lowercase()
        val question = t.endsWith("?") ||
            Regex("(?<![\\p{L}\\p{M}])(क्या|क्यों|कैसे|कौन|कब|कहाँ|कहां|कितना|कितने|समझाओ|बताओ|what|why|how|who|explain|tell me)(?![\\p{L}\\p{M}])").containsMatchIn(lower)
        val command = Regex("(?<![\\p{L}\\p{M}])(खोलो|चलाओ|लगाओ|बंद|चालू|भेजो|मैसेज|कॉल|अलार्म|वॉल्यूम|volume|open|play|call|send|alarm|stop)(?![\\p{L}\\p{M}])").containsMatchIn(lower)
        return when {
            words >= 7 -> !command || question
            question -> words >= 3
            else -> false
        }
    }
}
