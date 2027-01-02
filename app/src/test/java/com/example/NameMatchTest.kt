package com.example

import com.example.utils.NameMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameMatchTest {
    @Test fun spellingsOfOneNameShareASkeleton() {
        val k = NameMatch.skeleton("Abhimanyu")
        assertEquals(k, NameMatch.skeleton("Abhimanyoo"))
        assertEquals(k, NameMatch.skeleton("अभिमन्यु"))
        assertEquals(k, NameMatch.skeleton("Abhimanu"))
    }

    @Test fun findsTheContactDespiteSpelling() {
        val names = listOf("Anil Abhimanyoo", "Abhishek Sharma", "Rahul Kumar", "Mummy")
        val top = NameMatch.rank("अनिल अभिमन्यु", names, 0.8).first()
        assertEquals("Anil Abhimanyoo", names[top.index])
        assertTrue(NameMatch.rank("Rahul", names, 0.8).any { names[it.index] == "Rahul Kumar" })
    }

    @Test fun differentNamesDoNotMatch() {
        val names = listOf("Abhishek Sharma", "Mummy")
        assertTrue(NameMatch.rank("Abhimanyu", names, 0.8).isEmpty())
        assertTrue(NameMatch.rank("Xyz", names, 0.45).isEmpty())
    }

    @Test fun veryShortSkeletonsOnlyShortlist() {
        // Ashish and Usha both reduce to "s": never decided by sound alone
        assertTrue(NameMatch.score("Ashish", "Usha") < 0.8)
    }
}
