package com.example.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.utils.PreferencesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest

/**
 * Plays an answer in the natural cloud voice, sentence by sentence.
 *
 * Speed comes from a pipeline: every sentence is sent to the voice model the moment Gemini finishes writing it, all in parallel, and
 * played in order, so while sentence 1 is audible sentences 2 and 3 are already being made. A sentence that takes too long, or any
 * failure, hands the rest of the turn to the phone's own voice (reported through [Hooks.onFail]); the user hears no silence.
 * Short lines (thinking sounds, acknowledgements) are cached as audio, so they play instantly and in the same voice.
 */
class NaturalVoice(private val context: Context, private val hooks: Hooks) {

    interface Hooks {
        /** First audio is about to be heard. */
        fun onStart()
        /** Everything was played (or stopped on request when notify = true). */
        fun onDone()
        /** The natural voice cannot continue: speak these remaining sentences with the phone voice. */
        fun onFail(remaining: List<String>, streamClosed: Boolean)
    }

    private class Item(val text: String, val pcm: Deferred<ByteArray?>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var session: Job? = null
    @Volatile private var queue: Channel<Item>? = null
    @Volatile private var quickJob: Job? = null
    @Volatile private var closed = false
    @Volatile private var track: AudioTrack? = null
    @Volatile var active = false
        private set
    private val pendingTexts = ArrayList<String>()
    private var generation = 0

    companion object {
        private const val TAG = "NaturalVoice"
        private const val FIRST_TIMEOUT_MS = 3500L
        private const val NEXT_TIMEOUT_MS = 9000L
        private const val CACHE_DIR = "natural_voice"
        private const val MAX_CACHE_FILES = 80
        const val MAX_CACHED_CHARS = 90

        fun enabled(context: Context): Boolean = PreferencesManager.isNaturalVoiceEnabled(context)
    }

    fun usable(): Boolean = try {
        enabled(context) && CloudVoice.isAvailable() && PreferencesManager.getApiKey(context).isNotBlank()
    } catch (_: Exception) { false }

    private fun model() = PreferencesManager.getNaturalVoiceModel(context)
    private fun voice() = PreferencesManager.getNaturalVoiceName(context)

    // ------------------------------------------------------------------ cache for short lines

    private fun cacheFile(text: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest((voice() + "|" + model() + "|" + text).toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, CACHE_DIR).also { it.mkdirs() }, "$h.pcm")
    }

    fun cached(text: String): ByteArray? = try {
        val f = cacheFile(text)
        if (f.exists() && f.length() > 2000) f.readBytes() else null
    } catch (_: Exception) { null }

    private fun store(text: String, pcm: ByteArray) {
        if (text.length > MAX_CACHED_CHARS) return
        try {
            val f = cacheFile(text)
            f.writeBytes(pcm)
            val files = f.parentFile?.listFiles()?.sortedBy { it.lastModified() } ?: return
            if (files.size > MAX_CACHE_FILES) files.take(files.size - MAX_CACHE_FILES).forEach { it.delete() }
        } catch (_: Exception) {}
    }

    private fun synth(text: String): ByteArray? {
        cached(text)?.let { return it }
        val key = PreferencesManager.getApiKey(context)
        val pcm = CloudVoice.synthesize(key, text, model(), voice())
        if (pcm != null) store(text, pcm)
        return pcm
    }

    /** Makes the audio of short lines ahead of time (one at a time, gently, to stay inside the free quota). */
    fun prewarm(lines: List<String>) {
        if (!usable()) return
        scope.launch {
            for (l in lines.filter { it.isNotBlank() && it.length <= MAX_CACHED_CHARS }.distinct()) {
                if (!usable()) return@launch
                if (cached(l) == null) { synth(l); delay(6500L) }
            }
        }
    }

    /** Plays a cached short line at once, on its own track. False when it is not cached (the caller then uses the phone voice). */
    fun playCached(text: String, onFinished: () -> Unit): Boolean {
        val pcm = cached(text) ?: return false
        quickJob?.cancel()
        quickJob = scope.launch {
            var t: AudioTrack? = null
            try {
                t = buildTrack()
                t.play()
                var off = 0
                while (off < pcm.size) {
                    ensureActive()
                    val n = minOf(4800, pcm.size - off)
                    val w = t.write(pcm, off, n)
                    if (w <= 0) break
                    off += w
                }
                val frames = (pcm.size / 2).toLong()
                var guard = 0
                while (t.playbackHeadPosition.toLong() < frames && guard < 600) { ensureActive(); delay(40L); guard++ }
                delay(80L)
            } catch (_: CancellationException) {
            } catch (e: Exception) {
                Log.w(TAG, "cached play failed: ${e.message}")
            } finally {
                try { t?.stop() } catch (_: Exception) {}
                try { t?.release() } catch (_: Exception) {}
                onFinished()
            }
        }
        return true
    }

