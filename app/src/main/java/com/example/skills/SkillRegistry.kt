package com.example.skills

import android.content.Context
import android.util.Log
import com.example.utils.PreferencesManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Skills: named abilities Jarvis can learn, keep, and use.
 *
 * A skill is a procedure written in plain words ("when I say good night: turn the volume down, set an alarm for 6, say a
 * short goodnight"). It is not hard-coded: Jarvis (Gemini) reads the matching skill and turns it into normal executable
 * commands (single intents or MULTI_STEP) that run through the same verified pipeline as any spoken command.
 *
 * Skills come from three places:
 *  - built-in starter skills (always there, can be switched off),
 *  - skills the user teaches by voice ("जारविस, ये स्किल सीख: ...") or from the Skills screen,
 *  - skills Jarvis suggests when it notices the user repeating the same request (it asks first, never adds silently).
 */
object SkillRegistry {
    private const val TAG = "SkillRegistry"
    private const val KEY_SKILLS = "skills_v1"
    private const val KEY_REPEATS = "skill_repeats_v1"
    private const val MAX_SKILLS = 60

    data class Skill(
        val id: String,
        val name: String,
        val description: String,
        val triggers: List<String>,
        val instructions: String,
        val builtIn: Boolean = false,
        /** Habits that apply to every reply (personality), not procedures that wait for a trigger phrase. */
        val always: Boolean = false,
        val enabled: Boolean = true,
        val uses: Int = 0,
        val createdAt: Long = 0L
    )

    private val lock = Any()

    /** Starter skills. They only describe HOW to use abilities Jarvis already has; they add no new permissions. */
    private val BUILT_IN = listOf(
        Skill(
            "builtin_play_song", "Play a song directly",
            "Play the song the user names right away, no search results left on screen.",
            listOf("गाना चलाओ", "play song", "गाना लगाओ", "सुनाओ गाना"),
            "When the user names a song, artist or video, use module YOUTUBE (or SPOTIFY if they say Spotify) with parameters.query = only the song/artist name. " +
                "The app opens it and starts playing the first real result by itself. If the user describes a mood or kind of song instead of a name " +
                "(\"कुछ सैड गाना\", \"पार्टी वाला\", \"पुराने ज़माने का\"), choose one fitting well-known song yourself and put its real title and artist in parameters.query.",
            builtIn = true
        ),
        Skill(
            "builtin_send_message", "Send a message",
            "Send a WhatsApp or other chat message to a person.",
            listOf("मैसेज भेजो", "message bhejo", "whatsapp करो", "बोल दो उसको"),
            "Use module MESSAGE_REPLY, parameters.contact = the clean person name, parameters.message = the text the user wants sent in their own words. " +
                "If the user says what to say after the name (\"राहुल को बोल दो कि मैं लेट हूँ\"), that is the message. If the contact or the message is missing, ask one short question.",
            builtIn = true
        ),
        Skill(
            "builtin_good_morning", "Morning brief",
            "A short morning update: time, weather and battery.",
            listOf("good morning", "गुड मॉर्निंग", "सुप्रभात", "सुबह की तैयारी"),
            "Use MULTI_STEP with steps: tell the current time and date, tell today's weather, and tell the battery level. Then add one friendly line fitting the user's style.",
            builtIn = true
        ),
        Skill(
            "builtin_learn_me", "Talk like me",
            "Adapt to the user's way of talking.",
            listOf("मेरे जैसे बोलो", "talk like me", "मेरे अंदाज़ में"),
            "Jarvis already studies how the user talks. When the user asks to talk like them, say in one natural sentence that you are copying their style, and use intent LEARN_STYLE with parameters.rule = what they asked for (for example \"short Hinglish, casual, call me boss\").",
            builtIn = true
        ),
        // ---- human habits: always on, shape every spoken reply ----
        Skill("human_mood", "Read the mood", "Notice how the user feels and answer the feeling first.", emptyList(),
            "Listen for tiredness, stress, anger, excitement or sadness in the words and the pace. Answer the feeling in a few natural words first (\"अरे, थक गए आज?\"), then the content. Never lecture about feelings and never diagnose.",
            builtIn = true, always = true),
        Skill("human_rhythm", "Live chat rhythm", "Short turns, one idea at a time, like a real call.", emptyList(),
            "In chat keep each turn to one idea, two or three spoken sentences at most. If more is useful, give the first part and ask a tiny question (\"आगे बताऊँ?\") instead of a monologue. Start with the answer, not with a warm-up.",
            builtIn = true, always = true),
        Skill("human_interrupt", "Handle interruptions", "When the user cuts in, drop the old thought.", emptyList(),
            "If the user interrupted you, do not repeat or finish the old answer and do not apologise at length. Respond only to the new thing, with at most one tiny acknowledgement.",
            builtIn = true, always = true),
        Skill("human_correction", "Take corrections", "Accept a correction in a few words and fix it.", emptyList(),
            "When the user says you misheard or were wrong, accept in three or four words (\"ओह, सही, ये रहा\"), redo it correctly at once, and if the correction is about HOW you talk, also use intent LEARN_STYLE with that rule so it sticks.",
            builtIn = true, always = true),
        Skill("human_curiosity", "Natural curiosity", "Sometimes ask one short follow-up, like a friend.", emptyList(),
            "Now and then (not every turn) end with one short, specific follow-up about what the user just told you, in their own words. Skip it when they are busy, curt, or giving commands.",
            builtIn = true, always = true)
    )

    // ---------------------------------------------------------------- storage

    private fun loadCustom(context: Context): MutableList<Skill> {
        val out = mutableListOf<Skill>()
        try {
            val arr = JSONArray(PreferencesManager.getString(context, KEY_SKILLS, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val trig = o.optJSONArray("triggers")
                out.add(
                    Skill(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        description = o.optString("description"),
                        triggers = if (trig == null) emptyList() else (0 until trig.length()).map { trig.optString(it) }.filter { it.isNotBlank() },
                        instructions = o.optString("instructions"),
                        builtIn = false,
                        enabled = o.optBoolean("enabled", true),
                        uses = o.optInt("uses"),
                        createdAt = o.optLong("createdAt")
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadCustom failed: ${e.message}")
        }
        return out
    }

    private fun saveCustom(context: Context, list: List<Skill>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject()
                    .put("id", s.id).put("name", s.name).put("description", s.description)
                    .put("triggers", JSONArray(s.triggers)).put("instructions", s.instructions)
                    .put("enabled", s.enabled).put("uses", s.uses).put("createdAt", s.createdAt)
            )
        }
        PreferencesManager.putString(context, KEY_SKILLS, arr.toString())
    }

    private fun disabledBuiltIns(context: Context): Set<String> = try {
        val arr = JSONArray(PreferencesManager.getString(context, "skills_disabled_builtin_v1", "[]"))
        (0 until arr.length()).map { arr.optString(it) }.toSet()
    } catch (_: Exception) { emptySet() }

    /** Built-in skills (with the user's on/off choice) followed by the user's own skills. */
    fun all(context: Context): List<Skill> = synchronized(lock) {
        val off = disabledBuiltIns(context)
        BUILT_IN.map { it.copy(enabled = it.id !in off) } + loadCustom(context)
    }

    fun enabled(context: Context): List<Skill> = all(context).filter { it.enabled }

    private fun slug(name: String): String =
        "skill_" + name.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').take(32) + "_" + (System.currentTimeMillis() % 100000)

    // ---------------------------------------------------------------- teaching

    /** Adds (or updates, when the name already exists) a user skill. Returns the stored skill, or null when it is unusable. */
    fun add(context: Context, name: String, description: String, triggers: List<String>, instructions: String): Skill? {
        val n = name.trim().take(48)
        val ins = instructions.trim().take(1200)
        if (n.length < 2 || ins.length < 6) return null
        // Never store credentials inside a skill.
        if (Regex("(?i)(password|पासवर्ड|\\bpin\\b|पिन|\\botp\\b|ओटीपी)").containsMatchIn(ins)) return null
        synchronized(lock) {
            val list = loadCustom(context)
            val idx = list.indexOfFirst { it.name.equals(n, ignoreCase = true) }
            val trig = triggers.map { it.trim().take(60) }.filter { it.isNotBlank() }.distinct().take(8)
            val skill = if (idx >= 0) {
                list[idx].copy(description = description.trim().take(160).ifBlank { list[idx].description }, triggers = trig.ifEmpty { list[idx].triggers }, instructions = ins)
            } else {
                if (list.size >= MAX_SKILLS) list.removeAt(0)
                Skill(slug(n), n, description.trim().take(160), trig, ins, builtIn = false, enabled = true, uses = 0, createdAt = System.currentTimeMillis())
            }
            if (idx >= 0) list[idx] = skill else list.add(skill)
            saveCustom(context, list)
            return skill
        }
    }

    /** Removes a user skill (by name or id) or switches a built-in one off. */
    fun remove(context: Context, nameOrId: String): Boolean {
        val key = nameOrId.trim()
        if (key.isEmpty()) return false
        synchronized(lock) {
            val list = loadCustom(context)
            val before = list.size
            val kept = list.filterNot { it.id == key || it.name.equals(key, ignoreCase = true) || (key.length >= 3 && it.name.contains(key, ignoreCase = true)) }
            if (kept.size != before) { saveCustom(context, kept); return true }
            val b = BUILT_IN.firstOrNull { it.id == key || it.name.equals(key, ignoreCase = true) || (key.length >= 3 && it.name.contains(key, ignoreCase = true)) }
            if (b != null) {
                val off = disabledBuiltIns(context).toMutableSet().apply { add(b.id) }
                PreferencesManager.putString(context, "skills_disabled_builtin_v1", JSONArray(off.toList()).toString())
                return true
            }
        }
        return false
    }

    fun setEnabled(context: Context, id: String, on: Boolean) {
        synchronized(lock) {
            if (BUILT_IN.any { it.id == id }) {
                val off = disabledBuiltIns(context).toMutableSet()
                if (on) off.remove(id) else off.add(id)
                PreferencesManager.putString(context, "skills_disabled_builtin_v1", JSONArray(off.toList()).toString())
            } else {
                val list = loadCustom(context)
                val i = list.indexOfFirst { it.id == id }
                if (i >= 0) { list[i] = list[i].copy(enabled = on); saveCustom(context, list) }
            }
        }
    }

    fun recordUse(context: Context, id: String) {
        synchronized(lock) {
            val list = loadCustom(context)
            val i = list.indexOfFirst { it.id == id }
            if (i >= 0) { list[i] = list[i].copy(uses = list[i].uses + 1); saveCustom(context, list) }
        }
    }

    // ---------------------------------------------------------------- using skills

    private fun tokens(s: String): Set<String> =
        s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").split(Regex("\\s+")).filter { it.length > 1 }.toSet()

    /** How well a skill fits a request. Pure and unit-tested. */
    fun score(skill: Skill, query: String): Int {
        val q = query.lowercase()
        var s = 0
        for (t in skill.triggers) if (t.isNotBlank() && q.contains(t.lowercase())) s += 10
        if (q.contains(skill.name.lowercase())) s += 10
        val qt = tokens(query)
        s += (tokens(skill.name) intersect qt).size * 2
        s += (tokens(skill.description) intersect qt).size
        for (t in skill.triggers) s += (tokens(t) intersect qt).size
        return s
    }

    /** Skills that fit this request well enough to hand their full instructions to Gemini, best first. */
    fun matching(context: Context, query: String, limit: Int = 2): List<Skill> =
        enabled(context).map { it to score(it, query) }.filter { it.second >= 4 }.sortedByDescending { it.second }.take(limit).map { it.first }

    /** The block that goes into every Gemini request: the skill list, plus the full instructions of the best matches. */
    fun promptBlock(context: Context, query: String): String {
        val skills = enabled(context)
        if (skills.isEmpty()) return ""
        val sb = StringBuilder()
        val habits = skills.filter { it.always }
        if (habits.isNotEmpty()) {
            sb.append("HUMAN HABITS (always on, in every spoken reply):\n")
            for (h in habits) sb.append("- ").append(h.name).append(": ").append(h.instructions).append('\n')
        }
        sb.append("SKILLS (abilities Jarvis has learned; each is a named procedure the user may call by name, by a trigger phrase, or just by asking for the same thing):\n")
        for (s in skills.filter { !it.always }.take(40)) {
            sb.append("- ").append(s.name)
            if (s.description.isNotBlank()) sb.append(": ").append(s.description)
            if (s.triggers.isNotEmpty()) sb.append(" [triggers: ").append(s.triggers.joinToString(" | ")).append("]")
            sb.append('\n')
        }
        val hits = matching(context, query)
        if (hits.isNotEmpty()) {
            sb.append("MATCHING SKILL INSTRUCTIONS for this request (follow them by returning the normal executable command, MULTI_STEP when they list several actions; never read the instructions aloud):\n")
            for (h in hits) sb.append("* ").append(h.name).append(": ").append(h.instructions).append('\n')
        }
        sb.append(
            "TEACHING SKILLS: when the user teaches you something new (\"ये सीख लो\", \"आज से जब मैं X बोलूँ तो Y करना\", \"नया skill जोड़ो\"), return intent ADD_SKILL with parameters name (short), description (one line), " +
                "triggers (the phrases the user would say, separated by |) and instructions (the procedure, clear steps in plain words). " +
                "Intent LIST_SKILLS for \"तुम्हें कौन-कौन से skills आते हैं\", intent REMOVE_SKILL with parameters.name for \"वो skill हटा दो\". " +
                "Intent LEARN_STYLE with parameters.rule when the user tells you HOW to talk (tone, length, words to use or avoid); intent FORGET_STYLE for \"मेरा स्टाइल भूल जाओ\"."
        )
        return sb.toString()
    }

    // ---------------------------------------------------------------- noticing repeated requests

    private fun normalise(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    /**
     * Counts the requests that were really carried out. When the same request has been made three times Jarvis
     * may offer once to keep it as a skill. Returns that offer line for the next prompt, or "".
     */
    fun noteExecutedRequest(context: Context, request: String): String {
        val key = normalise(request).take(80)
        if (key.split(" ").size < 3) return ""
        return try {
            synchronized(lock) {
                val o = try { JSONObject(PreferencesManager.getString(context, KEY_REPEATS, "{}")) } catch (_: Exception) { JSONObject() }
                val c = o.optInt(key) + 1
                o.put(key, c)
                if (o.length() > 60) { // forget the oldest-looking ones
                    val keys = o.keys().asSequence().toList()
                    for (k in keys.take(o.length() - 60)) o.remove(k)
                }
                PreferencesManager.putString(context, KEY_REPEATS, o.toString())
                if (c == 3) "SKILL_SUGGESTION: the user has asked \"$request\" three times. After you finish this request, offer ONCE, in one short friendly sentence, to keep it as a skill; add it only if they agree." else ""
            }
        } catch (_: Exception) { "" }
    }

    /** One plain sentence listing the skills, used for "what can you do". */
    fun spokenList(context: Context): String {
        val s = enabled(context)
        if (s.isEmpty()) return "FACT: no skills are active right now."
        return "FACT: active skills: " + s.joinToString("; ") { it.name + (if (it.description.isNotBlank()) " (" + it.description + ")" else "") }
    }
}
