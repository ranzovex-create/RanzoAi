package com.example

import com.example.brain.PrivacyClassifier
import com.example.brain.PrivacyLevel
import com.example.engine.RootSetup
import com.example.engine.SmartEntityExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootSetupAndParsingTest {

    @Test
    fun rootSetupNeverSilentlyGrantsSensitiveAccess() {
        val cmds = RootSetup.commandsFor("com.example")
        assertTrue(cmds.any { it.contains("deviceidle whitelist +com.example") })
        assertTrue(cmds.all { !it.contains("\n") })
        assertTrue(cmds.none { it.contains("pm grant") })
        assertTrue(cmds.none { it.contains("allow_listener") })
        assertTrue(cmds.none { it.contains("RECORD_AUDIO") || it.contains("READ_SMS") || it.contains("READ_CONTACTS") })
    }

    @Test
    fun bootScriptWaitsForBootAndStartsTheServiceAsRoot() {
        val comp = "com.aistudio.maxvoiceassistant.kxlpqa/com.example.service.JarvisVoiceService"
        val script = RootSetup.bootScript(comp)
        assertTrue(script.startsWith("#!/system/bin/sh"))
        assertTrue(script.contains("sys.boot_completed"))
        assertTrue(script.contains("/data/adb/max_assistant_stopped"))
        assertTrue(script.contains("[ -e /data/adb/max_assistant_stopped ] && exit 0"))
        assertTrue(script.contains("am start-foreground-service --user 0 -n '$comp'"))
    }

    @Test
    fun otpCodeIsTheCodeNotTheAmount() {
        assertEquals("123456", PrivacyClassifier.extractOtpCode("Rs 5000 debited from your a/c. OTP 123456 for the payment"))
        assertEquals("482913", PrivacyClassifier.extractOtpCode("482913 is your verification code"))
        assertNull(PrivacyClassifier.extractOtpCode("Your balance is Rs 5000"))
    }

    @Test
    fun ordinaryChatIsNotPromotion() {
        assertFalse(PrivacyClassifier.classifyLocally("Rahul", "I'm off today, let's meet", false) == PrivacyLevel.PROMOTION)
        assertTrue(PrivacyClassifier.classifyLocally("Shop", "Flat 50% off, use promo code NEW50", false) == PrivacyLevel.PROMOTION)
    }

    @Test
    fun tellMeAJokeIsNotAMessageToSomeoneNamedMe() {
        assertNull(SmartEntityExtractor.extract("tell me a joke"))
        assertNull(SmartEntityExtractor.extract("tell me the time"))
        assertFalse(SmartEntityExtractor.isValidContact("me a joke"))
        assertFalse(SmartEntityExtractor.isValidContact("क्या हुआ आज"))
        assertTrue(SmartEntityExtractor.isValidContact("Rahul Sharma"))
    }
}
