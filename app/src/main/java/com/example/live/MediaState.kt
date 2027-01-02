package com.example.live

/** Reads `dumpsys media_session`: is this app's player really playing? Null when it has no session. Pure Kotlin. */
object MediaState {
    private val state = Regex("state=PlaybackState \\{state=(?:[A-Z_]+\\()?(\\d+)")

    fun playing(dump: String, pkg: String): Boolean? {
        var mine = false
        var result: Boolean? = null
        for (line in dump.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("package=")) mine = t == "package=$pkg"
            if (!mine) continue
            val value = state.find(t)?.groupValues?.get(1) ?: continue
            if (value == "3") return true
            result = false
        }
        return result
    }
}
