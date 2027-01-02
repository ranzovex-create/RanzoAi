package com.example

import com.example.live.Addressing
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressingTest {
    @Test fun nameAnywhereInTheSentence() {
        assertTrue(Addressing.mentionsName("Jarvis youtube kholo"))
        assertTrue(Addressing.mentionsName("youtube kholo jarvis"))
        assertTrue(Addressing.mentionsName("arre yaar jarvis zara gaana chala do"))
        assertTrue(Addressing.mentionsName("जार्विस गाना चलाओ"))
        assertTrue(Addressing.mentionsName("गाना चलाओ जारविस"))
        assertTrue(Addressing.mentionsName("{\"partial\" : \"jarvis\"}"))
    }

    @Test fun otherTalkIsNotForJarvis() {
        assertFalse(Addressing.mentionsName("bhai kal ghar aa jana"))
        assertFalse(Addressing.mentionsName("मम्मी खाना तैयार है"))
        assertFalse(Addressing.mentionsName("service center chalo"))
        assertFalse(Addressing.mentionsName("जर्मनी जाना है"))
    }

    @Test fun anyOneReasonIsEnough() {
        assertTrue(Addressing.addressed(true, false, false, false, false))
        assertTrue(Addressing.addressed(false, true, false, false, false))
        assertTrue(Addressing.addressed(false, false, true, false, false))
        assertTrue(Addressing.addressed(false, false, false, true, false))
        assertTrue(Addressing.addressed(false, false, false, false, true))
        assertFalse(Addressing.addressed(false, false, false, false, false))
    }
}
