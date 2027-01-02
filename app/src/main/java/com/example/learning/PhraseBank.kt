package com.example.learning

import android.content.Context
import android.util.Log
import com.example.utils.PreferencesManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * The small spoken lines Jarvis needs INSTANTLY (a thinking sound, "go ahead", "say that again", a wake-up reply, an offline note).
 * None of them is written in the code: Gemini writes them in the user's own language mix and style and they are cached here.
 * A line is used only when the bank has one; with an empty bank (first start, no key) Jarvis stays silent rather than speak a
 * hard-coded sentence.
 */
object PhraseBank {
    private const val TAG = "PhraseBank"
    private const val KEY = "phrase_bank_v1"
    private const val KEY_AT = "phrase_bank_at_v1"
    private const val REFRESH_MS = 3 * 60 * 60 * 1000L

    val CATEGORIES = listOf("filler", "ack", "retry", "wake", "offline")

    @Volatile private var app: Context? = null
    @Volatile private var cache: Map<String, List<String>>? = null
    private val lastPick = HashMap<String, String>()

    fun attach(context: Context) { app = context.applicationContext }

    private fun load(context: Context): Map<String, List<String>> {
        cache?.let { return it }
        val out = HashMap<String, List<String>>()
        try {
            val raw = PreferencesManager.getString(context, KEY, "")
            if (raw.isNotBlank()) {
                val o = JSONObject(raw)
                for (c in CATEGORIES) {
                    val a = o.optJSONArray(c) ?: continue
                    out[c] = (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotBlank() }
                }
            }
        } catch (e: Exception) { Log.w(TAG, "load failed: ${e.message}") }
        cache = out
        return out
    }

    /** A random line of the category, never the same twice in a row, or null when the bank has none. */
    fun pick(category: String, context: Context? = app): String? {
        val c = context ?: return null
        val pool = load(c)[category].orEmpty()
        if (pool.isEmpty()) return null
        val last = synchronized(lastPick) { lastPick[category] }
        val choice = pool.filter { it != last }.ifEmpty { pool }.random()
        synchronized(lastPick) { lastPick[category] = choice }
        return choice
    }

    /** Every line of a category (used to make their audio ahead of time). */
    fun all(category: String, context: Context? = app): List<String> {
        val c = context ?: return emptyList()
        return load(c)[category].orEmpty()
    }

    fun due(context: Context): Boolean {
        val at = PreferencesManager.getString(context, KEY_AT, "0").toLongOrNull() ?: 0L
        return load(context).isEmpty() || System.currentTimeMillis() - at > REFRESH_MS
    }

    /** Pure and unit-tested: reads the model's JSON answer. Null when nothing usable is in it. */
    fun parse(raw: String): Map<String, List<String>>? {
        val cleaned = raw.replace("```json", "").replace("```", "").trim()
        val s = cleaned.indexOf('{'); val e = cleaned.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try {
            val o = JSONObject(cleaned.substring(s, e + 1))
            val out = HashMap<String, List<String>>()
            for (c in CATEGORIES) {
                val a: JSONArray = o.optJSONArray(c) ?: continue
                val list = (0 until a.length()).map { a.optString(it).trim().take(160) }.filter { it.length >= 2 }.take(12)
                if (list.isNotEmpty()) out[c] = list
            }
            if (out.isEmpty()) null else out
        } catch (ex: Exception) { null }
    }

    /** Asks Gemini for a fresh set. [generate] = (system, user) -> model text or null. Failures keep the old set. */
    suspend fun refresh(context: Context, generate: suspend (String, String) -> String?) {
        try {
            val style = StyleLearner.promptBlock(context)
            val system = """
                You write the short spoken lines of a voice assistant named Jarvis (जारविस). Output ONLY one JSON object with these keys,
                each an array of lines: 
                "filler": 8 tiny thinking sounds of one to three words, said while the answer is being prepared (like a person says "hmm", "achha...").
                "ack": 6 short lines said right after the user told Jarvis to stop or wait: "go on, I am listening" in spirit.
                "retry": 6 short lines for "I did not catch that, say it again".
                "wake": 6 short lines for when the user only says Jarvis's name: "yes, tell me".
                "offline": 4 short lines for "I cannot reach my brain (internet or key problem) right now".
                Write like a real person in a live call: warm, natural, never robotic, never repeating the same wording. Use the language mix
                and the tone of the user described below (Hindi in Devanagari, English in Latin letters, or Hinglish). No quotation marks, no emojis.
                $style
            """.trimIndent()
            val raw = generate(system, "Write the lines now.") ?: return
            val parsed = parse(raw) ?: return
            val merged = HashMap(load(context))
            merged.putAll(parsed)
            val o = JSONObject()
            for ((k, v) in merged) o.put(k, JSONArray(v))
            PreferencesManager.putString(context, KEY, o.toString())
            PreferencesManager.putString(context, KEY_AT, System.currentTimeMillis().toString())
            cache = merged
            Log.d(TAG, "Phrase bank refreshed: " + merged.entries.joinToString { "${it.key}=${it.value.size}" })
        } catch (e: Exception) {
            Log.w(TAG, "refresh failed: ${e.message}")
        }
    }

    fun reset(context: Context) {
        cache = emptyMap()
        PreferencesManager.putString(context, KEY, "")
        PreferencesManager.putString(context, KEY_AT, "0")
    }
}
