package com.example.learning

import android.content.Context
import android.util.Log
import com.example.utils.PreferencesManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * StyleLearner: Jarvis trains itself on how THIS user talks.
 *
 * Every sentence the user speaks teaches it something: which language mix they use (Hindi script, English words), how long and
 * how fast they talk, how formal or casual they are, which little words they say all the time ("हाँ", "अरे", "यार", "मतलब"),
 * and whether they cut Jarvis off when it talks for too long. From that it builds a short STYLE profile which goes into
 * every Gemini request, so Jarvis answers in the user's own rhythm, vocabulary and mood and not in a fixed "assistant" voice.
 *
 * Two layers:
 *  1. Instant statistics, kept on the phone, updated after every sentence (no network).
 *  2. Every few sentences Gemini reads the last lines and writes a short description of the user's way of speaking
 *     ("distillation"). That paragraph is the deeper, human part of the profile.
 *
 * The user can also teach directly ("ऐसे बात किया करो ...") and reset everything ("मेरा स्टाइल भूल जाओ").
 * Only the user's own words are stored, on this phone, in the app's private preferences.
 */
object StyleLearner {
    private const val TAG = "StyleLearner"
    private const val KEY_STATS = "style_stats_v1"
    private const val KEY_SAMPLES = "style_samples_v1"
    private const val KEY_NOTES = "style_notes_v1"
    private const val KEY_RULES = "style_rules_v1"
    private const val KEY_META = "style_meta_v1"
    private const val MAX_SAMPLES = 40
    private const val MAX_RULES = 15

    /** Small spoken words people say between ideas. Counted when the user says them. */
    private val FILLERS = listOf(
        "हाँ", "हां", "हम्म", "हूँ", "अच्छा", "अरे", "ओह", "वाह", "ठीक है", "मतलब", "देखो", "सुनो", "यार", "भाई", "बॉस", "ओके",
        "yaar", "bhai", "bro", "arre", "acha", "achha", "dekho", "matlab", "basically", "okay", "ok", "hmm", "yeah", "haan"
    )

    /** Casual forms of address: when the user uses them, Jarvis may answer in kind. */
    private val CASUAL = listOf("यार", "भाई", "भैया", "दोस्त", "ब्रो", "yaar", "bhai", "bro", "dost", "buddy", "dude")

    private val lock = Any()

    // ---------------------------------------------------------------- statistics

    private fun loadStats(context: Context): JSONObject = try {
        JSONObject(PreferencesManager.getString(context, KEY_STATS, "{}"))
    } catch (_: Exception) { JSONObject() }

    private fun saveStats(context: Context, o: JSONObject) = PreferencesManager.putString(context, KEY_STATS, o.toString())

    private fun loadSamples(context: Context): JSONArray = try {
        JSONArray(PreferencesManager.getString(context, KEY_SAMPLES, "[]"))
    } catch (_: Exception) { JSONArray() }

    private fun loadMeta(context: Context): JSONObject = try {
        JSONObject(PreferencesManager.getString(context, KEY_META, "{}"))
    } catch (_: Exception) { JSONObject() }

    private fun isDevanagari(c: Char) = c in 'ऀ'..'ॿ'

    /** Pure and unit-tested: how many Devanagari and Latin letters, words, and which fillers a sentence holds. */
    data class LineFacts(
        val words: Int,
        val devanagari: Int,
        val latin: Int,
        val isQuestion: Boolean,
        val isExclaim: Boolean,
        val fillers: List<String>,
        val casual: List<String>
    )

    fun analyse(text: String): LineFacts {
        val clean = text.trim()
        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        var dev = 0
        var lat = 0
        for (c in clean) {
            if (isDevanagari(c)) dev++ else if (c in 'a'..'z' || c in 'A'..'Z') lat++
        }
        val lower = clean.lowercase()
        val padded = " " + lower.replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").replace(Regex("\\s+"), " ") + " "
        val fillers = FILLERS.filter { padded.contains(" ${it.lowercase()} ") }
        val casual = CASUAL.filter { padded.contains(" ${it.lowercase()} ") }
        val q = clean.endsWith("?") || Regex("(?<![\\p{L}\\p{M}])(क्या|क्यों|कैसे|कौन|कब|कहाँ|कहां|कितना|कितने|what|why|how|who|when|where)(?![\\p{L}\\p{M}])").containsMatchIn(lower)
        return LineFacts(words.size, dev, lat, q, clean.endsWith("!"), fillers, casual)
    }

