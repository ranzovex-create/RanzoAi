package com.example.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.brain.MemoryManager
import com.example.engine.Automations
import com.example.brain.NotificationCategory
import com.example.brain.NotificationClassifier
import com.example.brain.NotificationBrain.NotificationType as StoredType
import com.example.brain.PrivacyLevel
import com.example.brain.ReplyManager
import com.example.brain.ReplySessionState
import com.example.tts.TTSManager
import com.example.utils.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class JarvisNotificationListenerService : NotificationListenerService() {

    companion object {
        @Volatile var instance: JarvisNotificationListenerService? = null

        private const val TAG = "JarvisNotifListener"
        private val lastAnnouncedMap = ConcurrentHashMap<String, Long>()
        private const val THROTTLE_WINDOW_MS = 6000L
        /** Reply window (6 s) plus a little time for the user's speech to be recognised. */
        private const val AUTO_REPLY_WAIT_MS = 9500L
        private const val CALL_THROTTLE_WINDOW_MS = 20000L

        private val DIALER_HINTS = listOf("dialer", "incallui", "telecom", "contacts", "phone")
        private val ONGOING_CALL_WORDS = Regex(
            "ongoing|in progress|on hold|call ended|call in progress|चालू कॉल|कॉल जारी|जारी कॉल|होल्ड",
            RegexOption.IGNORE_CASE
        )

        @Volatile
        var isConnected: Boolean = false
            private set

        fun isNotificationListenerEnabled(context: Context): Boolean {
            val packageName = context.packageName
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            if (!flat.isNullOrEmpty()) {
                val names = flat.split(":")
                for (name in names) {
                    val componentName = ComponentName.unflattenFromString(name)
                    if (componentName != null && componentName.packageName == packageName) {
                        return true
                    }
                }
            }
            return false
        }

        fun checkAndPromptPermission(context: Context) {
            if (!isNotificationListenerEnabled(context)) {
                Log.w(TAG, "Notification Listener permission missing. Opening Notification Access settings.")
                JarvisVoiceService.logMessage("Notification Listener: Permission missing. Opening Settings...")
                try {
                    val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to open Notification Access settings", e)
                }
            }
        }

        fun requestRebindIfDisconnected(context: Context) {
            if (!isConnected && isNotificationListenerEnabled(context)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    try {
                        Log.d(TAG, "Requesting rebind for NotificationListenerService...")
                        requestRebind(ComponentName(context, JarvisNotificationListenerService::class.java))
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to request rebind", e)
                    }
                }
            }
        }
    }

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "JarvisNotificationListenerService created.")
        TTSManager.getInstance(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        instance = this
        Log.d(TAG, "JarvisNotificationListenerService connected successfully.")
        JarvisVoiceService.logMessage("Notification Listener: Connected successfully")
        TTSManager.getInstance(applicationContext)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
        instance = null
        Log.w(TAG, "JarvisNotificationListenerService disconnected.")
        JarvisVoiceService.logMessage("Notification Listener: Disconnected")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                requestRebind(ComponentName(applicationContext, JarvisNotificationListenerService::class.java))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to request rebind on disconnect", e)
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val packageName = sbn.packageName ?: return
        if (packageName == applicationContext.packageName) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return

        // Calls are the one thing that must never be missed. An incoming-call notification is flagged "ongoing"
        // by Android, so the old blanket `isOngoing` filter silently dropped every call.
        val isCall = isCallNotification(packageName, notification)
        if (sbn.isOngoing && !isCall) return
        if (!isCall && (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim() ?: ""

        if (title.isBlank() && text.isBlank()) return

        if (isCall) {
            // A call that is already being talked on is not a new call.
            if (ONGOING_CALL_WORDS.containsMatchIn("$title $text")) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val type = extras.getInt("android.callType", 0)   // 1 incoming, 2 ongoing, 3 screening
                if (type == 2) return
            }
        }

        // Throttle duplicate notifications (a ringing call posts updates every second: one announcement is enough)
        val throttleKey = if (isCall) "CALL:$packageName:$title" else "$packageName:$title:$text"
        val currentTime = System.currentTimeMillis()
        val lastTime = lastAnnouncedMap[throttleKey] ?: 0L

        if (currentTime - lastTime < (if (isCall) CALL_THROTTLE_WINDOW_MS else THROTTLE_WINDOW_MS)) {
            return
        }
        lastAnnouncedMap[throttleKey] = currentTime

        // Clean up cache periodically
        if (lastAnnouncedMap.size > 80) {
            val iterator = lastAnnouncedMap.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (currentTime - entry.value > 60000L) {
                    iterator.remove()
                }
            }
        }

        val appName = getAppName(applicationContext, packageName)

        // User-made automations ("when Rahul calls, tell me...") see every notification and call, online or offline.
        try { Automations.onNotification(applicationContext, appName, title, text, isCall) } catch (e: Exception) { Log.w(TAG, "Automation hook failed: ${e.message}") }

        serviceScope.launch(Dispatchers.IO) {
            // ONLINE: the Gemini brain thinks about every notification. OFFLINE: only calls are spoken, with a short fixed line.
            val online = isOnline() && PreferencesManager.getApiKey(applicationContext).isNotBlank()
            if (online) {
                processNotificationSmartBrain(sbn, packageName, appName, title, text, isCall)
            } else {
                processNotificationOffline(packageName, appName, title, text, isCall)
            }
        }
    }

    private fun isCallNotification(packageName: String, notification: Notification): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) return true
        val pkg = packageName.lowercase()
        return DIALER_HINTS.any { pkg.contains(it) } &&
            (pkg.contains("dialer") || pkg.contains("incallui") || pkg.contains("telecom") || pkg.endsWith(".phone"))
    }

    private fun isOnline(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            false
        }
    }

    /** No internet (or no API key): stay quiet about everything except calls, and say only who is calling. */
    private suspend fun processNotificationOffline(
        packageName: String,
        appName: String,
        title: String,
        text: String,
        isCall: Boolean
    ) {
        try {
            com.example.brain.NotificationBrain.getInstance(applicationContext)
                .processIncomingNotification(packageName, appName, title, text)
        } catch (_: Exception) {}
        if (!isCall) {
            Log.d(TAG, "Offline: notification from $appName stored silently")
            return
        }
        val allowed = MemoryManager.getInstance(applicationContext).shouldAllowInGamingMode(
            isCall = true, isFamilyMessage = false, isOtp = false, isEmergency = false
        )
        if (!allowed) return
        val line = NotificationClassifier.getInstance(applicationContext).offlineCallAnnouncement(title, text)
        JarvisVoiceService.logMessage("[Offline call] $line")
        TTSManager.getInstance(applicationContext).speakIndependent(line)
    }

    private suspend fun processNotificationSmartBrain(
        sbn: StatusBarNotification,
        packageName: String,
        appName: String,
        title: String,
        text: String,
        isCall: Boolean = false
    ) {
        val memoryManager = MemoryManager.getInstance(applicationContext)
        val classifier = NotificationClassifier.getInstance(applicationContext)
        val replyManager = ReplyManager.getInstance(applicationContext)

        // 1. WHAT ANDROID ITSELF SAYS ABOUT THIS NOTIFICATION, THEN CLASSIFY IT WITH THE GEMINI SMART BRAIN
        val replyAction = findDirectReplyAction(sbn.notification)
        val signals = com.example.brain.NotificationSignals.from(sbn.notification, replyAction != null)

        val result = classifier.classifyNotification(
            packageName = packageName,
            appName = appName,
            title = title,
            text = text,
            isCallHint = isCall,
            signals = signals
        )

        com.example.brain.NotificationBrain.getInstance(applicationContext).processIncomingNotification(
            packageName = packageName,
            appName = appName,
            title = title,
            text = text,
            aiType = storedTypeOf(result)
        )

        Log.d(TAG, "Classified notification: [${result.category}] [${result.privacyLevel}] app=$appName, sender=${result.sender}")
        JarvisVoiceService.logMessage("[Notif ${result.category}] ${result.sender} ($appName): ${result.summary}")

        // 2. CHECK GAMING MODE / DND FILTER
        val isFamily = (result.privacyLevel == PrivacyLevel.FAMILY)
        val isOtp = result.isOtpOrBank
        val isEmergency = result.priority.equals("HIGH", ignoreCase = true)

        val allowedInGamingMode = memoryManager.shouldAllowInGamingMode(
            isCall = isCall,
            isFamilyMessage = isFamily,
            isOtp = isOtp,
            isEmergency = isEmergency
        )

        if (!allowedInGamingMode) {
            Log.d(TAG, "Notification silenced due to active Gaming Mode: $appName")
            JarvisVoiceService.logMessage("Gaming Mode: Silenced notification from $appName")
            return
        }

        if (!result.shouldSpeak) {
            Log.d(TAG, "Notification is silent or promo/spam. Stored silently.")
            return
        }

        // 3. MAY JARVIS ANSWER THIS ONE BY ITSELF IF THE USER SAYS NOTHING?
        // Only an ordinary personal chat message that has an inline-reply action (so no app has to be opened on the user's screen).
        val autoEligible = result.replyPossible && com.example.brain.AutoReplyPolicy.eligible(
            enabled = com.example.brain.AutoReplyPolicy.isEnabled(applicationContext),
            category = result.category,
            level = result.privacyLevel,
            aiAllows = result.autoReplyOk,
            hasReplyChannel = replyAction != null,
            isGroup = result.isGroup,
            messageText = text
        )

        // 4. PREPARE ACTIVE REPLY SESSION IF REQUISITE
        var sessionId = 0L
        if (result.category == NotificationCategory.MESSAGE) {
            val sessionState = when {
                result.isOtpOrBank -> ReplySessionState.AWAITING_OTP_READ_DECISION
                result.isPrivateMessage -> ReplySessionState.AWAITING_PRIVATE_DECISION
                result.replyPossible -> ReplySessionState.AWAITING_REPLY_DECISION
                else -> ReplySessionState.IDLE
            }

            if (sessionState != ReplySessionState.IDLE) {
                sessionId = replyManager.registerActiveReplySession(
                    appName = appName,
                    packageName = packageName,
                    senderName = result.sender,
                    messageText = text.ifBlank { title },
                    state = sessionState,
                    directReplyAction = replyAction,
                    autoEligible = autoEligible
                )
            }
        }

        // 4b. SOMEONE WROTE TO JARVIS BY NAME: ANSWER THEM RIGHT AWAY, AS THE ASSISTANT, THEN TELL THE USER WHAT WAS SENT
        if (autoEligible && result.addressedToAssistant && sessionId != 0L) {
            val fact = replyManager.replyAsAssistant(sessionId)
            if (fact != null) {
                val line = replyManager.say(fact)
                JarvisVoiceService.logMessage("[Auto-reply as assistant] $line")
                TTSManager.getInstance(applicationContext).speakIndependent(line)
                return
            }
        }

        // 5. ANNOUNCE WITH MATURE Jarvis VOICE (TTS)
        val tts = TTSManager.getInstance(applicationContext)
        val announcement = result.announcement

        if (com.example.BuildConfig.DEBUG) Log.d(TAG, "Speaking announcement: \"$announcement\"")
        JarvisVoiceService.logMessage("Speaking: \"$announcement\"")
        // speakIndependent keeps the notification voice away from the callbacks of the voice service.
        val live = com.example.live.LiveBridge.session
        val afterSpeaking: () -> Unit = {
            val askedAt = System.currentTimeMillis()
            // If a decision / reply is needed from user, trigger active listening window
            // The old reply window cannot hear while the live session owns the microphone.
            if (live == null && result.category == NotificationCategory.MESSAGE &&
                (result.replyPossible || result.isPrivateMessage || result.isOtpOrBank)
            ) {
                JarvisVoiceService.startVoiceReplyWindow(
                    context = applicationContext,
                    appName = appName,
                    packageName = packageName,
                    senderName = result.sender,
                    notificationText = text
                )
            }
            // The user gets the reply window. If they say nothing at all, Jarvis answers an ordinary chat message itself and tells them what it sent.
            if (autoEligible && sessionId != 0L) {
                serviceScope.launch(Dispatchers.IO) {
                    kotlinx.coroutines.delay(AUTO_REPLY_WAIT_MS)
                    // He said something to live Jarvis after the announcement ("mat bhejo", his own reply...): do not answer for him.
                    if (live?.heardSince(askedAt) == true) return@launch
                    val fact = replyManager.autoReplyIfUnanswered(sessionId) ?: return@launch
                    val line = replyManager.say(fact)
                    JarvisVoiceService.logMessage("[Auto-reply] $line")
                    TTSManager.getInstance(applicationContext).speakIndependent(line)
                }
            }
        }
        tts.speakIndependent(announcement) { afterSpeaking() }   // the phone voice costs no tokens
    }

    /** What the notification history should file this under, from the AI's verdict (never "message" by default). */
    private fun storedTypeOf(r: com.example.brain.NotificationClassificationResult): StoredType {
        return when {
            r.category == NotificationCategory.CALL -> StoredType.CALL
            r.privacyLevel == PrivacyLevel.OTP -> StoredType.OTP
            r.privacyLevel == PrivacyLevel.BANK -> StoredType.BANK
            r.privacyLevel == PrivacyLevel.PROMOTION || r.privacyLevel == PrivacyLevel.SPAM -> StoredType.PROMOTION
            r.category == NotificationCategory.MESSAGE -> if (r.privacyLevel == PrivacyLevel.FAMILY) StoredType.FAMILY else if (r.privacyLevel == PrivacyLevel.WORK) StoredType.WORK else StoredType.MESSAGE
            r.category == NotificationCategory.SOCIAL -> StoredType.COMMENT
            else -> StoredType.OTHER
        }
    }

    private fun findDirectReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val remoteInputs = action.remoteInputs
            if (remoteInputs != null && remoteInputs.isNotEmpty()) {
                return action
            }
        }
        return null
    }

    private fun getAppName(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            when {
                packageName.contains("whatsapp", ignoreCase = true) -> "WhatsApp"
                packageName.contains("telegram", ignoreCase = true) -> "Telegram"
                packageName.contains("messaging", ignoreCase = true) -> "Messages"
                packageName.contains("instagram", ignoreCase = true) -> "Instagram"
                packageName.contains("facebook", ignoreCase = true) -> "Facebook"
                packageName.contains("youtube", ignoreCase = true) -> "YouTube"
                packageName.contains("chrome", ignoreCase = true) -> "Chrome"
                packageName.contains("vending", ignoreCase = true) -> "Play Store"
                packageName.contains("spotify", ignoreCase = true) -> "Spotify"
                else -> "Application"
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }
}
