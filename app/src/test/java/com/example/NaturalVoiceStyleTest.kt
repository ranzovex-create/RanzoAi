package com.example

import com.example.tts.VoiceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NaturalVoiceStyleTest {
    @Test fun naturalProfileHasNoRoboticEffects() {
        val n = VoiceStyle.NATURAL
        assertEquals(1.0f, n.pitch, 0.001f)
        assertEquals(1.0f, n.rate, 0.001f)
        assertEquals(0, n.bass)
        assertEquals(0, n.gain)
    }

    @Test fun defaultAndNaturalMeanNatural() {
        assertEquals(VoiceStyle.NATURAL, VoiceStyle.compute(VoiceStyle.ULTRON, mapOf("profile" to "default")))
        assertEquals(VoiceStyle.NATURAL, VoiceStyle.compute(VoiceStyle.ULTRON, mapOf("profile" to "natural")))
        assertEquals(VoiceStyle.ULTRON, VoiceStyle.compute(VoiceStyle.NATURAL, mapOf("profile" to "ultron")))
    }

    @Test fun effectsRequestsSwitchToThePhoneVoice() {
        assertTrue(VoiceStyle.wantsPhoneEngine(mapOf("profile" to "ultron")))
        assertTrue(VoiceStyle.wantsPhoneEngine(mapOf("bass" to "500")))
        assertTrue(VoiceStyle.wantsPhoneEngine(mapOf("engine" to "phone")))
        assertFalse(VoiceStyle.wantsPhoneEngine(mapOf("profile" to "natural")))
        assertFalse(VoiceStyle.wantsPhoneEngine(mapOf("engine" to "natural", "bass" to "1")))
        assertFalse(VoiceStyle.wantsPhoneEngine(mapOf("voice_name" to "Puck")))
    }
}
