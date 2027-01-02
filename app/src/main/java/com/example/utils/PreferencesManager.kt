package com.example.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

object PreferencesManager {
    private const val PREF_NAME = "max_secure_prefs"
    private const val KEY_GEMINI_API_KEY = "gemini_api_key"
    private const val KEY_GROQ_API_KEY = "groq_api_key"
    private const val KEY_SELECTED_MODEL = "selected_gemini_model"
    private const val KEY_SERVICE_ENABLED = "service_enabled"

    // Building the encrypted file hits the Android Keystore, which is slow. Do it once, not on every read.
    @Volatile private var cachedPrefs: SharedPreferences? = null

    /** Set when the Android Keystore could not be used. Jarvis then keeps settings and the API key in memory only: never in plain text on disk. */
    @Volatile var secureStorageError: String? = null
        private set

    const val SECURE_STORAGE_MESSAGE =
        "इस फ़ोन का सुरक्षित स्टोरेज (Android Keystore) नहीं चल रहा, इसलिए मैं API key और सेटिंग्स डिस्क पर नहीं रखूँगा। वे सिर्फ़ इसी रन तक याद रहेंगी; ऐप दोबारा खुलने पर key फिर डालनी होगी।"

    private fun build(app: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(
            app, PREF_NAME, masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun getEncryptedPreferences(context: Context): SharedPreferences {
        cachedPrefs?.let { return it }
        synchronized(this) {
            cachedPrefs?.let { return it }
            val app = context.applicationContext
            val created = try {
                build(app)
            } catch (first: Exception) {
                // A keystore that was reset (restore from backup, lock-screen change on some ROMs) leaves a file nobody can decrypt. One clean
                // retry on an empty file; that loses the old settings but is better than failing, and nothing is ever stored unencrypted.
                try {
                    app.deleteSharedPreferences(PREF_NAME)
                    build(app)
                } catch (second: Exception) {
                    secureStorageError = second.javaClass.simpleName + ": " + (second.message ?: "")
                    MemoryOnlyPrefs().also { mem ->
                        // A plain-text copy from an older Jarvis version may exist: use it for this run, then erase it from the disk.
                        try {
                            val legacy = app.getSharedPreferences(PREF_NAME + "_plain_fallback", Context.MODE_PRIVATE)
                            val e = mem.edit()
                            for ((k, v) in legacy.all) when (v) {
                                is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v)
                                is Long -> e.putLong(k, v); is Float -> e.putFloat(k, v)
                            }
                            e.apply()
                            legacy.edit().clear().apply()
                        } catch (_: Exception) {}
                    }
                }
            }
            cachedPrefs = created
            return created
        }
    }

    /** Minimal in-memory SharedPreferences used only when encrypted storage is impossible. Nothing here ever reaches the disk. */
    private class MemoryOnlyPrefs : SharedPreferences {
        private val map = java.util.concurrent.ConcurrentHashMap<String, Any>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = map[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = HashMap<String, Any?>()
            private var clear = false
            override fun putString(key: String?, value: String?) = apply { pending[key ?: return@apply] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { pending[key ?: return@apply] = values }
            override fun putInt(key: String?, value: Int) = apply { pending[key ?: return@apply] = value }
            override fun putLong(key: String?, value: Long) = apply { pending[key ?: return@apply] = value }
            override fun putFloat(key: String?, value: Float) = apply { pending[key ?: return@apply] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { pending[key ?: return@apply] = value }
            override fun remove(key: String?) = apply { pending[key ?: return@apply] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clear) map.clear()
                for ((k, v) in pending) if (v == null) map.remove(k) else map[k] = v
                pending.clear(); clear = false
            }
        }
    }

    /** True when settings and the API key are protected by the Android Keystore. */
    fun isSecureStorageAvailable(context: Context): Boolean { getEncryptedPreferences(context); return secureStorageError == null }

    // ---------- "Always listening": Jarvis starts by itself after boot and comes back when it is swiped away ----------
    /** Background always-on microphone is opt-in; tapping Start explicitly enables it. */
    fun isAlwaysOn(context: Context): Boolean = getEncryptedPreferences(context).getBoolean("always_on", false)
    fun setAlwaysOn(context: Context, on: Boolean) { getEncryptedPreferences(context).edit().putBoolean("always_on", on).apply() }

    // ---------- Live mic (v6): always-open microphone with Gemini hearing; falls back to the phone recogniser when off ----------
    fun isLiveMicEnabled(context: Context): Boolean = getEncryptedPreferences(context).getBoolean("live_mic_v6", true)
    fun setLiveMicEnabled(context: Context, on: Boolean) { getEncryptedPreferences(context).edit().putBoolean("live_mic_v6", on).apply() }

    // ---------- Small generic storage (automation rules) ----------
    fun getString(context: Context, key: String, default: String): String =
        getEncryptedPreferences(context).getString(key, default) ?: default

    fun putString(context: Context, key: String, value: String) {
        getEncryptedPreferences(context).edit().putString(key, value).apply()
    }

    // ---------- Voice profile: natural by default (v13). The old "voice2_*" Ultron numbers (pitch 0.66, bass, loudness boost) are
    // abandoned on purpose: they were the robotic sound. New keys so phones that stored them start natural. ----------
    fun getVoicePitch(context: Context): Float = getEncryptedPreferences(context).getFloat("voice3_pitch", 1.0f)
    fun getVoiceRate(context: Context): Float = getEncryptedPreferences(context).getFloat("voice3_rate", 1.0f)
    fun getVoiceBass(context: Context): Int = getEncryptedPreferences(context).getInt("voice3_bass", 0)
    fun getVoiceGain(context: Context): Int = getEncryptedPreferences(context).getInt("voice3_gain", 0)
    fun saveVoiceProfile(context: Context, pitch: Float, rate: Float, bass: Int, gain: Int) {
        getEncryptedPreferences(context).edit()
            .putFloat("voice3_pitch", pitch).putFloat("voice3_rate", rate).putInt("voice3_bass", bass).putInt("voice3_gain", gain).apply()
    }

    // ---------- Natural voice (v13): Gemini speech model, sentence by sentence, phone voice as automatic fallback ----------
    fun isNaturalVoiceEnabled(context: Context): Boolean = getEncryptedPreferences(context).getBoolean("natural_voice_v13", false)
    fun setNaturalVoiceEnabled(context: Context, on: Boolean) { getEncryptedPreferences(context).edit().putBoolean("natural_voice_v13", on).apply() }
    fun getNaturalVoiceName(context: Context): String =
        getEncryptedPreferences(context).getString("natural_voice_name", null)?.takeIf { it.isNotBlank() } ?: com.example.tts.CloudVoice.DEFAULT_VOICE
    fun setNaturalVoiceName(context: Context, name: String) { getEncryptedPreferences(context).edit().putString("natural_voice_name", name).apply() }
    fun getNaturalVoiceModel(context: Context): String =
        getEncryptedPreferences(context).getString("natural_voice_model", null)?.takeIf { it.isNotBlank() } ?: com.example.tts.CloudVoice.DEFAULT_MODEL

    // ---------- Speech recognition language ----------
    private const val KEY_SPEECH_LANGUAGE = "speech_language"

    /** Language the phone's speech recognizer listens for first. Hindi by default, because the user speaks Hindi/Hinglish. */
    fun getSpeechLanguage(context: Context): String =
        (getEncryptedPreferences(context).getString(KEY_SPEECH_LANGUAGE, "") ?: "").ifBlank { "hi-IN" }

    fun saveSpeechLanguage(context: Context, languageTag: String) {
        getEncryptedPreferences(context).edit().putString(KEY_SPEECH_LANGUAGE, languageTag.trim()).apply()
    }

    fun getApiKey(context: Context): String {
        val prefs = getEncryptedPreferences(context)
        val savedKey = prefs.getString(KEY_GEMINI_API_KEY, "") ?: ""
        if (savedKey.isNotBlank()) {
            return savedKey
        }
        val legacyKey = prefs.getString(KEY_GROQ_API_KEY, "") ?: ""
        if (legacyKey.startsWith("AIzaSy")) {
            return legacyKey
        }
        val buildKey = com.example.BuildConfig.GEMINI_API_KEY
        if (buildKey.isNotBlank() && !buildKey.contains("MY_GEMINI_API_KEY")) {
            return buildKey
        }
        return ""
    }

    fun saveApiKey(context: Context, apiKey: String) {
        val prefs = getEncryptedPreferences(context)
        prefs.edit().putString(KEY_GEMINI_API_KEY, apiKey.trim()).apply()
    }

    fun getSelectedModel(context: Context): String {
        val prefs = getEncryptedPreferences(context)
        val savedModel = prefs.getString(KEY_SELECTED_MODEL, "") ?: ""
        if (savedModel.isNotBlank() && 
            !savedModel.contains("1.5") && 
            !savedModel.contains("2.0") &&
            !savedModel.contains("2.5") &&
            savedModel != "gemini-pro") {
            return savedModel
        }
        return "gemini-3.5-flash-lite"
    }

    fun saveSelectedModel(context: Context, model: String) {
        val prefs = getEncryptedPreferences(context)
        prefs.edit().putString(KEY_SELECTED_MODEL, model.trim()).apply()
    }

    fun isServiceEnabled(context: Context): Boolean {
        return getEncryptedPreferences(context).getBoolean(KEY_SERVICE_ENABLED, true)
    }

    fun setServiceEnabled(context: Context, enabled: Boolean) {
        getEncryptedPreferences(context).edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
    }

}
