package com.example.engine

import android.content.Context
import android.util.Log
import com.example.utils.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Device authentication remains user-controlled. Jarvis may detect that the screen is locked,
 * but it never stores, types, or submits a lock-screen PIN and never dismisses keyguard.
 * PIN-like text is still redacted from chat history before it can be stored or sent to a model.
 */
object ScreenUnlock {

    private const val TAG = "ScreenUnlock"
    private const val KEY_PIN = "unlock_pin"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---------------------------------------------------------------- pure helpers (unit-tested)
    private val PIN_WORDS = "(?:(?<![A-Za-z])pin(?![A-Za-z])|पिन|passcode|पासकोड|password|पासवर्ड|लॉक\\s*कोड|lock\\s*code|unlock\\s*code)"

    /** "मेरा PIN 1 2 3 4 है" -> "1234". Digits spoken one by one or together; null when there is no 4-8 digit PIN. */
    fun extractPin(text: String): String? {
        val m = Regex("(?i)$PIN_WORDS\\D{0,20}((?:\\d[\\s-]?){4,8})").find(text) ?: return null
        val digits = m.groupValues[1].filter { it.isDigit() }
        return digits.takeIf { it.length in 4..8 }
    }

    /** Is the user telling Jarvis to remember a PIN (and not just mentioning a number after the word PIN)? */
    fun isSavePinRequest(text: String): Boolean =
        extractPin(text) != null && Regex("(?i)(याद|रख|save|remember|set|store|सेव|है|is)").containsMatchIn(text)

    fun isForgetPinRequest(text: String): Boolean =
        Regex("(?i)$PIN_WORDS").containsMatchIn(text) && Regex("(?i)(भूल|हटा|मिटा|delete|forget|remove|clear)").containsMatchIn(text)

    /** For anything that is stored or logged: a PIN, password or lock code is replaced by dots. */
    fun redactSecrets(text: String): String =
        Regex("(?i)($PIN_WORDS\\D{0,20})((?:\\d[\\s-]?){3,12})").replace(text) { it.groupValues[1] + "••••" }

    /** Locked when the screen is asleep or the lock screen is showing. Parses the `dumpsys` text; unknown means "not locked". */
    fun parseLocked(windowDump: String, powerDump: String): Boolean {
        val asleep = Regex("mWakefulness=(Asleep|Dozing)", RegexOption.IGNORE_CASE).containsMatchIn(powerDump)
        val keyguard = Regex("(isKeyguardShowing|mShowingLockscreen|mDreamingLockscreen|isStatusBarKeyguardShowing)\\s*=\\s*true", RegexOption.IGNORE_CASE)
            .containsMatchIn(windowDump)
        return asleep || keyguard
    }

    // ---------------------------------------------------------------- the PIN
    fun hasPin(context: Context): Boolean = false

    /** Remove any PIN saved by an older build. Device authentication must stay user-controlled. */
    fun clearStoredPin(context: Context) {
        PreferencesManager.putString(context, KEY_PIN, "")
    }

    /** Handles PIN-related speech without ever storing or using a lock-screen credential. */
    fun handlePinCommand(context: Context, text: String): String? {
        if (isSavePinRequest(text)) {
            clearStoredPin(context)
            return "सुरक्षा कारणों से मैं आपके फोन का लॉक PIN याद या इस्तेमाल नहीं कर सकता। फोन को आप खुद अनलॉक करें; उसके बाद मैं काम जारी रखूँगा।"
        }
        if (isForgetPinRequest(text)) {
            clearStoredPin(context)
            return "पुराना सेव किया हुआ PIN साफ़ कर दिया। अब फोन लॉक होने पर आपको खुद अनलॉक करना होगा।"
        }
        return null
    }

    // ---------------------------------------------------------------- state and unlocking
    suspend fun isLocked(): Boolean {
        val out = RootCommandEngine.execute(
            "dumpsys window | grep -iE 'isKeyguardShowing|mShowingLockscreen|mDreamingLockscreen|isStatusBarKeyguardShowing'; echo ---POWER---; dumpsys power | grep -m1 mWakefulness="
        ).stdout
        val parts = out.split("---POWER---")
        return parseLocked(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" })
    }

    /** True when the screen is usable afterwards. [unlockedByJarvis] tells the caller it should lock the phone again when it is done. */
    data class Result(val usable: Boolean, val unlockedByJarvis: Boolean, val reason: String)

    suspend fun ensureUnlocked(context: Context): Result {
        if (!RootCommandEngine.isRootAvailable()) return Result(false, false, "root cannot verify the lock state; unlock the phone yourself")
        if (!isLocked()) return Result(true, false, "already unlocked")
        return Result(false, false, "the phone is locked; unlock it yourself before Jarvis continues")
    }

    /** Puts the screen to sleep a few seconds after a task that Jarvis unlocked the phone for. */
    fun lockLater(delayMs: Long = 8000L) {
        scope.launch {
            delay(delayMs)
            try { RootCommandEngine.execute("input keyevent 223") } catch (e: Exception) { Log.w(TAG, "lock failed: ${e.message}") }
        }
    }
}
