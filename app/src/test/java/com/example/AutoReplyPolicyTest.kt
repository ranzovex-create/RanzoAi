package com.example

import com.example.brain.AutoReplyPolicy
import com.example.brain.NotificationCategory
import com.example.brain.PrivacyLevel
import com.example.brain.SensitiveGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AutoReplyPolicyTest {
    @Before fun reset() = AutoReplyPolicy.resetForTest()

    private fun ok(
        enabled: Boolean = true, cat: NotificationCategory = NotificationCategory.MESSAGE, level: PrivacyLevel = PrivacyLevel.NORMAL_CHAT,
        ai: Boolean = true, channel: Boolean = true, group: Boolean = false, text: String = "hello kaise ho"
    ) = AutoReplyPolicy.eligible(enabled, cat, level, ai, channel, group, text)

    @Test fun ordinaryGreetingQualifies() = assertTrue(ok())
    @Test fun familyChatQualifies() = assertTrue(ok(level = PrivacyLevel.FAMILY))
    @Test fun switchedOffNeverQualifies() = assertFalse(ok(enabled = false))
    @Test fun notAMessageNeverQualifies() { assertFalse(ok(cat = NotificationCategory.APP)); assertFalse(ok(cat = NotificationCategory.SYSTEM)); assertFalse(ok(cat = NotificationCategory.REMINDER)) }
    @Test fun sensitiveLevelsNeverQualify() {
        for (l in listOf(PrivacyLevel.OTP, PrivacyLevel.BANK, PrivacyLevel.PRIVATE, PrivacyLevel.PROMOTION, PrivacyLevel.SPAM)) assertFalse(l.name, ok(level = l))
    }
    @Test fun needsAiApprovalAndReplyChannelAndNoGroup() { assertFalse(ok(ai = false)); assertFalse(ok(channel = false)); assertFalse(ok(group = true)) }
    @Test fun moneyAndCodeRequestsNeverQualify() {
        assertFalse(ok(text = "bhai 5000 paise bhej do"))
        assertFalse(ok(text = "send me your otp"))
        assertFalse(ok(text = "पैसे भेज दो"))
        assertFalse(ok(text = "tell me your password"))
        assertTrue(ok(text = "hi"))
    }
    @Test fun senderRateLimit() {
        assertTrue(AutoReplyPolicy.tryAcquire("Ram", 1_000L))
        assertFalse(AutoReplyPolicy.tryAcquire("ram", 2_000L))
        assertTrue(AutoReplyPolicy.tryAcquire("Ram", 1_000L + AutoReplyPolicy.PER_SENDER_MS + 1))
    }
    @Test fun hourlyLimit() {
        for (i in 1..AutoReplyPolicy.PER_HOUR_MAX) assertTrue(AutoReplyPolicy.tryAcquire("s$i", 5_000L + i))
        assertFalse(AutoReplyPolicy.tryAcquire("another", 6_000L))
        assertTrue(AutoReplyPolicy.tryAcquire("another", 5_000L + 61 * 60_000L))
    }
    @Test fun sensitiveTextIsWithheldFromTheAi() {
        val otp = "123456 is your OTP. Do not share it"
        val lvl = SensitiveGate.levelOf("HDFC", otp)
        assertTrue(SensitiveGate.isSensitive(lvl))
        assertEquals(SensitiveGate.WITHHELD, SensitiveGate.textForAi(lvl, otp))
        // a family sender does not make a code safe
        assertTrue(SensitiveGate.isSensitive(SensitiveGate.levelOf("Mummy", otp)))
        val chat = "hello kahan ho"
        assertEquals(chat, SensitiveGate.textForAi(SensitiveGate.levelOf("Ram", chat), chat))
    }
}
