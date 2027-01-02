package com.example.tts

import android.content.Context
import com.example.utils.PreferencesManager

/**
 * The voice Jarvis speaks with. Since v13 the default is NATURAL: a human-sounding Gemini speech voice (see NaturalVoice), and when that
 * is unavailable the phone voice at plain pitch/speed with no effects. The old deep "Ultron" profile stays available on request only.
 * Gemini decides when to change it ("आवाज़ और भारी करो", "normal आवाज़ में बोलो") and returns the numbers or a
 * relative change; this class only keeps them in range and stores them.
 */
object VoiceStyle {

    data class Profile(val pitch: Float, val rate: Float, val bass: Int, val gain: Int = 1000)

    // A phone speaker cannot play real bass, and a very low pitch makes the voice quiet and dull. So: a moderately low pitch for
    // the weight, normal speed, a lift in the "presence" range (clarity) and a strong loudness gain, with only a little bass.
    val ULTRON = Profile(pitch = 0.66f, rate = 1.0f, bass = 450, gain = 1100)
    val DEEP = Profile(pitch = 0.78f, rate = 1.0f, bass = 300, gain = 900)
    val NORMAL = Profile(pitch = 1.0f, rate = 1.0f, bass = 0, gain = 600)
    /** Default since v13: no pitch change, no bass, no loudness boost: those effects were what made the voice sound robotic. */
    val NATURAL = Profile(pitch = 1.0f, rate = 1.0f, bass = 0, gain = 0)

    private fun clamp(p: Profile) = Profile(p.pitch.coerceIn(0.3f, 1.6f), p.rate.coerceIn(0.5f, 1.5f), p.bass.coerceIn(0, 1000), p.gain.coerceIn(0, 2000))

    /** Pure function (unit-tested): the new profile from the old one and what Gemini asked for. */
    fun compute(current: Profile, params: Map<String, String>): Profile {
        var p = when ((params["profile"] ?: params["style"] ?: "").trim().lowercase()) {
            "default", "natural", "human" -> NATURAL
            "ultron", "heavy", "robot" -> ULTRON
            "deep", "deeper" -> DEEP
            "normal", "light", "plain" -> NORMAL
            else -> current
        }
        val change = (params["change"] ?: "").lowercase()
        if (change.isNotBlank()) {
            if (Regex("deep|heav|(?<![a-z])lower?(?![a-z])|भारी|गहर|मोट").containsMatchIn(change)) p = p.copy(pitch = p.pitch - 0.08f, bass = p.bass + 150)
            if (Regex("light|high|thin|हल्क|पतल").containsMatchIn(change)) p = p.copy(pitch = p.pitch + 0.08f, bass = p.bass - 150)
            if (Regex("fast|quick").containsMatchIn(change)) p = p.copy(rate = p.rate + 0.08f)
            if (Regex("slow|धीम").containsMatchIn(change)) p = p.copy(rate = p.rate - 0.08f)
            if (Regex("loud|ज़ोर|जोर|volume").containsMatchIn(change)) p = p.copy(gain = p.gain + 300)
            if (Regex("soft|quiet|धीरे बोल").containsMatchIn(change)) p = p.copy(gain = p.gain - 300)
        }
        params["pitch"]?.toFloatOrNull()?.let { p = p.copy(pitch = it) }
        params["rate"]?.toFloatOrNull()?.let { p = p.copy(rate = it) }
        params["bass"]?.toFloatOrNull()?.let { p = p.copy(bass = it.toInt()) }
        params["gain"]?.toFloatOrNull()?.let { p = p.copy(gain = it.toInt()) }
        return clamp(p)
    }

    fun current(context: Context): Profile = Profile(
        PreferencesManager.getVoicePitch(context),
        PreferencesManager.getVoiceRate(context),
        PreferencesManager.getVoiceBass(context),
        PreferencesManager.getVoiceGain(context)
    )

    /** The effects (pitch / bass / loudness) only exist on the phone voice, so asking for a deep or heavy sound switches to it. */
    fun wantsPhoneEngine(params: Map<String, String>): Boolean {
        val engine = (params["engine"] ?: "").trim().lowercase()
        if (engine == "phone" || engine == "native") return true
        if (engine == "natural" || engine == "cloud") return false
        val profile = (params["profile"] ?: params["style"] ?: "").trim().lowercase()
        if (profile in setOf("ultron", "heavy", "robot", "deep", "deeper")) return true
        return params.containsKey("pitch") || params.containsKey("bass") || params.containsKey("gain")
    }

    fun apply(context: Context, params: Map<String, String>): Profile {
        val p = compute(current(context), params)
        val voiceName = (params["voice_name"] ?: params["voice"] ?: "").trim()
        if (voiceName.isNotBlank()) PreferencesManager.setNaturalVoiceName(context, voiceName)
        val profile = (params["profile"] ?: params["style"] ?: "").trim().lowercase()
        if (profile in setOf("default", "natural", "human") || (params["engine"] ?: "").trim().lowercase().let { it == "natural" || it == "cloud" }) {
            PreferencesManager.setNaturalVoiceEnabled(context, true)
        } else if (wantsPhoneEngine(params)) {
            PreferencesManager.setNaturalVoiceEnabled(context, false)
        }
        PreferencesManager.saveVoiceProfile(context, p.pitch, p.rate, p.bass, p.gain)
        return p
    }
}
