package com.example.live

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import com.example.brain.PrivacyClassifier
import com.example.brain.PrivacyLevel
import com.example.service.JarvisNotificationListenerService

/** Notifications (read and direct reply, without opening the app) and media keys. */
class LivePhone(private val context: Context) {
    private var listed: List<StatusBarNotification> = emptyList()

    @Synchronized fun notifications(app: String): String {
        val service = JarvisNotificationListenerService.instance ?: return "notification access is off"
        val all = try { service.activeNotifications } catch (e: SecurityException) { return "notification access was refused" }
        listed = all.filter { !it.isOngoing && it.packageName != context.packageName && (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
            .filter { app.isBlank() || it.packageName.contains(app.trim().lowercase()) }
            .sortedByDescending { it.postTime }.take(10)
        if (listed.isEmpty()) return "no notifications"
        val counts = listed.groupingBy { it.packageName + (it.notification.extras.getCharSequence(Notification.EXTRA_TITLE) ?: "") }.eachCount()
        val seen = HashSet<String>()
        val minutes = { n: StatusBarNotification -> (System.currentTimeMillis() - n.postTime) / 60_000 }
        return listed.mapIndexed { i, n ->
            val extras = n.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            // Codes, bank and private messages never leave the phone.
            val level = PrivacyClassifier.classifyLocally(title, body, false)
            val hidden = level == PrivacyLevel.OTP || level == PrivacyLevel.BANK || level == PrivacyLevel.PRIVATE
            val shown = if (hidden) "(private, ask the user to read it on the screen)" else body.take(200)
            val group = n.packageName + title
            val more = (counts[group] ?: 1) - 1
            // One line per conversation: the newest message, how many more came, and how long ago.
            if (!seen.add(group)) null
            else "$i. ${n.packageName.substringAfterLast('.')} | ${title.take(60)} | $shown${if (more > 0) " (+$more more)" else ""} | ${minutes(n)} min ago${if (replyAction(n) != null) " [can reply]" else ""}"
        }.filterNotNull().joinToString("\n")
    }

    private fun replyAction(n: StatusBarNotification) = n.notification.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }

    /** Who a reply to notification [index] would go to. Null when it cannot be replied to. */
    @Synchronized fun recipient(index: Int): String? {
        val n = listed.getOrNull(index) ?: return null
        if (replyAction(n) == null) return null
        return n.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: n.packageName
    }

    @Synchronized fun reply(index: Int, text: String): Boolean {
        val action = listed.getOrNull(index)?.let { replyAction(it) } ?: return false
        val inputs = action.remoteInputs ?: return false
        val intent = Intent()
        val values = Bundle()
        inputs.forEach { values.putCharSequence(it.resultKey, text) }
        RemoteInput.addResultsToIntent(inputs, intent, values)
        return try { action.actionIntent.send(context, 0, intent); true } catch (e: android.app.PendingIntent.CanceledException) { false }
    }

    fun media(action: String): Boolean {
        val code = when (action.lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return false
        }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return true
    }
}

/** Phone switches that need root, each a fixed command with checked values, never free text. */
object PhoneControl {
    private val keys = mapOf(
        "home" to 3, "back" to 4, "enter" to 66, "search" to 84, "menu" to 82, "power" to 26, "volume_up" to 24, "volume_down" to 25,
        "mute" to 164, "play_pause" to 85, "next" to 87, "previous" to 88, "camera" to 27, "tab" to 61, "delete" to 67, "escape" to 111,
        "up" to 19, "down" to 20, "left" to 21, "right" to 22, "app_switch" to 187
    )
    private val pages = mapOf(
        "wifi" to "android.settings.WIFI_SETTINGS", "bluetooth" to "android.settings.BLUETOOTH_SETTINGS", "display" to "android.settings.DISPLAY_SETTINGS",
        "battery" to "android.settings.BATTERY_SAVER_SETTINGS", "apps" to "android.settings.APPLICATION_SETTINGS", "location" to "android.settings.LOCATION_SOURCE_SETTINGS",
        "accessibility" to "android.settings.ACCESSIBILITY_SETTINGS", "developer" to "android.settings.APPLICATION_DEVELOPMENT_SETTINGS",
        "sound" to "android.settings.SOUND_SETTINGS", "storage" to "android.settings.INTERNAL_STORAGE_SETTINGS", "date" to "android.settings.DATE_SETTINGS",
        "language" to "android.settings.LOCALE_SETTINGS", "security" to "android.settings.SECURITY_SETTINGS", "privacy" to "android.settings.PRIVACY_SETTINGS",
        "network" to "android.settings.WIRELESS_SETTINGS", "nfc" to "android.settings.NFC_SETTINGS", "settings" to "android.settings.SETTINGS"
    )
    val actions = "mobile_data, airplane, dnd, ringer, screen, key, settings, location, notification_access, accessibility"

