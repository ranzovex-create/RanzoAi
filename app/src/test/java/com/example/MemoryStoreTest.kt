package com.example

import com.example.brain.MemoryStore
import com.example.brain.MemoryStore.PutResult
import com.example.data.MemoryItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStoreTest {
    private val now = 1_800_000_000_000L
    private fun item(k: String, v: String, c: String = "long_term", age: Long = 0) = MemoryItemEntity(k, v, c, now - age)

    @Test fun keysAreNormalised() {
        assertEquals("favorite_song", MemoryStore.cleanKey("  Favorite  Song! "))
        assertEquals("user_name", MemoryStore.cleanKey("user_name"))
    }

    @Test fun relevantMemoryComesFirst() {
        val items = listOf(item("favorite_song", "Kesariya"), item("pet_name", "Tommy dog"), item("project_jarvis", "voice assistant app in Kotlin"))
        val r = MemoryStore.rankRelevant("mera favorite song kaun sa hai", items, now, 3)
        assertEquals("favorite_song", r.first().key)
        assertTrue(MemoryStore.rankRelevant("zzz qqq", items, now, 3).isEmpty())
    }

    @Test fun guessIsLabelledAndNeverOverwritesAFact() {
        val fact = item("home_city", "Kathmandu")
        assertEquals(PutResult.KEPT_CONFIRMED, MemoryStore.decide(fact, "Pokhara", "long_term:assumed"))
        assertEquals(PutResult.UPDATED, MemoryStore.decide(fact, "Pokhara", "long_term"))
        assertEquals(PutResult.UNCHANGED, MemoryStore.decide(fact, " kathmandu ", "long_term"))
        assertEquals(PutResult.NEW, MemoryStore.decide(null, "x", "long_term"))
        assertTrue(MemoryStore.contextBlock(listOf(item("mood", "likes rain", "preference:assumed"))).contains("[GUESS]"))
    }

    @Test fun freshMemoryBeatsOldOneWithSameWords() {
        val a = item("fav_food_a", "momo", age = 400L * 86_400_000L)
        val b = item("fav_food_b", "momo", age = 1L * 86_400_000L)
        assertTrue(MemoryStore.score("momo", b, now) > MemoryStore.score("momo", a, now))
    }
}
