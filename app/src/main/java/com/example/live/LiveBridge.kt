package com.example.live

/** While a live session runs, announcements are spoken by it, so Jarvis never hears a second voice of its own. */
object LiveBridge {
    @Volatile var session: LiveSession? = null
    fun speaking(): Boolean = session?.speaking() == true
    fun holdToTalk(on: Boolean) { session?.pushToTalk(on) }
    fun announce(text: String): Boolean = session?.announce(text) == true
}
