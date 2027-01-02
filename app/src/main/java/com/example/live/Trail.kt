package com.example.live

/** The steps of the current job. When one failed and the job still ended well, the working steps are worth keeping. Pure Kotlin. */
class Trail {
    private val good = ArrayList<String>()
    private var failed = false
    private var lastOk = false
    private var app = ""

    @Synchronized fun note(inApp: String, step: String, ok: Boolean) {
        lastOk = ok
        if (!ok) { failed = true; return }
        if (inApp.isNotBlank()) app = inApp
        if (step.isNotBlank() && good.lastOrNull() != step) good.add(step)
    }

    /** The app and its working steps, or null when there is nothing to learn. Starts over either way. */
    @Synchronized fun take(): Pair<String, String>? {
        val out = if (failed && lastOk && good.size >= 2 && app.isNotBlank()) app to good.takeLast(6).joinToString(" > ") else null
        good.clear(); failed = false; lastOk = false; app = ""
        return out
    }
}
