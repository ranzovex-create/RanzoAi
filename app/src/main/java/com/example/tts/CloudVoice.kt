package com.example.tts

import android.util.Base64
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * A natural, human voice from Gemini's text-to-speech model (free API, the same key as the brain). Returns raw PCM (24 kHz, mono,
 * 16-bit). On any problem it returns null and the caller falls back to the phone's own voice; after a failure it pauses itself for a
 * while so Jarvis never waits twice for a voice that is not there.
 */
object CloudVoice {
    private const val TAG = "CloudVoice"
    const val DEFAULT_MODEL = "gemini-3.1-flash-tts-preview"
    /** Calm, mature, friendly male voice. Others: Charon, Puck, Fenrir, Algenib, Kore (female), Leda (female). */
    const val DEFAULT_VOICE = "Orus"
    const val SAMPLE_RATE = 24000

    /** How the voice should sound. Natural conversation, not an announcer and not a machine. */
    private const val STYLE =
        "Say the following like a real person talking on a relaxed phone call: warm, calm and mature, natural rhythm with small pauses, " +
            "gentle emphasis on the important words, no announcer voice, no robotic evenness, not too slow. Keep Hindi and English words " +
            "in the natural Indian way they are mixed in daily speech"

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    @Volatile private var pausedUntil = 0L

    fun isAvailable(): Boolean = System.currentTimeMillis() >= pausedUntil

    private fun pauseFor(ms: Long) { pausedUntil = System.currentTimeMillis() + ms }

    /** Opens the HTTPS connection ahead of time. */
    fun warmUp(apiKey: String) {
        if (apiKey.isBlank()) return
        try {
            client.newCall(Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1")
                .header("x-goog-api-key", apiKey.trim()).get().build()).execute().use { }
        } catch (_: Exception) {}
    }

    /** Blocking network call: run it on a background dispatcher. */
    fun synthesize(apiKey: String, text: String, model: String, voice: String): ByteArray? {
        return try {
            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "$STYLE: $text")))))
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put("speechConfig", JSONObject().put("voiceConfig",
                        JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))))
                })
            }.toString()
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", apiKey.trim())
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val txt = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Cloud voice HTTP ${resp.code}: ${txt.take(200)}")
                    when (resp.code) {
                        429 -> pauseFor(60_000L)            // quota: the phone voice takes over for a while
                        in 500..599 -> pauseFor(20_000L)
                        else -> pauseFor(300_000L)          // bad model name / key / permissions
                    }
                    return null
                }
                val data = JSONObject(txt)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getJSONObject("inlineData").getString("data")
                val pcm = Base64.decode(data, Base64.DEFAULT)
                if (pcm.isEmpty()) null else pcm
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cloud voice failed: ${e.message}")
            pauseFor(15_000L)
            null
        }
    }
}
