package com.example.engine

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.utils.ShellQuote

/**
 * Starts an activity from ANYWHERE: foreground, background, home screen, lock screen.
 *
 * Since Android 10 an app that is not on screen is not allowed to open other apps: `startActivity` from the background service
 * does nothing and does not even throw. That was why Jarvis could do everything while its own screen was open, and nothing at
 * all (YouTube "no result", the clock only "opened") while the user was on the home screen. With root the same intent is started
 * by the system shell (`am start`), which is allowed to start activities at any time. Without root, or if the shell refuses,
 * the normal call is used as before.
 *
 * Throws [ActivityNotFoundException] when nothing can handle the intent, exactly like `startActivity`, so callers keep their fallbacks.
 */
object ActivityLauncher {

    private const val TAG = "ActivityLauncher"

    /** The shell text for an intent. Pure and unit-tested; the URI form carries action, data, package, component and extras. */
    fun amCommand(intent: Intent): String =
        "am start --user 0 -f 0x10000000 " + ShellQuote.q(intent.toUri(Intent.URI_INTENT_SCHEME))

    /** True when the output of `am start` tells that the activity was not started. */
    fun amFailed(output: String): Boolean {
        val o = output.lowercase()
        return o.contains("error:") || o.contains("error type") || o.contains("unable to resolve") || o.contains("exception") || o.contains("does not exist")
    }

    suspend fun start(context: Context, intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (RootCommandEngine.isRootAvailable()) {
            try {
                val res = RootCommandEngine.execute(amCommand(intent))
                val text = res.stdout + " " + res.stderr
                if (res.success && !amFailed(text)) return
                Log.w(TAG, "am start did not work (${text.take(120)}), using startActivity")
            } catch (e: Exception) {
                Log.w(TAG, "am start failed: ${e.message}")
            }
        }
        context.startActivity(intent)
    }
}