    /** True for the few that cut Jarvis off or lock the phone: they get one spoken question. */
    fun needsAsk(action: String, value: String) =
        (action == "airplane" && value.equals("on", true)) || (action == "notification_access" && value.equals("on", true)) || (action == "key" && value.equals("power", true))

    suspend fun run(context: Context, action: String, value: String): Pair<Boolean, String> {
        val v = value.trim().lowercase()
        suspend fun root(cmd: String, done: String): Pair<Boolean, String> =
            com.example.engine.RootCommandEngine.execute(cmd).let { if (it.success) true to done else false to "the command failed" }
        return when (action.trim().lowercase()) {
            "mobile_data" -> if (v == "on" || v == "off") root("svc data ${if (v == "on") "enable" else "disable"}", "mobile data $v") else false to "value must be on or off"
            "airplane" -> if (v == "on" || v == "off") root("cmd connectivity airplane-mode ${if (v == "on") "enable" else "disable"}", "airplane mode $v") else false to "value must be on or off"
            "dnd" -> {
                val mode = mapOf("on" to "priority", "priority" to "priority", "alarms" to "alarms", "none" to "none", "off" to "off")[v]
                if (mode == null) false to "value must be on, off, priority, alarms or none" else root("cmd notification set_dnd $mode", "do not disturb $v")
            }
            "ringer" -> {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                when (v) {
                    "normal" -> { audio.ringerMode = AudioManager.RINGER_MODE_NORMAL; true to "ringer normal" }
                    "vibrate" -> { audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE; true to "ringer vibrate" }
                    "silent" -> try { audio.ringerMode = AudioManager.RINGER_MODE_SILENT; true to "ringer silent" } catch (e: SecurityException) { root("cmd notification set_dnd none", "ringer silent (do not disturb: none)") }
                    else -> false to "value must be normal, vibrate or silent"
                }
            }
            "screen" -> when (v) { "off", "sleep" -> root("input keyevent 223", "screen off"); "on", "wake" -> root("input keyevent 224", "screen on"); else -> false to "value must be on or off" }
            "key" -> keys[v]?.let { root("input keyevent $it", "pressed $v") } ?: (false to "unknown key; use one of: ${keys.keys.joinToString()}")
            "settings" -> pages[v]?.let { page ->
                try { com.example.engine.ActivityLauncher.start(context, Intent(page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true to "opened $v settings" }
                catch (e: Exception) { false to "that settings page did not open" }
            } ?: (false to "unknown page; use one of: ${pages.keys.joinToString()}")
            "location" -> if (v == "on" || v == "off") root("settings put secure location_mode ${if (v == "on") 3 else 0}", "location $v") else false to "value must be on or off"
            "notification_access" -> if (v == "on" || v == "off") {
                val listener = "${context.packageName}/${JarvisNotificationListenerService::class.java.name}"
                root("cmd notification ${if (v == "on") "allow_listener" else "disallow_listener"} $listener", "notification access $v")
            } else false to "value must be on or off"
            "accessibility" ->
                if (com.example.engine.AccessibilityBootstrap.ensure(context) != null) true to "accessibility is on"
                else try {
                    com.example.engine.ActivityLauncher.start(context, Intent("android.settings.ACCESSIBILITY_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true to "accessibility is off; its settings page is open, the boss must switch Jarvis on there"
                } catch (e: Exception) { false to "accessibility is off and its page did not open" }
            else -> false to "unknown action; use one of: $actions"
        }
    }
}
