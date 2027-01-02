package com.example.brain

import android.app.Notification

/**
 * What Android itself says about a notification (its category, whether it has an inline-reply action, whether it is a group chat).
 * These are facts, not guesses, so the AI can tell a chat message from an alarm, a download or a system popup.
 */
data class NotificationSignals(
    val androidCategory: String = "",
    val hasReplyAction: Boolean = false,
    val isGroup: Boolean = false,
    val isMessagingStyle: Boolean = false,
    val channelId: String = ""
) {
    fun describe(): String = "android_category=${androidCategory.ifBlank { "none" }}, has_inline_reply=$hasReplyAction, " +
        "is_group_chat=$isGroup, messaging_style=$isMessagingStyle, channel=${channelId.ifBlank { "none" }}"

    companion object {
        fun from(n: Notification, hasReplyAction: Boolean): NotificationSignals {
            val extras = n.extras
            val template = extras?.getString(Notification.EXTRA_TEMPLATE).orEmpty()
            val group = try { extras?.getBoolean("android.isGroupConversation", false) == true } catch (_: Exception) { false }
            return NotificationSignals(
                androidCategory = n.category.orEmpty(),
                hasReplyAction = hasReplyAction,
                isGroup = group,
                isMessagingStyle = template.endsWith("MessagingStyle"),
                channelId = n.channelId.orEmpty()
            )
        }
    }
}

/**
 * Local gate that runs BEFORE any text leaves the phone. A verification code, a bank alert or a private message is never
 * sent to Gemini; the AI only hears that such a notification arrived. Being a family sender does not lift this.
 */
object SensitiveGate {
    const val WITHHELD = "[content withheld on the phone: it looks like a code, a bank alert or a private message]"

    fun levelOf(title: String, text: String): PrivacyLevel =
        PrivacyClassifier.classifyLocally(title, text, isFamilySender = false)

    fun isSensitive(level: PrivacyLevel): Boolean =
        level == PrivacyLevel.OTP || level == PrivacyLevel.BANK || level == PrivacyLevel.PRIVATE

    /** The text that may be sent to the AI. */
    fun textForAi(level: PrivacyLevel, text: String): String = if (isSensitive(level)) WITHHELD else text
}

/**
 * Decides when Jarvis may answer a message by itself because the user gave no answer.
 * Only an ordinary personal text from one person qualifies. Never codes, banks, private chats, promotions, groups,
 * or anything that asks for money, secrets or a promise.
 */
object AutoReplyPolicy {
    const val PER_SENDER_MS = 10 * 60_000L
    const val PER_HOUR_MAX = 10
    private const val HOUR_MS = 60 * 60_000L

    private val RISKY_REQUEST = Regex(
        "(?i)(otp|\\bpin\\b|password|cvv|upi|account\\s*(no|number)|send\\s*(me\\s*)?(money|cash)|transfer|udh?aar|loan|paise|paisa|पैसे|पैसा|उधार|पासवर्ड|ओटीपी|बैंक|payment|\\brs\\.?\\s*\\d|₹\\s*\\d)"
    )

    fun looksRisky(text: String): Boolean = RISKY_REQUEST.containsMatchIn(text)

    fun eligible(
        enabled: Boolean,
        category: NotificationCategory,
        level: PrivacyLevel,
        aiAllows: Boolean,
        hasReplyChannel: Boolean,
        isGroup: Boolean,
        messageText: String
    ): Boolean {
        if (!enabled || !aiAllows || !hasReplyChannel || isGroup) return false
        if (category != NotificationCategory.MESSAGE) return false
        if (level != PrivacyLevel.NORMAL_CHAT && level != PrivacyLevel.FAMILY && level != PrivacyLevel.WORK) return false
        if (messageText.isBlank() || looksRisky(messageText)) return false
        return true
    }

    private const val KEY_ENABLED = "auto_reply_enabled"

    /** Opt-in only: automatic replies can send external messages without a fresh prompt. */
    fun isEnabled(context: android.content.Context): Boolean =
        com.example.utils.PreferencesManager.getString(context, KEY_ENABLED, "0") == "1"

    fun setEnabled(context: android.content.Context, on: Boolean) =
        com.example.utils.PreferencesManager.putString(context, KEY_ENABLED, if (on) "1" else "0")

    private val lastBySender = HashMap<String, Long>()
    private val sentTimes = ArrayDeque<Long>()

    /** True if a reply to [sender] is allowed now; records it when it is. */
    @Synchronized
    fun tryAcquire(sender: String, now: Long = System.currentTimeMillis()): Boolean {
        while (sentTimes.isNotEmpty() && now - sentTimes.first() > HOUR_MS) sentTimes.removeFirst()
        val key = sender.trim().lowercase()
        val last = lastBySender[key]
        if (last != null && now - last < PER_SENDER_MS) return false
        if (sentTimes.size >= PER_HOUR_MAX) return false
        lastBySender[key] = now
        sentTimes.addLast(now)
        if (lastBySender.size > 100) lastBySender.entries.removeAll { now - it.value > HOUR_MS }
        return true
    }

    @Synchronized
    fun resetForTest() { lastBySender.clear(); sentTimes.clear() }
}
