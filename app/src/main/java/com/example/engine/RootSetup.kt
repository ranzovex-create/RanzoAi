package com.example.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.receiver.AutomationReceiver
import com.example.service.JarvisVoiceService
import com.example.utils.PreferencesManager
import com.example.utils.ShellQuote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Root-backed setup is limited to reliability tasks after the user has explicitly enabled
 * always-on mode. It must never silently grant sensitive runtime permissions, notification
 * access, microphone app-ops, or Accessibility access.
 */
object RootSetup {

    private const val TAG = "RootSetup"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = false

    /** Reliability-only command list. Sensitive access is always enabled by the user in Android Settings. */
    fun commandsFor(pkg: String): List<String> =
        listOf("dumpsys deviceidle whitelist +${pkg.trim()}")

    const val ACTION_KEEPALIVE = "com.example.JARVIS_KEEPALIVE"
    private const val BOOT_SCRIPT = "/data/adb/service.d/max_assistant.sh"
    private const val STOP_MARKER = "/data/adb/max_assistant_stopped"
    private const val KEEPALIVE_MS = 10 * 60 * 1000L

    /** Root command that starts the listening service (works even when the app was force-stopped; no Activity needed). */
    fun startCommand(component: String): String =
        "am start-foreground-service --user 0 -n ${ShellQuote.q(component)} -a ${ShellQuote.q(JarvisVoiceService.ACTION_START)}"

    /** Magisk / KernelSU run every script in service.d at boot, as root, before the user unlocks the phone. */
    fun bootScript(component: String): String = """
        #!/system/bin/sh
        # Written by Jarvis only after the user opts in to always-on mode.
        # The explicit Stop action creates this marker; never restart the microphone after that.
        until [ "${'$'}(getprop sys.boot_completed)" = "1" ]; do sleep 5; done
        [ -e ${STOP_MARKER} ] && exit 0
        # The app cannot start before the first unlock: wait until user storage is available.
        until [ -d /sdcard/Android ]; do
          [ -e ${STOP_MARKER} ] && exit 0
          sleep 10
        done
        sleep 10
        [ -e ${STOP_MARKER} ] && exit 0
        ${startCommand(component)}
    """.trimIndent() + "\n"

    private fun keepAliveIntent(context: Context) =
        PendingIntent.getBroadcast(
            context, 7711, Intent(context, AutomationReceiver::class.java).setAction(ACTION_KEEPALIVE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Checks every ~10 minutes that the listening service is alive and starts it again if the system killed it. */
    fun scheduleKeepAlive(context: Context) {
        if (!PreferencesManager.isAlwaysOn(context)) return
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val at = System.currentTimeMillis() + KEEPALIVE_MS
        try {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, keepAliveIntent(context))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, keepAliveIntent(context))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, keepAliveIntent(context))
        }
    }

    /** Starts the listening service now (from a receiver or after being swiped away). Root first, normal start as the fallback. */
    fun startListeningService(context: Context) {
        if (!PreferencesManager.isAlwaysOn(context)) return
        val app = context.applicationContext
        scope.launch {
            val component = ComponentName(app, JarvisVoiceService::class.java).flattenToString()
            val viaRoot = RootCommandEngine.isRootAvailable() && RootCommandEngine.execute(startCommand(component)).success
            if (!viaRoot) {
                try {
                    val i = Intent(app, JarvisVoiceService::class.java).setAction(JarvisVoiceService.ACTION_START)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(i) else app.startService(i)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not start the listening service: ${e.message}")
                }
            }
        }
    }

    /** Tells the Magisk module (its watchdog) that the user stopped Jarvis on purpose, or started it again. */
    fun markStopped(stopped: Boolean) {
        scope.launch {
            if (RootCommandEngine.isRootAvailable()) {
                RootCommandEngine.execute(if (stopped) "touch ${STOP_MARKER}" else "rm -f ${STOP_MARKER}")
            }
        }
    }

    fun restartSoon(context: Context) {
        val app = context.applicationContext
        scope.launch { delay(1500L); startListeningService(app) }
    }

    private const val FULL_SETUP_EVERY_MS = 12 * 60 * 60 * 1000L

    fun run(context: Context) {
        val app = context.applicationContext
        if (running) {
            // A Start tap can arrive while the initial (non-always-on) setup is still finishing.
            // Re-run once after it completes so the user's new opt-in is reflected in the boot script.
            scope.launch {
                delay(2_000L)
                if (!running && PreferencesManager.isAlwaysOn(app)) run(app)
            }
            return
        }
        running = true
        scope.launch {
            try {
                if (!RootCommandEngine.isRootAvailable()) return@launch
                // About twenty root commands used to run at EVERY start and blocked the shared root shell for seconds. Now only when the app was
                // installed or updated, or at most twice a day; otherwise only the cheap parts below run.
                val installKey = try { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime.toString() } catch (_: Exception) { "" }
                val lastKey = PreferencesManager.getString(app, "root_setup_key", "")
                val lastAt = PreferencesManager.getString(app, "root_setup_at", "0").toLongOrNull() ?: 0L
                val due = installKey != lastKey || System.currentTimeMillis() - lastAt > FULL_SETUP_EVERY_MS
                if (due) {
                    PreferencesManager.putString(app, "root_setup_key", installKey)
                    PreferencesManager.putString(app, "root_setup_at", System.currentTimeMillis().toString())
                }
                val alwaysOn = PreferencesManager.isAlwaysOn(app)
                var failed = 0
                if (alwaysOn) {
                    for (cmd in commandsFor(app.packageName)) {
                        if (!RootCommandEngine.execute(cmd).success) failed++
                    }
                    // Keep the boot script in sync with the user's current opt-in, even if the app was updated recently.
                    val component = ComponentName(app, JarvisVoiceService::class.java).flattenToString()
                    RootCommandEngine.execute(
                        "[ -d /data/adb/service.d ] && [ ! -d /data/adb/modules/max_assistant ] && printf %s ${ShellQuote.q(bootScript(component))} > ${ShellQuote.q(BOOT_SCRIPT)} && chmod 755 ${ShellQuote.q(BOOT_SCRIPT)}"
                    )
                    scheduleKeepAlive(app)
                } else {
                    RootCommandEngine.execute("rm -f ${ShellQuote.q(BOOT_SCRIPT)}")
                }
                Log.i(TAG, "Root setup done ($failed reliability command(s) not accepted on this phone)")
                AccessibilityBootstrap.ensure(app)
            } catch (e: Exception) {
                Log.w(TAG, "Root setup failed: ${e.message}")
            } finally {
                running = false
            }
        }
    }
}
