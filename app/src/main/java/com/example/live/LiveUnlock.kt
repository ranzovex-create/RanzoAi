package com.example.live

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager
import com.example.engine.RootCommandEngine
import android.app.KeyguardManager
import android.os.PowerManager
import kotlinx.coroutines.delay

/**
 * Wakes the phone and swipes the lock screen away. This only works for a phone with no lock code. When a PIN is set,
 * the PIN has to be given by the boss each time: it is never saved, logged or remembered.
 */
object LiveUnlock {
    class Outcome(val usable: Boolean, val unlockedByJarvis: Boolean, val message: String)

    /** Two quick system questions, no root and no slow dump: is the lock screen up, or is the screen asleep? */
    private fun locked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return km.isKeyguardLocked || !pm.isInteractive
    }

    suspend fun ensure(context: Context): Outcome {
        if (!locked(context)) return Outcome(true, false, "already unlocked")
        if (!RootCommandEngine.isRootAvailable()) return Outcome(false, false, "the phone is locked and root is not available to open it; ask the boss to unlock it")
        RootCommandEngine.execute("input keyevent 224")   // wake
        delay(500L)
        RootCommandEngine.execute("wm dismiss-keyguard")  // does nothing on a phone with a lock code
        delay(300L)
        if (!locked(context)) return Outcome(true, true, "unlocked")
        val d = DisplayMetrics()
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(d)
        RootCommandEngine.execute("input swipe ${d.widthPixels / 2} ${d.heightPixels * 85 / 100} ${d.widthPixels / 2} ${d.heightPixels * 20 / 100} 250")
        delay(800L)
        return if (!locked(context)) Outcome(true, true, "unlocked by a swipe")
        else Outcome(false, false, "the phone is locked with a PIN. Ask the boss for the PIN (never repeat it aloud), call phone_unlock with it, then repeat the task. If he refuses or has a pattern lock, ask him to unlock it himself.")
    }

    /** The PIN is checked to be 4 to 16 digits, so it cannot carry any command. */
    suspend fun enterPin(context: Context, pin: String): Outcome {
        val digits = pin.filter { it.isDigit() }
        if (digits.length !in 4..16) return Outcome(false, false, "that is not a PIN of 4 to 16 digits; ask again")
        val first = ensure(context)
        if (first.usable) return first
        RootCommandEngine.execute("input text $digits")
        delay(300L)
        RootCommandEngine.execute("input keyevent 66")
        delay(900L)
        return if (!locked(context)) Outcome(true, true, "unlocked with the PIN")
        else Outcome(false, false, "the PIN was not accepted; ask the boss to say it again or to unlock the phone himself")
    }
}
