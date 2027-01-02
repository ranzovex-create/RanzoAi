package com.example.live

/**
 * Is this speech meant for Jarvis? Family talk in the same room must neither get an answer nor start a task.
 * Pure rules, so they can be tested on a computer.
 */
object Addressing {
    private val zeroWidth = Regex("[\\u200b-\\u200d\\u00ad\\ufeff]")
    // jarvis, jarves, jar vis, jarvish ...
    private val latin = Regex("\\bj[aeo]r?\\s?v[iey][sz]h?\\b")
    // जार्विस, जारविस, जर्विस, जारवीस, ज़ारविस ...
    private val devanagari = Regex("ज़?[ाअ]?र्?\\s?व[िी]?[सश]")

    /** True when the name is somewhere in the text, at the start, the middle or the end. */
    fun mentionsName(text: String): Boolean {
        val t = zeroWidth.replace(text, "").lowercase()
        return latin.containsMatchIn(t) || devanagari.containsMatchIn(t)
    }

    /**
     * One yes/no for the whole turn. Any single reason is enough:
     * the button is held, the name was said (by phone or by the server's transcript), Jarvis spoke a moment ago and may be answered,
     * a question of his is waiting for yes or no, or the text came from the phone itself (typed box, announcement).
     */
    fun addressed(
        buttonHeld: Boolean, nameSaid: Boolean, followUpOpen: Boolean, answerWaiting: Boolean, fromPhone: Boolean
    ) = buttonHeld || nameSaid || followUpOpen || answerWaiting || fromPhone
}
