package com.example

import com.example.learning.PhraseBank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhraseBankTest {
    @Test
    fun parsesGeminiJsonAndIgnoresJunk() {
        val raw = "```json {\"filler\":[\"हम्म...\",\"achha...\"],\"ack\":[\"बोलो\"],\"other\":[\"x\"]} ```"
        val p = PhraseBank.parse(raw)!!
        assertEquals(2, p["filler"]!!.size)
        assertEquals(listOf("बोलो"), p["ack"])
        assertNull(p["other"])
    }

    @Test
    fun unusableAnswerGivesNull() {
        assertNull(PhraseBank.parse("sorry"))
        assertNull(PhraseBank.parse("{\"filler\":[]}"))
    }
}
