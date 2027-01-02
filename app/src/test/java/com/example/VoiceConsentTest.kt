package com.example

import com.example.live.VoiceConsent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceConsentTest {
    @Test fun yesAndNo() {
        assertTrue(VoiceConsent.isYes("हाँ भेज दो"))
        assertFalse(VoiceConsent.isYes("नहीं मत भेजो"))
        assertFalse(VoiceConsent.isYes("आज मौसम कैसा है"))
        assertFalse(VoiceConsent.isYes("गाना प्ले करो"))
    }
    @Test fun sendIntent() {
        assertTrue(VoiceConsent.asksToSend("राहुल को भेजो कि आ रहा हूँ"))
        assertFalse(VoiceConsent.asksToSend("यूट्यूब खोलो"))
    }
}

class RiskyLabelTest {
    @org.junit.Test fun labels() {
        org.junit.Assert.assertTrue(com.example.live.VoiceConsent.isSendLabel("Send"))
        org.junit.Assert.assertTrue(com.example.live.VoiceConsent.isRiskyLabel("btn_pay_now"))
        org.junit.Assert.assertFalse(com.example.live.VoiceConsent.isRiskyLabel("Send"))
        org.junit.Assert.assertTrue(com.example.live.VoiceConsent.mentions("राहुल को भेजो", "राहुल शर्मा"))
        org.junit.Assert.assertFalse(com.example.live.VoiceConsent.mentions("यूट्यूब खोलो", "राहुल शर्मा"))
        org.junit.Assert.assertFalse(com.example.live.VoiceConsent.isRiskyLabel("Search"))
    }
}
