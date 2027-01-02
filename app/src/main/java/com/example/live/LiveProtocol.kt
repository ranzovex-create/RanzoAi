package com.example.live

import org.json.JSONArray
import org.json.JSONObject

/** Messages of the Gemini Live WebSocket (BidiGenerateContent). No audio or network code here. */
object LiveProtocol {
    /** Defaults only. The app reads "live_model" and "live_voice" from settings, so a new model needs no rebuild. */
    const val MODEL = "gemini-live-1"
    const val VOICE = "Charon"
    const val INPUT_RATE = 16000
    const val OUTPUT_RATE = 24000
    const val URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    fun urlFor(apiKey: String) = "$URL?key=$apiKey"   // the documented way to log in

    /**
     * New live models run tools in the background unless told otherwise. Only the slow jobs below may do that: they never ask a
     * yes/no question, so it is safe for the talk to go on. Everything else blocks, so consent checks see the right turn.
     */
    val ASYNC = setOf("code_build", "app_install", "think_hard", "self_diagnose")

    class Fn(val name: String, val description: String, val params: List<String>)
    class Call(val id: String, val name: String, val args: Map<String, String>)

    /** [lean] drops the optional extras, for a server that refused the full setup. */
    fun setup(system: String, functions: List<Fn>, resumeHandle: String?, lean: Boolean = false, model: String = MODEL, voice: String = VOICE, proactive: Boolean = true): String {
        val decls = JSONArray()
        functions.forEach { f ->
            val d = JSONObject().put("name", f.name).put("description", f.description)
            if (!model.contains("3.1-flash-live")) d.put("behavior", if (f.name in ASYNC) "NON_BLOCKING" else "BLOCKING")
            if (f.params.isNotEmpty()) {
                val props = JSONObject()
                f.params.forEach { props.put(it, JSONObject().put("type", "STRING")) }
                d.put("parameters", JSONObject().put("type", "OBJECT").put("properties", props))
            }
            decls.put(d)
        }
        val speech = JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))
        val setup = JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")).put("speechConfig", speech))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)).apply { if (!lean) put(JSONObject().put("googleSearch", JSONObject())) })
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection", JSONObject().put("silenceDurationMs", 600).put("prefixPaddingMs", 80)))
            .put("sessionResumption", JSONObject().apply { if (!resumeHandle.isNullOrBlank()) put("handle", resumeHandle) })
        if (!lean) {
            // Lets the model stay silent for talk that is not meant for it (TV, music, other people).
            if (proactive && model.contains("2.5")) setup.put("proactivity", JSONObject().put("proactiveAudio", true))
        }
        // Every turn is billed for the whole context, so it is kept short. Never dropped, also not in the reduced setup.
        setup.put("contextWindowCompression", JSONObject().put("triggerTokens", 14000).put("slidingWindow", JSONObject().put("targetTokens", 7000)))
        return JSONObject().put("setup", setup).toString()
    }

    /** The server says "still working" with turnComplete when more output may follow. */
    fun isFinished(serverContent: JSONObject) = serverContent.optString("interactionStatus") != "IN_PROGRESS"

    fun audio(base64Pcm: String): String = JSONObject().put("realtimeInput",
        JSONObject().put("audio", JSONObject().put("mimeType", "audio/pcm;rate=$INPUT_RATE").put("data", base64Pcm))).toString()

    fun image(base64Jpeg: String): String = JSONObject().put("realtimeInput",
        JSONObject().put("video", JSONObject().put("mimeType", "image/jpeg").put("data", base64Jpeg))).toString()

    fun audioEnd(): String = JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString()

    fun text(t: String): String = JSONObject().put("realtimeInput", JSONObject().put("text", t)).toString()

    fun toolResponse(id: String, name: String, ok: Boolean, result: String, scheduling: String? = null): String {
        val response = JSONObject().put("ok", ok).put("result", result.take(4000))
        val one = JSONObject().put("id", id).put("name", name).put("response", response)
        if (scheduling != null) one.put("scheduling", scheduling)
        return JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(one))).toString()
    }

    fun calls(toolCall: JSONObject): List<Call> {
        val a = toolCall.optJSONArray("functionCalls") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val c = a.optJSONObject(i) ?: return@mapNotNull null
            val args = HashMap<String, String>()
            c.optJSONObject("args")?.let { o -> val k = o.keys(); while (k.hasNext()) { val key = k.next() as String; args[key] = o.optString(key) } }
            Call(c.optString("id"), c.optString("name"), args)
        }
    }
}
