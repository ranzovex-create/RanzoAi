package com.example.live

import com.example.utils.ShellQuote

/** Everything Jarvis needs, granted with root after one spoken yes. Fixed commands only; nothing comes from the model. */
object AccessSetup {
    /** Runtime permission and the first Android version that has it. Asking for a newer one on an older phone only reports a false failure. */
    private val permissions = listOf("RECORD_AUDIO" to 23, "ACCESS_COARSE_LOCATION" to 23, "ACCESS_FINE_LOCATION" to 23, "ACCESS_BACKGROUND_LOCATION" to 29,
        "READ_CONTACTS" to 23, "CALL_PHONE" to 23, "READ_SMS" to 23, "RECEIVE_SMS" to 23, "READ_PHONE_STATE" to 23, "READ_CALL_LOG" to 23,
        "CAMERA" to 23, "POST_NOTIFICATIONS" to 33)

    fun accessibility(pkg: String) = "$pkg/com.example.service.JarvisAccessibilityService"
    fun listener(pkg: String) = "$pkg/com.example.service.JarvisNotificationListenerService"

    /** The runtime permissions this phone has and the app declares. */
    fun wanted(sdk: Int, declared: Set<String>): List<String> =
        permissions.filter { sdk >= it.second && "android.permission.${it.first}" in declared }.map { it.first }

    fun grant(pkg: String, permission: String) = "pm grant $pkg android.permission.$permission"

    /** Settings beside runtime permissions. [enabled] keeps other apps' accessibility services on. */
    fun extras(pkg: String, sdk: Int, enabled: String): List<Pair<String, String>> {
        val mine = accessibility(pkg)
        val others = enabled.trim().split(':').filter { it.isNotBlank() && it != "null" && it != mine }
        val list = mutableListOf(
            "overlay" to "appops set $pkg SYSTEM_ALERT_WINDOW allow",
            "battery" to "dumpsys deviceidle whitelist +$pkg",
            "notification access" to "cmd notification allow_listener ${listener(pkg)}",
            "accessibility" to "settings put secure enabled_accessibility_services ${ShellQuote.q((others + mine).joinToString(":"))} && settings put secure accessibility_enabled 1"
        )
        if (sdk >= 31) list.add("exact alarms" to "appops set $pkg SCHEDULE_EXACT_ALARM allow")
        return list
    }

    /** Xiaomi's own switch for opening apps from the background. Unknown on other phones, so its result is ignored. */
    fun miui(pkg: String) = "appops set $pkg 10021 allow; appops set $pkg 10008 allow"   // start from background, autostart
}
