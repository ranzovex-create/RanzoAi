package com.example.live

/** "Stop" is decided on the phone, so it works while a task is running. Only a short order made of stop words counts. */
object StopWords {
    private val split = Regex("[^\\p{L}\\p{M}]+")
    private val stop = setOf("रुको", "रुक", "रुकिए", "रुकिये", "रोको", "रोक", "स्टॉप", "कैंसल", "कैंसिल", "stop", "cancel", "ruko", "ruk", "roko")
    private val filler = setOf("जाओ", "जा", "दो", "दे", "करो", "कर", "करिए", "अभी", "तुरंत", "जार्विस", "बस", "ये", "यह", "वो", "इसे", "उसे", "काम", "सब", "यार", "ना",
        "jarvis", "it", "now", "that", "this", "please", "jao", "do", "karo", "abhi", "bas")

    fun isStop(said: String): Boolean {
        val words = said.lowercase().split(split).filter { it.isNotEmpty() }
        return words.size in 1..6 && words.any { it in stop } && words.all { it in stop || it in filler }
    }
}