    // ------------------------------------------------------------------ one spoken turn

    private fun buildTrack(): AudioTrack {
        val min = AudioTrack.getMinBufferSize(CloudVoice.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(CloudVoice.SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, CloudVoice.SAMPLE_RATE))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** A new answer starts: anything still playing is cut. */
    fun begin() {
        // a thinking sound that is still playing must not overlap the answer
        quickJob?.cancel(); quickJob = null
        stop(notify = false)
        val ch = Channel<Item>(Channel.UNLIMITED)
        queue = ch
        closed = false
        active = true
        synchronized(pendingTexts) { pendingTexts.clear() }
        val myGen = ++generation
        session = scope.launch { play(ch, myGen) }
    }

    /** One finished sentence: synthesis starts now, in parallel with whatever is playing. */
    fun enqueue(text: String) {
        val ch = queue ?: return
        val clean = text.trim()
        if (clean.isBlank() || closed) return
        synchronized(pendingTexts) { pendingTexts.add(clean) }
        ch.trySend(Item(clean, scope.async { synth(clean) }))
    }

    /** Gemini finished writing: no more sentences will come. */
    fun finish() {
        closed = true
        queue?.close()
    }

    fun stop(notify: Boolean) {
        val was = active
        closed = true
        generation++
        session?.cancel()
        session = null
        queue?.close()
        queue = null
        track?.let { try { it.pause(); it.flush() } catch (_: Exception) {} }
        active = false
        if (was && notify) hooks.onDone()
    }

    private suspend fun play(ch: Channel<Item>, myGen: Int) {
        var t: AudioTrack? = null
        var started = false
        var frames = 0L
        var index = 0
        try {
            for (item in ch) {
                val limit = if (index == 0) FIRST_TIMEOUT_MS else NEXT_TIMEOUT_MS
                val pcm = withTimeoutOrNull(limit) { item.pcm.await() }
                index++
                if (pcm == null) {
                    // This sentence did not arrive in time (or failed): the phone voice finishes the turn from here.
                    val rest = ArrayList<String>()
                    synchronized(pendingTexts) {
                        val from = pendingTexts.indexOf(item.text).coerceAtLeast(0)
                        rest.addAll(pendingTexts.drop(from))
                    }
                    item.pcm.cancel()
                    finishTrack(t, frames, started)
                    t = null
                    if (myGen == generation) { active = false; hooks.onFail(rest, closed) }
                    return
                }
                currentCoroutineContext().ensureActive()
                val tr = t ?: buildTrack().also { t = it; track = it }
                if (!started) { started = true; hooks.onStart(); tr.play() }
                var off = 0
                while (off < pcm.size) {
                    currentCoroutineContext().ensureActive()
                    val n = minOf(4800, pcm.size - off)
                    val w = tr.write(pcm, off, n)
                    if (w <= 0) break
                    off += w
                }
                frames += (pcm.size / 2).toLong()
            }
            finishTrack(t, frames, started)
            t = null
            if (myGen == generation) { active = false; hooks.onDone() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "natural playback failed: ${e.message}")
            if (myGen == generation) {
                active = false
                val rest = synchronized(pendingTexts) { ArrayList(pendingTexts) }
                hooks.onFail(if (started) emptyList() else rest, closed)
            }
        } finally {
            try { t?.stop() } catch (_: Exception) {}
            try { t?.release() } catch (_: Exception) {}
            if (track === t) track = null
        }
    }

    /** Lets the audio that was already written play to its end, then frees the track. */
    private suspend fun finishTrack(t: AudioTrack?, frames: Long, started: Boolean) {
        if (t == null || !started) return
        var guard = 0
        while (t.playbackHeadPosition.toLong() < frames && guard < 1500) { delay(40L); guard++ }
        delay(100L)
        try { t.stop() } catch (_: Exception) {}
        try { t.release() } catch (_: Exception) {}
        if (track === t) track = null
    }

    fun shutdown() { quickJob?.cancel(); stop(notify = false); scope.coroutineContext[Job]?.cancel() }
}
