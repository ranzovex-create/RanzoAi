package com.example.live

import android.content.Context
import android.util.Log
import com.example.ai.GeminiBrain
import com.example.brain.MemoryStore
import com.example.data.MessageRepository
import com.example.engine.RootCommandEngine
import com.example.utils.PreferencesManager
import com.example.utils.ShellQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Long-term memory for the live session. The memory table already lives on the phone; this adds the three things that were missing:
 * the owner's facts, a recent-talk summary in every new session, and a copy outside the app that survives a reinstall.
 */
object LiveMemory {
    private const val TAG = "LiveMemory"
    private const val DIR = "/sdcard/Documents/Jarvis"
    private const val FILE = "$DIR/memory.json"
    private const val KEY_DONE = "mem_consolidated_ts"
    const val LESSON = "lesson"

    /** Once per start: restore after a reinstall, and load the owner's facts from assets/owner_profile.txt (an editable text file). */
    suspend fun init(context: Context) = withContext(Dispatchers.IO) {
        try {
            if (MemoryStore.list(context).isEmpty()) restore(context)
            // The owner file is applied again whenever its text changes, so editing it and rebuilding updates what Jarvis knows.
            val text = context.assets.open("owner_profile.txt").bufferedReader().readText()
            val version = text.hashCode().toString()
            if (MemoryStore.get(context, "owner_name") == null || PreferencesManager.getString(context, "owner_profile_version", "") != version) {
                for (line in text.lineSequence()) {
                    val key = line.substringBefore(':').trim()
                    val value = line.substringAfter(':', "").trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) MemoryStore.put(context, key, value, MemoryStore.PERSONAL)
                }
                PreferencesManager.putString(context, "owner_profile_version", version)
            }
        } catch (e: Exception) {
            Log.w(TAG, "init failed: ${e.message}")
        }
    }

    /** What the model is told at the start of every connection. Kept short: each line costs tokens. */
    suspend fun promptBlock(context: Context): String = withContext(Dispatchers.IO) {
        try {
            fun lines(items: List<com.example.data.MemoryItemEntity>) = items.joinToString("\n") { "- ${it.key.replace('_', ' ')}: ${it.value.take(160)}" }
            val owner = MemoryStore.list(context, MemoryStore.PERSONAL).filter { it.key.startsWith("owner_") }
            val prefs = MemoryStore.list(context, MemoryStore.PREFERENCE).take(8)
            val facts = MemoryStore.list(context, MemoryStore.LONG_TERM).take(10)
            val lessons = MemoryStore.list(context, LESSON).take(8)
            val talk = MessageRepository.getInstance(context).getRecentHistory(10)
                .joinToString("\n") { (if (it.role == "user") "Boss: " else "Jarvis: ") + it.content.take(140) }
            buildString {
                if (owner.isNotEmpty()) append("OWNER (your boss and creator):\n${lines(owner)}\n")
                if (prefs.isNotEmpty()) append("HIS PREFERENCES:\n${lines(prefs)}\n")
                if (facts.isNotEmpty()) append("WHAT YOU KNOW:\n${lines(facts)}\n")
                if (lessons.isNotEmpty()) append("LESSONS FROM YOUR OWN MISTAKES:\n${lines(lessons)}\n")
                if (talk.isNotBlank()) append("EARLIER TALK (before this session):\n$talk\n")
            }
        } catch (e: Exception) { "" }
    }

    /**
     * After a quiet period: one small request turns the newest talk into lasting facts, then the whole memory is copied to a file
     * that stays on the phone even if the app is deleted. Skipped when little has been said, so it costs almost nothing.
     */
    suspend fun consolidate(context: Context, brain: GeminiBrain) = withContext(Dispatchers.IO) {
        try {
            val last = PreferencesManager.getString(context, KEY_DONE, "0").toLongOrNull() ?: 0L
            val fresh = MessageRepository.getInstance(context).getRecentHistory(30).filter { it.timestamp > last }
            val userTurns = fresh.count { it.role == "user" }
            if (userTurns >= 3) {
                val talk = fresh.joinToString("\n") { (if (it.role == "user") "Boss: " else "Jarvis: ") + it.content.take(200) }
                val answer = brain.generateOnce(
                    PreferencesManager.getApiKey(context), PreferencesManager.getSelectedModel(context),
                    "Read a conversation between a phone assistant and its owner. List at most 5 lasting facts worth remembering about the owner " +
                        "(people, plans, preferences, projects, habits). One per line as 'short_key: fact'. Skip small talk, passwords, codes and anything uncertain. " +
                        "If nothing is worth keeping, answer exactly NONE.",
                    talk, thinking = "MINIMAL", temperature = 0.1
                )
                answer?.lines()?.forEach { line ->
                    val key = line.substringBefore(':').trim().removePrefix("-").trim()
                    val value = line.substringAfter(':', "").trim()
                    if (key.length in 2..40 && value.length in 3..200 && !line.equals("NONE", true)) {
                        // Inferred by the model, so it never overwrites something the owner really said.
                        MemoryStore.put(context, key, value, MemoryStore.LONG_TERM, assumed = true)
                    }
                }
                PreferencesManager.putString(context, KEY_DONE, System.currentTimeMillis().toString())
            }
            export(context)
        } catch (e: Exception) {
            Log.w(TAG, "consolidate failed: ${e.message}")
        }
    }

    suspend fun export(context: Context) {
        // Lessons and diagnoses are not in the general list, so they are added by name.
        val items = MemoryStore.list(context) + MemoryStore.list(context, LESSON)
        if (items.isEmpty()) return
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("key", it.key).put("value", it.value).put("category", it.category).put("updatedAt", it.updatedAt)) }
        val temp = File(context.cacheDir, "memory_export.json").apply { writeText(array.toString()) }
        RootCommandEngine.execute("mkdir -p ${ShellQuote.q(DIR)} && cp ${ShellQuote.q(temp.absolutePath)} ${ShellQuote.q(FILE)}")
        temp.delete()
    }

    private suspend fun restore(context: Context) {
        val r = RootCommandEngine.execute("cat ${ShellQuote.q(FILE)}")
        if (!r.success || r.stdout.isBlank()) return
        val array = JSONArray(r.stdout)
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val category = o.optString("category", MemoryStore.LONG_TERM)
            MemoryStore.put(context, o.optString("key"), o.optString("value"), MemoryStore.kindOf(category), MemoryStore.isAssumed(category))
        }
        Log.i(TAG, "restored ${array.length()} memories from the backup file")
    }
}
