package com.example.utils

import java.text.Normalizer

/**
 * Sound-based name matching, for any name in any spelling. "Abhimanyu", "Abhimanyoo", "अभिमन्यु" and "Abhimanyu Singh" all reduce
 * to nearly the same consonant skeleton, so a contact is found even when the recogniser spelled the name differently from the phone book.
 * Nothing here knows a particular name.
 */
object NameMatch {
    data class Ranked(val index: Int, val score: Double)

    private val DEVANAGARI = mapOf(
        'क' to "k", 'ख' to "k", 'ग' to "g", 'घ' to "g", 'ङ' to "n",
        'च' to "c", 'छ' to "c", 'ज' to "j", 'झ' to "j", 'ञ' to "n",
        'ट' to "t", 'ठ' to "t", 'ड' to "d", 'ढ' to "d", 'ण' to "n",
        'त' to "t", 'थ' to "t", 'द' to "d", 'ध' to "d", 'न' to "n",
        'प' to "p", 'फ' to "p", 'ब' to "b", 'भ' to "b", 'म' to "m",
        'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "s", 'ष' to "s", 'स' to "s",
        'ं' to "n", 'ँ' to "n", 'ळ' to "l"
        // य and ह, vowels, signs and the virama are dropped on purpose
    )

    /** The consonant skeleton of one word. Vowels, h and y are dropped because they are the part spellings disagree on. */
    fun skeleton(word: String): String {
        val sb = StringBuilder()
        val nfc = Normalizer.normalize(word.lowercase(), Normalizer.Form.NFC)
        // Devanagari first (a nukta changes the letter: ड़ is r, ज़ is j)
        val latinized = StringBuilder()
        var i = 0
        while (i < nfc.length) {
            val ch = nfc[i]
            if (ch in 'ऀ'..'ॿ') {
                val next = nfc.getOrNull(i + 1)
                if (next == '़' && (ch == 'ड' || ch == 'ढ')) { latinized.append("r"); i += 2; continue }
                DEVANAGARI[ch]?.let { latinized.append(it) }
            } else latinized.append(ch)
            i++
        }
        var t = Normalizer.normalize(latinized.toString(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        t = t.replace(Regex("[^a-z]"), "")
        t = t.replace("chh", "c").replace("ch", "c").replace("sh", "s").replace("ck", "k").replace("q", "k").replace("x", "ks")
        t = t.replace(Regex("(kh|gh|jh|th|dh|bh)")) { it.value.substring(0, 1) }
        t = t.replace("ph", "p").replace("f", "p").replace("w", "v").replace("z", "j")
        t = t.replace(Regex("[aeiouyh]"), "")
        return t.replace(Regex("(.)\\1+"), "$1")
    }

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun tokenScore(q: String, c: String): Double {
        if (q.isEmpty() || c.isEmpty()) return 0.0
        // A one or two letter skeleton (Ashish = "s") fits many different names: good enough to shortlist, never to decide alone.
        if (q.length <= 2 || c.length <= 2) return if (q == c) 0.79 else 0.0
        if (q == c) return 1.0
        val d = lev(q, c)
        val s = 1.0 - d.toDouble() / maxOf(q.length, c.length)
        // one name often is the start of the other ("Abhi" / "Abhimanyu")
        val prefix = if (q.length >= 3 && (c.startsWith(q) || q.startsWith(c))) 0.85 else 0.0
        return maxOf(s, prefix)
    }

    private fun tokens(name: String): List<String> =
        name.split(Regex("[\\s._\\-,]+")).map { skeleton(it) }.filter { it.isNotEmpty() }

    /** How well [contact] sounds like [query], 0..1. Every spoken word must find a partner in the contact name. */
    fun score(query: String, contact: String): Double {
        val q = tokens(query)
        val c = tokens(contact)
        if (q.isEmpty() || c.isEmpty()) return 0.0
        var sum = 0.0
        // The very same word is certain, however short its sound skeleton is ("Rahul" and "Rahul Kumar").
        val words = contact.lowercase().split(Regex("[\\s._\\-,]+")).toSet()
        val spoken = query.lowercase().split(Regex("[\\s._\\-,]+")).filter { skeleton(it).isNotEmpty() }
        q.forEachIndexed { i, qt -> sum += if (spoken.getOrNull(i) in words) 1.0 else c.maxOf { tokenScore(qt, it) } }
        val base = sum / q.size
        // a contact with more words than were spoken is slightly less exact than one with the same words
        val extra = (c.size - q.size).coerceAtLeast(0) * 0.03
        return (base - extra).coerceIn(0.0, 1.0)
    }

    fun rank(query: String, names: List<String>, minScore: Double): List<Ranked> =
        names.mapIndexed { i, n -> Ranked(i, score(query, n)) }.filter { it.score >= minScore }.sortedByDescending { it.score }
}
