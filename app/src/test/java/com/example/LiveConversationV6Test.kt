package com.example

import com.example.ai.GeminiTranscriber
import com.example.engine.Backchannel
import com.example.tts.SpeechActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveConversationV6Test {

    @Test
    fun transcriberKeepsTextOnlyForRealSpeech() {
        val s = GeminiTranscriber.parse("""{"text":"जारविस गाना बजाओ","kind":"speech","lang":"hi"}""")!!
        assertEquals("जारविस गाना बजाओ", s.text)
        val m = GeminiTranscriber.parse("""```json {"text":"la la la","kind":"music","lang":"en"} ```""")!!
        assertEquals("", m.text)
        assertEquals("music", m.kind)
        assertNull(GeminiTranscriber.parse("not json"))
    }

    @Test
    fun wavHeaderIsCorrect() {
        val wav = GeminiTranscriber.wavOf(ByteArray(100))
        assertEquals(144, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
    }

    @Test
    fun quickCommandsGetNoFillerButQuestionsDo() {
        assertFalse(Backchannel.needsThought("गाना बजाओ"))
        assertTrue(Backchannel.needsThought("यह क्यों काम नहीं कर रहा है?"))
    }

    @Test
    fun ownNotificationIsRecognisedAsEcho() {
        SpeechActivity.reset()
        SpeechActivity.remember("राहुल का मैसेज आया है कि कल मीटिंग पाँच बजे है")
        assertTrue(SpeechActivity.looksLikeRecentSpeech("राहुल का मैसेज आया है कि कल मीटिंग"))
        assertFalse(SpeechActivity.looksLikeRecentSpeech("जारविस अलार्म लगाओ"))
    }
}

class LiveMicTimingTest {
    @org.junit.Test
    fun endOfSpeechSilenceShrinksWithLongerSentences() {
        org.junit.Assert.assertTrue(com.example.engine.LiveMic.endSilenceMs(500) > com.example.engine.LiveMic.endSilenceMs(1500))
        org.junit.Assert.assertTrue(com.example.engine.LiveMic.endSilenceMs(1500) > com.example.engine.LiveMic.endSilenceMs(5000))
    }
}
