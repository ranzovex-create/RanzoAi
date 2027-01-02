package com.example.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.service.JarvisAccessibilityService

/**
 * What THIS phone can really do right now, measured, not assumed. The agent reads it before attempting something and the answer
 * names what is missing, so Jarvis says "I cannot, because ..." instead of trying and pretending.
 */
object DeviceCapabilities {

    data class Report(val lines: List<String>, val root: Boolean, val accessibility: Boolean) {
        fun text() = lines.joinToString("\n")
    }

    private fun hasPackage(context: Context, pkg: String): Boolean =
        try { context.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

    private fun granted(context: Context, perm: String) =
        context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    suspend fun report(context: Context): Report {
        val lines = ArrayList<String>()
        lines.add("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")

        val root = try { RootCommandEngine.isRootAvailable() } catch (_: Exception) { false }
        lines.add(if (root) "Root: available (commands run as superuser)" else "Root: NOT available (shell tools, silent app removal, screen taps and unlocking do not work)")
        if (root) {
            val id = try { RootCommandEngine.execute("id -u").stdout.trim() } catch (_: Exception) { "" }
            lines.add("Root user id: ${id.ifBlank { "unknown" }}")
        }
        val a11y = JarvisAccessibilityService.isRunning()
        lines.add(if (a11y) "Accessibility service: running (fast screen reading works)" else "Accessibility service: NOT running (screen reading falls back to the slow root dump)")
        lines.add("Microphone permission: ${if (granted(context, android.Manifest.permission.RECORD_AUDIO)) "granted" else "MISSING"}")
        lines.add("Contacts permission: ${if (granted(context, android.Manifest.permission.READ_CONTACTS)) "granted" else "MISSING (messaging by name will not work)"}")
        lines.add("Camera hardware: ${if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) "present" else "absent"}; permission ${if (granted(context, android.Manifest.permission.CAMERA)) "granted" else "MISSING"}")
        lines.add("Telephony (calls, SMS): ${if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) "present" else "absent"}; call permission ${if (granted(context, android.Manifest.permission.CALL_PHONE)) "granted" else "MISSING (only the dialer opens)"}")
        val listener = try { androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName) } catch (_: Exception) { false }
        lines.add("Notification access: ${if (listener) "granted" else "NOT granted (notifications cannot be read out)"}")
        lines.add("Google Play Store: ${if (hasPackage(context, "com.android.vending")) "installed" else "not installed (app install impossible)"}")
        lines.add("YouTube: ${if (hasPackage(context, "com.google.android.youtube")) "installed" else "not installed"}; WhatsApp: ${if (hasPackage(context, "com.whatsapp")) "installed" else "not installed"}")
        val termux = try { TermuxCommandEngine.isTermuxInstalled(context) } catch (_: Exception) { false }
        lines.add("Termux: ${if (termux) "installed" else "not installed"}")
        val kali = try { root && KaliCommandEngine.isKaliInstalled() } catch (_: Exception) { false }
        lines.add("Kali NetHunter chroot: ${if (kali) "found" else "not found"}")
        return Report(lines, root, a11y)
    }
}
