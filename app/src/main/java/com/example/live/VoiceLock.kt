package com.example.live

import android.content.Context
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Answers only the owner. Everything runs on the phone; the recordings are never stored or sent, only the numbers of the voice. */
class VoiceLock(private val context: Context, private val say: (String) -> Unit, private val log: (String) -> Unit) {

    private val modelFile get() = File(context.filesDir, "speaker.onnx")
    private val printFile get() = File(context.filesDir, "voiceprint.txt")
    private val prefs get() = context.getSharedPreferences("voice_lock", Context.MODE_PRIVATE)

    @Volatile private var extractor: SpeakerEmbeddingExtractor? = null
    @Volatile private var print: VoicePrint? = null
    @Volatile var verifiedAt = 0L
        private set
    /** True while Jarvis waits for the owner: a task runs or a yes/no is open. */
    @Volatile var expecting = false

    val level get() = prefs.getString("level", "normal") ?: "normal"
    val enrolling get() = recording != null
    val active get() = prefs.getBoolean("on", false) && print != null && extractor != null

    private var recording: ArrayList<FloatArray>? = null
    private val segment = ArrayList<ByteArray>()
    private var recordingSince = 0L

    /** Called once when Jarvis starts. If the lock cannot run, Jarvis keeps listening to everybody and says so: never locked out. */
    fun load() {
        print = runCatching { VoicePrint.decode(printFile.readText()) }.getOrNull()
        if (print != null && modelFile.isFile) open()
        if (prefs.getBoolean("on", false) && !active) log("Voice lock could not start, so every voice is heard")
    }

    private fun open(): Boolean = extractor != null || try {
        extractor = SpeakerEmbeddingExtractor(config = SpeakerEmbeddingExtractorConfig(model = modelFile.absolutePath, numThreads = 2))
        true
    } catch (e: Throwable) {   // also a missing native library (phone that is not 64-bit ARM)
        log("Speaker check is not available: ${e.message}")
        false
    }

    private fun embed(audio: List<ByteArray>): FloatArray? {
        val engine = extractor ?: return null
        val samples = FloatArray(audio.sumOf { it.size / 2 })
        var k = 0
        for (f in audio) { var i = 0; while (i + 1 < f.size) { samples[k++] = ((f[i + 1].toInt() shl 8) or (f[i].toInt() and 0xff)).toShort() / 32768f; i += 2 } }
        val stream = engine.createStream()
        return try {
            stream.acceptWaveform(samples, LiveProtocol.INPUT_RATE)
            stream.inputFinished()
            if (engine.isReady(stream)) engine.compute(stream) else null
        } finally { stream.release() }
    }

    val gate = SpeakerGate { audio, short -> isOwner(audio, short) }

    private fun isOwner(audio: List<ByteArray>, short: Boolean): Boolean {
        val known = print ?: return true
        val v = try { embed(audio) } catch (e: Exception) { log("Speaker check failed: ${e.message}"); return true }
            ?: return short && recent()   // too little sound to judge
        val ok = known.accepts(v, level, short, recent() || expecting)
        if (ok) {
            verifiedAt = System.currentTimeMillis()
            if (!short) known.learn(v).let { if (it !== known) { print = it; printFile.writeText(it.encode()) } }
        }
        return ok
    }

    private fun recent() = System.currentTimeMillis() - verifiedAt < 12_000L

    /** During enrolment the microphone feeds this instead of Gemini. Only speech frames arrive. */
    @Synchronized fun record(frame: ByteArray) {
        val pieces = recording ?: return
        segment.add(frame)
        if (segment.size < 30) return
        runCatching { embed(segment) }.getOrNull()?.let { pieces.add(it) }
        segment.clear()
        if (pieces.size == VoicePrint.SEGMENTS / 2) say("आधा हो गया, बोलते रहिए।")
        if (pieces.size >= VoicePrint.SEGMENTS) finish()
    }

    /** Gives up after five minutes, so a forgotten enrolment does not leave Jarvis deaf. */
    @Synchronized fun checkTimeout() {
        if (recording != null && System.currentTimeMillis() - recordingSince > 5 * 60_000L) { recording = null; segment.clear(); say("आवाज़ सीखना रुक गया, समय पूरा हो गया।") }
    }

    @Synchronized fun cancel() { recording = null; segment.clear() }

    private fun finish() {
        val built = VoicePrint.enroll(recording.orEmpty())
        recording = null
        if (built == null) { say("आवाज़ साफ़ नहीं मिली। शांत जगह में फिर से कहिए, मेरी आवाज़ सीखो।"); return }
        print = built
        printFile.writeText(built.encode())
        prefs.edit().putBoolean("on", true).apply()
        say("हो गया। अब मैं आपकी आवाज़ पहचानता हूँ। Voice lock चालू है।")
    }

    suspend fun learnMyVoice(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!modelFile.isFile) {
            say("पहचान वाला model एक बार download हो रहा है, लगभग अट्ठाईस MB।")
            val failure = download()
            if (failure != null) return@withContext false to "could not download the voice model: $failure"
        }
        if (!open()) return@withContext false to "the speaker check cannot run on this phone"
        synchronized(this@VoiceLock) { recording = ArrayList(); segment.clear(); recordingSince = System.currentTimeMillis() }
        say("अब करीब एक minute तक अपनी आम आवाज़ में कुछ भी बोलते रहिए, जैसे कोई कहानी। आस-पास शांति रखिए।")
        true to "enrolment started: the phone's own voice is guiding him. Say nothing now."
    }

    private fun download(): String? {
        val part = File(context.filesDir, "speaker.part")
        return try {
            val c = URL(MODEL_URL).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000; c.readTimeout = 60_000
            val sha = MessageDigest.getInstance("SHA-256")
            c.inputStream.use { input -> part.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val n = input.read(buffer); if (n < 0) break; sha.update(buffer, 0, n); out.write(buffer, 0, n) }
            } }
            // The file is run by a native library: only the exact file that was tested is accepted.
            if (sha.digest().joinToString("") { "%02x".format(it) } != MODEL_SHA256) "the file did not match"
            else if (!part.renameTo(modelFile)) "could not save it" else null
        } catch (e: Exception) { e.message ?: "network error" } finally { part.delete() }
    }

    fun setOn(on: Boolean): Pair<Boolean, String> {
        if (on && (print == null || !modelFile.isFile || !open())) return false to "his voice is not learned yet: use action learn first"
        prefs.edit().putBoolean("on", on).apply()
        return true to if (on) "voice lock is on" else "voice lock is off, every voice is heard"
    }

    fun setLevel(level: String): Pair<Boolean, String> { prefs.edit().putString("level", level).apply(); return true to "voice lock strictness: $level" }

    fun forget(): Pair<Boolean, String> {
        cancel(); print = null; printFile.delete(); prefs.edit().putBoolean("on", false).apply()
        return true to "the saved voice is deleted and the lock is off"
    }

    fun status() = "voice lock ${if (active) "on" else "off"}, strictness $level, voice ${if (print != null) "learned" else "not learned"}"

    private companion object {
        const val MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"
        const val MODEL_SHA256 = "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"
    }
}
