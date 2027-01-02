package com.example.engine

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.service.JarvisAccessibilityService
import com.example.utils.ShellQuote
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * If the user already enabled Jarvis Accessibility but Android has not bound it (after an update,
 * force-stop or crash), root may rebind that already-enabled service. This class never enables
 * Accessibility or adds Jarvis to the enabled list on the user's behalf.
 */
object AccessibilityBootstrap {

    private const val TAG = "A11yBootstrap"
    private val mutex = Mutex()
    @Volatile private var lastAttemptMs = 0L

    suspend fun ensure(context: Context): JarvisAccessibilityService? {
        JarvisAccessibilityService.instance?.let { return it }
        return mutex.withLock {
            JarvisAccessibilityService.instance?.let { return@withLock it }
            val now = SystemClock.elapsedRealtime()
            if (now - lastAttemptMs < 45_000L) return@withLock waitForInstance(2500L)
            lastAttemptMs = now
            if (!RootCommandEngine.isRootAvailable()) return@withLock null

            val component = ComponentName(context, JarvisAccessibilityService::class.java).flattenToString()
            val current = RootCommandEngine.execute("settings get secure enabled_accessibility_services").stdout.trim()
            val enabled = current.split(':').map { it.trim() }.any { it.equals(component, ignoreCase = true) }
            // Never turn Accessibility on for itself. The user must enable it in Android Settings first.
            if (!enabled) {
                Log.i(TAG, "Accessibility has not been enabled by the user; not changing secure settings")
                return@withLock null
            }
            val others = current.split(':').map { it.trim() }.filter { it.isNotEmpty() && it != "null" && it != component }
            Log.i(TAG, "Accessibility was already user-enabled but is not bound; attempting a service rebind")

            RootCommandEngine.execute(
                if (others.isEmpty()) "settings delete secure enabled_accessibility_services"
                else "settings put secure enabled_accessibility_services ${ShellQuote.q(others.joinToString(":"))}"
            )
            delay(700L)
            RootCommandEngine.execute(
                "settings put secure enabled_accessibility_services ${ShellQuote.q((others + component).joinToString(":"))}; " +
                    "settings put secure accessibility_enabled 1"
            )
            waitForInstance(5000L)
        }
    }

    private suspend fun waitForInstance(timeoutMs: Long): JarvisAccessibilityService? {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            JarvisAccessibilityService.instance?.let { return it }
            delay(120L)
        }
        return JarvisAccessibilityService.instance
    }

    const val NOT_RUNNING_MESSAGE =
        "Jarvis की Accessibility सेवा चल नहीं रही और मैं उसे अपने आप चालू नहीं कर पाया। सेटिंग्स में Accessibility खोलकर Jarvis को एक बार बंद करके फिर चालू कीजिए।"
}