    /** Called after every real sentence the user says to Jarvis. */
    fun observeUser(context: Context, text: String, durationMs: Long = 0L) {
        val clean = text.trim()
        if (clean.length < 2) return
        // Never learn from PIN / password talk.
        if (Regex("(?i)(pin|पिन|password|पासवर्ड|otp|ओटीपी)").containsMatchIn(clean)) return
        try {
            synchronized(lock) {
                val f = analyse(clean)
                val s = loadStats(context)
                s.put("n", s.optInt("n") + 1)
                s.put("words", s.optInt("words") + f.words)
                s.put("dev", s.optInt("dev") + f.devanagari)
                s.put("lat", s.optInt("lat") + f.latin)
                if (f.words <= 4) s.put("short", s.optInt("short") + 1)
                if (f.words >= 12) s.put("long", s.optInt("long") + 1)
                if (f.isQuestion) s.put("q", s.optInt("q") + 1)
                if (f.isExclaim) s.put("ex", s.optInt("ex") + 1)
                if (durationMs in 400..25_000 && f.words >= 2) {
                    s.put("speechMs", s.optLong("speechMs") + durationMs)
                    s.put("speechWords", s.optInt("speechWords") + f.words)
                }
                val fc = s.optJSONObject("fillers") ?: JSONObject()
                for (w in f.fillers) fc.put(w, fc.optInt(w) + 1)
                s.put("fillers", fc)
                val cc = s.optJSONObject("casual") ?: JSONObject()
                for (w in f.casual) cc.put(w, cc.optInt(w) + 1)
                s.put("casual", cc)
                val hours = s.optJSONArray("hours") ?: JSONArray().also { a -> repeat(24) { a.put(0) } }
                val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                hours.put(h, hours.optInt(h) + 1)
                s.put("hours", hours)
                saveStats(context, s)

                val samples = loadSamples(context)
                samples.put(clean.take(220))
                val trimmed = JSONArray()
                val from = (samples.length() - MAX_SAMPLES).coerceAtLeast(0)
                for (i in from until samples.length()) trimmed.put(samples.get(i))
                PreferencesManager.putString(context, KEY_SAMPLES, trimmed.toString())

                val meta = loadMeta(context)
                meta.put("sinceDistill", meta.optInt("sinceDistill") + 1)
                PreferencesManager.putString(context, KEY_META, meta.toString())
                com.example.brain.VoicePersonalityManager.allowCasual = casualAddressAllowed(context)
            }
        } catch (e: Exception) {
            Log.w(TAG, "observeUser failed: ${e.message}")
        }
    }

