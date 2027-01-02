package com.example.live

/** Code-level check of what the user really said. The model's word alone is never treated as consent. */
object VoiceConsent {
    private val split = Regex("[^\\p{L}\\p{M}]+")
    private val no = setOf("नहीं", "नही", "मत", "रुको", "रोको", "रहने", "कैंसल", "no", "not", "dont", "don", "stop", "cancel", "nahi", "nahin", "mat", "ruko", "roko")
    private val yes = setOf("हाँ", "हां", "हा", "जी", "ठीक", "बिल्कुल", "yes", "yeah", "haan", "han", "ok", "okay", "confirm", "sure")
    private val send = listOf("भेज", "बोल दो", "लिख दो", "send", "bhej", "reply")

    // Hard to take back: money, deleting, removing, publishing. These always ask.
    private val hard = Regex("\\b(pay|delete|remove|uninstall|buy|order|transfer|format|reset|logout|block|publish|post)|sign ?out|भुगतान|हटा|मिटा|खरीद", RegexOption.IGNORE_CASE)
    // Sending is what the user just asked for, so it needs no second question.
    private val sendButton = Regex("\\b(send|share|submit)|भेज|साझा", RegexOption.IGNORE_CASE)

    /** A button whose words mean money leaves, something is lost or something goes public. */
    fun isRiskyLabel(label: String) = hard.containsMatchIn(label.replace('_', ' '))
    fun isSendLabel(label: String) = sendButton.containsMatchIn(label.replace('_', ' '))

    /** Did the user say this name himself? Any word of the name counts, so "Rahul" matches "Rahul Sharma". */
    fun mentions(said: String, name: String?): Boolean {
        val spoken = words(said).toSet()
        return name != null && words(name).filter { it.length > 1 }.any { it in spoken }
    }

    private fun words(s: String) = s.lowercase().split(split).filter { it.isNotBlank() }

    fun isNo(said: String) = words(said).any { it in no }
    fun isYes(said: String) = !isNo(said) && words(said).any { it in yes }
    private val share = listOf("share", "शेयर", "सेंड")
    fun asksToShare(said: String) = asksToSend(said) || (!isNo(said) && share.any { said.lowercase().contains(it) })
    fun asksToSend(said: String) = !isNo(said) && send.any { said.lowercase().contains(it) }
}
