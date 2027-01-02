package com.example.brain

import android.content.Context
import android.util.Log
import com.example.ai.GeminiBrain
import com.example.utils.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * NotificationBrain (Jarvis AI OS)
 *
 * Classifies all device notifications into 15 specific categories:
 * MESSAGE, CALL, OTP, BANK, FAMILY, WORK, PROMOTION, LIKE, COMMENT,
 * SUBSCRIPTION, UPDATE, DOWNLOAD, BATTERY, WEATHER, NEWS.
 *
 * Rules:
 * - Only message apps trigger reply workflow.
 * - Everything else becomes notification summary.
 * - Private messages remain private.
 * - Gemini summarizes when requested.
 */
class NotificationBrain private constructor(private val context: Context) {

    companion object {
        private const val TAG = "NotificationBrain"

        @Volatile
        private var INSTANCE: NotificationBrain? = null

        fun getInstance(context: Context): NotificationBrain {
            return INSTANCE ?: synchronized(this) {
                val instance = NotificationBrain(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }

    enum class NotificationType {
        MESSAGE,
        CALL,
        OTP,
        BANK,
        FAMILY,
        WORK,
        PROMOTION,
        LIKE,
        COMMENT,
        SUBSCRIPTION,
        UPDATE,
        DOWNLOAD,
        BATTERY,
        WEATHER,
        NEWS,
        OTHER
    }

    data class ClassifiedNotification(
        val id: String = java.util.UUID.randomUUID().toString(),
        val type: NotificationType,
        val appName: String,
        val packageName: String,
        val title: String,
        val body: String,
        val sender: String,
        val timestamp: Long = System.currentTimeMillis(),
        val isPrivate: Boolean = false,
        val allowsReply: Boolean = false,
        val announcementText: String = ""
    )

    private val _recentNotifications = MutableStateFlow<List<ClassifiedNotification>>(emptyList())
    val recentNotifications: StateFlow<List<ClassifiedNotification>> = _recentNotifications.asStateFlow()

    suspend fun processIncomingNotification(
        packageName: String,
        appName: String,
        title: String,
        text: String,
        aiType: NotificationType? = null
    ): ClassifiedNotification = withContext(Dispatchers.IO) {
        val memoryManager = MemoryManager.getInstance(context)
        val isFamily = memoryManager.isFamily(title)
        val lowerText = "$title $text".lowercase()
        val pkg = packageName.lowercase()

        // 1. Detect Type based on the 15 Categories
        val type = aiType ?: when {
            // Call
            pkg.contains("dialer") || pkg.contains("telecom") || lowerText.contains("incoming call") || lowerText.contains("missed call") ->
                NotificationType.CALL

            // OTP / Bank
            lowerText.contains("otp") || lowerText.contains("one time password") || lowerText.contains("verification code") ||
                    Regex("\\b\\d{4,8}\\b").containsMatchIn(lowerText) && (lowerText.contains("code") || lowerText.contains("verify")) ->
                NotificationType.OTP

            lowerText.contains("debit") || lowerText.contains("credit") || lowerText.contains("bank") ||
                    lowerText.contains("a/c") || lowerText.contains("account") || lowerText.contains("upi") || lowerText.contains("rs.") || lowerText.contains("inr") ->
                NotificationType.BANK

            // Battery
            lowerText.contains("battery") || lowerText.contains("charging") || lowerText.contains("battery saver") ->
                NotificationType.BATTERY

            // Weather
            lowerText.contains("weather") || lowerText.contains("rain") || lowerText.contains("temperature") || lowerText.contains("forecast") ->
                NotificationType.WEATHER

            // News
            lowerText.contains("breaking news") || lowerText.contains("news") || pkg.contains("news") || pkg.contains("inshorts") ->
                NotificationType.NEWS

            // Download
            lowerText.contains("downloading") || lowerText.contains("download complete") || pkg.contains("download") ->
                NotificationType.DOWNLOAD

            // Update
            lowerText.contains("update available") || lowerText.contains("update finished") || pkg.contains("vending") ->
                NotificationType.UPDATE

            // Social Likes / Comments / Subscriptions
            lowerText.contains("liked your") || lowerText.contains("liked a photo") ->
                NotificationType.LIKE

            lowerText.contains("commented:") || lowerText.contains("commented on") ->
                NotificationType.COMMENT

            lowerText.contains("subscribed") || lowerText.contains("new subscriber") ->
                NotificationType.SUBSCRIPTION

            // Promotions
            lowerText.contains("sale") || lowerText.contains("discount") || lowerText.contains("cashback") ||
                    lowerText.contains("offer") || lowerText.contains("order now") || lowerText.contains("flat 50") ->
                NotificationType.PROMOTION

            // Family Message
            isFamily ->
                NotificationType.FAMILY

            // Work
            lowerText.contains("meeting") || lowerText.contains("deadline") || lowerText.contains("project") ||
                    lowerText.contains("office") || lowerText.contains("slack") || pkg.contains("slack") || pkg.contains("teams") ->
                NotificationType.WORK

            // Standard Messaging Apps
            pkg in listOf(
                "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
                "com.facebook.orca", "com.google.android.apps.messaging", "com.android.mms"
            ) || (pkg.contains("instagram") && lowerText.contains("sent you a message")) ->
                NotificationType.MESSAGE

            // An unknown notification is not a message. Only real chat apps (above) or the AI's own verdict make it one.
            else -> NotificationType.OTHER
        }

        // Privacy check
        val isPrivate = (type == NotificationType.MESSAGE || type == NotificationType.WORK) &&
                (lowerText.contains("private") || lowerText.contains("confidential") || lowerText.contains("secret") ||
                        lowerText.contains("personal") || lowerText.contains("password"))

        // Only message apps trigger reply workflow (Never trigger reply on likes, comments, downloads, updates, etc.)
        val allowsReply = (type == NotificationType.MESSAGE || type == NotificationType.FAMILY || type == NotificationType.WORK) &&
                !isPrivate && (type != NotificationType.PROMOTION)

        val sender = title.ifBlank { appName }

        // Nothing is spoken from here: the spoken line is written by Gemini in NotificationClassifier.

        val classified = ClassifiedNotification(
            type = type,
            appName = appName,
            packageName = packageName,
            title = title,
            body = text,
            sender = sender,
            isPrivate = isPrivate,
            allowsReply = allowsReply,
            announcementText = ""
        )

        // Append to recent history
        val currentList = _recentNotifications.value.toMutableList()
        currentList.add(0, classified)
        if (currentList.size > 50) currentList.removeAt(currentList.lastIndex)
        _recentNotifications.value = currentList

        classified
    }

    /**
     * Gemini summarizes all recent unread/stored notifications on demand.
     */
    suspend fun summarizeAllNotifications(): String = withContext(Dispatchers.IO) {
        val list = _recentNotifications.value
        if (list.isEmpty()) {
            return@withContext "FACT: there are no new notifications right now"
        }

        val nonPrivate = list.filter {
            !it.isPrivate && it.type != NotificationType.OTP && it.type != NotificationType.BANK &&
                !SensitiveGate.isSensitive(SensitiveGate.levelOf(it.title, it.body))
        }
        if (nonPrivate.isEmpty()) {
            return@withContext "FACT: there are ${list.size} notifications, all of them private messages or security alerts that are kept private and not read out"
        }

        val summaryList = nonPrivate.take(10).joinToString("\n") {
            "- [${it.type.name}] ${it.appName} from ${it.sender}: ${it.body.take(80)}"
        }

        val apiKey = PreferencesManager.getApiKey(context)
        if (apiKey.isBlank()) {
            return@withContext "FACT: ${nonPrivate.size} recent notifications from ${nonPrivate.map { it.appName }.distinct().joinToString(", ")}; no detail was read because no AI key is set"
        }

        try {
            val geminiBrain = GeminiBrain()
            val prompt = """
                Summarize the following recent device notifications in 2 concise, natural sentences.
                Speak directly, concisely, and helpfully. Keep private data confidential.
                Notifications:
                $summaryList
            """.trimIndent()
            val raw = geminiBrain.processVoiceQuery(
                userQuery = prompt,
                apiKey = apiKey,
                modelName = PreferencesManager.getSelectedModel(context).removePrefix("models/"),
                history = emptyList()
            )
            PersonalityEngine.enforceRespectfulAddress(raw.spoken_response)
        } catch (e: Exception) {
            Log.e(TAG, "Error summarizing with Gemini: ${e.message}")
            "FACT: ${nonPrivate.size} active notifications from ${nonPrivate.map { it.appName }.distinct().joinToString(", ")}; the AI summary did not work"
        }
    }
}