    /** The user cut Jarvis off. [wordsSpoken] is how much of the answer was already said. A pattern of this means: too long. */
    fun observeBargeIn(context: Context, wordsSpoken: Int) {
        try {
            synchronized(lock) {
                val s = loadStats(context)
                s.put("barge", s.optInt("barge") + 1)
                if (wordsSpoken > 0) {
                    s.put("bargeWords", s.optInt("bargeWords") + wordsSpoken)
                }
                saveStats(context, s)
            }
        } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- reading the profile

    fun casualAddressAllowed(context: Context): Boolean = try {
        val cc = loadStats(context).optJSONObject("casual")
        var total = 0
        if (cc != null) for (k in cc.keys()) total += cc.optInt(k)
        total >= 2
    } catch (_: Exception) { false }

    /** The fillers this user really says (at least twice), most frequent first. */
    fun userFillers(context: Context): List<String> = try {
        val fc = loadStats(context).optJSONObject("fillers")
        val out = mutableListOf<Pair<String, Int>>()
        if (fc != null) for (k in fc.keys()) if (fc.optInt(k) >= 2) out.add(k to fc.optInt(k))
        out.sortedByDescending { it.second }.map { it.first }.take(5)
    } catch (_: Exception) { emptyList() }

    /** True when the user mostly talks in Devanagari: then Jarvis's little acknowledgements should be Hindi. */
    fun prefersHindi(context: Context): Boolean = try {
        val s = loadStats(context)
        val dev = s.optInt("dev"); val lat = s.optInt("lat")
        dev + lat == 0 || dev >= lat
    } catch (_: Exception) { true }

    fun addRule(context: Context, rule: String): Boolean {
        val r = rule.trim().take(240)
        if (r.length < 4) return false
        synchronized(lock) {
            val arr = try { JSONArray(PreferencesManager.getString(context, KEY_RULES, "[]")) } catch (_: Exception) { JSONArray() }
            for (i in 0 until arr.length()) if (arr.optString(i).equals(r, ignoreCase = true)) return true
            arr.put(r)
            val trimmed = JSONArray()
            val from = (arr.length() - MAX_RULES).coerceAtLeast(0)
            for (i in from until arr.length()) trimmed.put(arr.get(i))
            PreferencesManager.putString(context, KEY_RULES, trimmed.toString())
        }
        return true
    }

    /** Spoken corrections about HOW Jarvis talks. Pattern -> rule. Pure and unit-tested. */
    private val CORRECTIONS = listOf(
        Regex("बहुत (लंबा|लम्बा)|छोटा बोल|छोटा जवाब|short(er)?\\b|too long|कम बोल") to "Keep answers short: one or two sentences unless I ask to explain.",
        Regex("(और|ज़्यादा|ज्यादा) (बताओ|detail|विस्तार)|more detail|explain more|पूरा बताओ") to "Give fuller, more detailed answers when I ask a question.",
        Regex("धीरे बोल|slow(er)? down|धीमे") to "Speak slower and in simpler words.",
        Regex("तेज़ बोल|जल्दी बोल|faster|speed up") to "Get to the point faster.",
        Regex("हिंदी में बोल|speak hindi|हिन्दी में") to "Answer in Hindi (Devanagari).",
        Regex("english (me|mein|में) bol|speak english|इंग्लिश में बोल") to "Answer in English.",
        Regex("(मत बोल|मत कहा कर|मत कहो|don't say|stop saying)\\s+(.{2,40})") to ""
    )

    /** If the sentence is a correction about the way Jarvis talks, remember it as a rule. Returns the rule or null. */
    fun observeCorrection(context: Context, text: String): String? {
        val low = text.lowercase()
        for ((re, rule) in CORRECTIONS) {
            val m = re.find(low) ?: continue
            val r = if (rule.isNotEmpty()) rule else "Do not say: \"" + (m.groupValues.lastOrNull()?.trim() ?: "").take(40) + "\"."
            if (r.length >= 8 && addRule(context, r)) return r
        }
        return null
    }

    fun resetAll(context: Context) {
        synchronized(lock) {
            for (k in listOf(KEY_STATS, KEY_SAMPLES, KEY_NOTES, KEY_RULES, KEY_META)) PreferencesManager.putString(context, k, "")
        }
    }

    private fun rules(context: Context): List<String> = try {
        val arr = JSONArray(PreferencesManager.getString(context, KEY_RULES, "[]"))
        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    /** The block that goes into every Gemini request. Empty until Jarvis has heard a few sentences. */
    fun promptBlock(context: Context): String {
        return try {
            val s = loadStats(context)
            val n = s.optInt("n")
            val rl = rules(context)
            val notes = PreferencesManager.getString(context, KEY_NOTES, "")
            if (n < 3 && rl.isEmpty() && notes.isBlank()) return ""
            val sb = StringBuilder()
            sb.append("USER_STYLE (learned from how THIS user really talks. Jarvis adapts to it; it changes your tone, rhythm and word choice, never the facts or the safety rules):\n")
            if (n >= 3) {
                val words = s.optInt("words")
                val avg = if (n > 0) words.toDouble() / n else 0.0
                val dev = s.optInt("dev"); val lat = s.optInt("lat")
                val devShare = if (dev + lat > 0) (100.0 * dev / (dev + lat)).toInt() else 100
                val lang = when {
                    devShare >= 85 -> "almost only Hindi (Devanagari)"
                    devShare >= 45 -> "Hinglish: Hindi with many English words (about $devShare% Hindi letters)"
                    devShare >= 15 -> "mostly English with some Hindi words"
                    else -> "mostly English"
                }
                sb.append("- language: $lang. Answer in the same mix.\n")
                val shortShare = 100.0 * s.optInt("short") / n
                val rhythm = when {
                    avg < 5.0 || shortShare > 60 -> "terse (about ${"%.0f".format(avg)} words per sentence): short, to the point"
                    avg > 12.0 -> "talkative (about ${"%.0f".format(avg)} words per sentence): enjoys detail and stories"
                    else -> "balanced (about ${"%.0f".format(avg)} words per sentence)"
                }
                sb.append("- sentence length: $rhythm\n")
                val sw = s.optInt("speechWords"); val sm = s.optLong("speechMs")
                if (sm > 20_000L && sw > 30) {
                    val wps = sw * 1000.0 / sm
                    sb.append("- speaking pace: ${if (wps > 3.2) "fast" else if (wps < 1.9) "slow and calm" else "normal"}\n")
                }
                if (casualAddressAllowed(context)) {
                    sb.append("- tone: casual and friendly. The user uses words like ${CASUAL.filter { (s.optJSONObject("casual")?.optInt(it) ?: 0) > 0 }.take(3).joinToString(", ")}; you may be as informal and use the same small words back, with warmth and never rudeness.\n")
                } else if (s.optInt("ex") * 5 > n) {
                    sb.append("- tone: energetic, expressive.\n")
                }
                val fl = userFillers(context)
                if (fl.isNotEmpty()) sb.append("- little words the user says often: ${fl.joinToString(", ")}. Use them yourself now and then, the way a person does.\n")
                val barge = s.optInt("barge")
                if (barge >= 2) {
                    val avgSpoken = if (barge > 0) s.optInt("bargeWords") / barge else 0
                    sb.append("- the user cut you off $barge times, after about $avgSpoken words each time: your answers run too long for them. Put the point in the first sentence and keep chat answers to 2 or 3 sentences unless they ask you to explain.\n")
                } else if (s.optInt("q") * 2 > n) {
                    sb.append("- asks many questions: answer directly first, then add the reason.\n")
                }
            }
            if (notes.isNotBlank()) sb.append("- how this user talks (written from their own sentences): ").append(notes.trim()).append('\n')
            if (rl.isNotEmpty()) {
                sb.append("- things the user told you directly about how to talk (always obey):\n")
                for (r in rl) sb.append("   * ").append(r).append('\n')
            }
            val samples = loadSamples(context)
            if (samples.length() >= 3) {
                sb.append("- some of the user's recent sentences, for the feel of their speech: ")
                val picks = (maxOf(0, samples.length() - 3) until samples.length()).map { "\"" + samples.optString(it).take(90) + "\"" }
                sb.append(picks.joinToString(" | ")).append('\n')
            }
            sb.append("Speak like a real person in a live conversation: react while you think, use small spoken words and half-thoughts naturally (like \"हाँ...\", \"अच्छा,\", \"हम्म\", \"अरे वाह\"), vary your rhythm, and match the user's energy.")
            sb.toString()
        } catch (e: Exception) {
            Log.w(TAG, "promptBlock failed: ${e.message}")
            ""
        }
    }

    // ---------------------------------------------------------------- distillation (self-training with Gemini)

    /** True when enough new sentences came in since the last distillation. */
    fun distillDue(context: Context): Boolean {
        val meta = loadMeta(context)
        val since = meta.optInt("sinceDistill")
        val last = meta.optLong("lastDistillAt")
        val total = loadStats(context).optInt("n")
        val firstTime = PreferencesManager.getString(context, KEY_NOTES, "").isBlank()
        val needed = if (firstTime) 6 else 14
        return total >= 6 && since >= needed && System.currentTimeMillis() - last > 4 * 60_000L
    }

    /**
     * Asks Gemini to describe, in a few plain sentences, how this user talks, based on their recent lines and the statistics.
     * [generate] = (systemText, userText) -> model text or null. Runs in the background; failures are ignored.
     */
    suspend fun distill(context: Context, generate: suspend (String, String) -> String?) {
        try {
            if (!distillDue(context)) return
            val samples = loadSamples(context)
            if (samples.length() < 6) return
            val lines = (0 until samples.length()).joinToString("\n") { "- " + samples.optString(it) }
            val oldNotes = PreferencesManager.getString(context, KEY_NOTES, "")
            val system = """
                You study how one person talks to their voice assistant, so the assistant can talk back in a matching way.
                Read the person's recent sentences (speech transcripts: Hindi, English, Hinglish) and write a SHORT profile of their way of speaking, in English,
                at most 70 words, plain text, no lists: their language mix, formality, humour and mood, favourite words or expressions (quote them), how direct or chatty they are,
                and in one sentence how the assistant should sound to feel natural to them. Describe only what is visible in the sentences. Never include names, numbers, passwords or private facts.
            """.trimIndent()
            val user = (if (oldNotes.isNotBlank()) "PREVIOUS PROFILE (refine it, do not just repeat):\n$oldNotes\n\n" else "") + "RECENT SENTENCES:\n$lines"
            val out = generate(system, user)?.trim().orEmpty()
            if (out.length in 20..700) {
                synchronized(lock) {
                    PreferencesManager.putString(context, KEY_NOTES, out)
                    val meta = loadMeta(context)
                    meta.put("sinceDistill", 0)
                    meta.put("lastDistillAt", System.currentTimeMillis())
                    PreferencesManager.putString(context, KEY_META, meta.toString())
                }
                Log.d(TAG, "Style profile refreshed")
            }
        } catch (e: Exception) {
            Log.w(TAG, "distill failed: ${e.message}")
        }
    }

    /** One plain line for the settings / "what have you learned about me" answer. */
    fun summary(context: Context): String {
        val s = loadStats(context)
        val n = s.optInt("n")
        if (n == 0) return "अभी मैंने आपकी बोलचाल के बारे में कुछ सीखा नहीं है।"
        return "FACT: Jarvis has learned from $n of the user's sentences. ${promptBlock(context).take(900)}"
    }
}
