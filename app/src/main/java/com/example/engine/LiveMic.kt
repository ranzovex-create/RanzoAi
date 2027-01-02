package com.example.engine

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.example.service.AcousticEchoManager
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * LiveMic: the always-open, full-duplex microphone of Jarvis.
 *
 * WHY: the old pipeline used Android's SpeechRecognizer. It (1) takes audio focus, so YouTube / Spotify PAUSED whenever the
 * microphone opened, (2) is turn-based (listen, think, speak, listen), so Jarvis could not hear "रुको" while talking, and
 * (3) beeps and restarts all the time. LiveMic uses a plain AudioRecord:
 *  - it never asks for audio focus and never changes the audio mode, so music keeps playing;
 *  - it stays open while Jarvis thinks and speaks, so the user can interrupt at any moment (barge-in);
 *  - it cuts the speech into utterances with an adaptive voice detector and hands each one to the transcriber.
 *
 * Echo (Jarvis's own voice, a notification, a song) is handled in three layers: hardware echo cancellation attached to the
 * recording session, an adaptive noise floor that learns how loud the room (and the music) is, and, while Jarvis speaks, a
 * second threshold that is calibrated on the echo level of that very moment.
 */
class LiveMic(private val listener: Listener) {

    interface Listener {
        /** Called on the mic thread. Level is 0..1, for the animation. */
        fun onLevel(level: Float)
        /** The user started to speak (while Jarvis was silent). */
        fun onSpeechStart()
        /** The user talks over Jarvis: stop talking now. Fired at most once per utterance. */
        fun onBargeIn()
        /** One finished utterance: 16 kHz mono PCM16 little endian, with the audio from just before the voice started. */
        fun onUtterance(pcm: ByteArray, durationMs: Long, bargeIn: Boolean, nearSelf: Boolean, specId: Long)
        /** The user paused for a moment: the audio so far may already be sent to the transcriber while we wait to see if they go on. */
        fun onPause(pcm: ByteArray, specId: Long) {}
        /** The microphone could not be opened or kept open. */
        fun onFailure(reason: String)
    }

    /** True while Jarvis (or a notification voice) is speaking. Supplied by the service, read on every frame. */
    @Volatile var isSelfSpeaking: () -> Boolean = { false }
    /** True while music or a video is playing. Makes the voice detector a little stricter. */
    @Volatile var isMusicPlaying: () -> Boolean = { false }
    /** The service can hold the microphone back (for example while the camera records). */
    @Volatile var paused: Boolean = false

    private var thread: Thread? = null
    @Volatile private var running = false

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "JarvisLiveMic").also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        running = false
        try { thread?.join(700) } catch (_: Exception) {}
        thread = null
    }

    companion object {
        private const val TAG = "LiveMic"
        const val SAMPLE_RATE = 16000
        private const val FRAME = 320                 // 20 ms
        private const val FRAME_MS = 20L
        private const val PRE_ROLL_FRAMES = 22        // 440 ms of audio before the voice is noticed
        private const val MIN_ABS_THRESHOLD = 230.0   // quietest voice that can ever count (was 420: far or soft speech was never heard)
        private const val START_FRAMES = 4            // 80 ms of voice starts an utterance
        private const val BARGE_FRAMES = 16           // 320 ms of loud voice over Jarvis counts as an interruption
        private const val MIN_VOICED_FRAMES = 10      // 200 ms of real voice, otherwise it was a click
        private const val MAX_UTTERANCE_MS = 22_000L
        private const val PAUSE_PROBE_MS = 260L       // after this much silence the transcript is already requested
        private const val SELF_TAIL_MS = 750L         // speaker ring-down, gaps between streamed sentences and TTS latency

        /** How long the silence must last before the sentence is over: short words get more patience. */
        fun endSilenceMs(utteranceMs: Long): Long = when {
            utteranceMs < 900L -> 640L
            utteranceMs < 2500L -> 470L
            else -> 380L
        }

        fun rms(buf: ShortArray, n: Int): Double {
            if (n <= 0) return 0.0
            var sum = 0.0
            for (i in 0 until n) { val v = buf[i].toDouble(); sum += v * v }
            return sqrt(sum / n)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRecord(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return null
        val size = max(minBuf, SAMPLE_RATE * 2)
        // VOICE_COMMUNICATION first: the phone's own echo canceller then subtracts what the speaker plays (Jarvis's voice AND the
        // song) from the microphone. It does not take audio focus and does not switch the audio mode, so music keeps playing.
        // VOICE_RECOGNITION / MIC are fallbacks for phones that refuse it.
        val sources = intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        for (src in sources) {
            try {
                val r = AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
                if (r.state == AudioRecord.STATE_INITIALIZED) return r
                r.release()
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord source $src failed: ${e.message}")
            }
        }
        return null
    }

    private fun loop() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Exception) {}
        var failures = 0
        while (running) {
            val record = openRecord()
            if (record == null) {
                failures++
                if (failures >= 5) { listener.onFailure("microphone could not be opened"); running = false; break }
                SystemClock.sleep(1200L)
                continue
            }
            try {
                try { AcousticEchoManager.applyAudioEffects(record.audioSessionId) } catch (_: Exception) {}
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    failures++
                    if (failures >= 5) { listener.onFailure("microphone is busy"); running = false }
                    SystemClock.sleep(1200L)
                    continue
                }
                failures = 0
                capture(record)
            } catch (e: Exception) {
                Log.w(TAG, "capture crashed: ${e.message}")
                SystemClock.sleep(600L)
            } finally {
                try { record.stop() } catch (_: Exception) {}
                try { record.release() } catch (_: Exception) {}
                try { AcousticEchoManager.releaseAudioEffects() } catch (_: Exception) {}
            }
        }
    }

    private fun capture(record: AudioRecord) {
        val frame = ShortArray(FRAME)
        val preRoll = ArrayDeque<ShortArray>()
        val utter = ByteArrayOutputStream()

        var noiseFloor = 120.0
        var echoLevel = 0.0            // loudness of Jarvis's own voice as the mic hears it, learned while Jarvis speaks
        var echoFrames = 0
        var wasSelf = false
        var selfTailUntil = 0L
        var musicOn = false
        var lastMusicCheck = 0L

        var inUtterance = false
        var voicedFrames = 0
        var hotRun = 0
        var silenceMs = 0L
        var utterMs = 0L
        var bargeFired = false
        var startedWhileSelf = false
        var bargeHot = 0
        var levelTick = 0
        var shortReads = 0
        var specId = 0L
        var specCounter = 0L

        while (running) {
            val n = record.read(frame, 0, FRAME)
            if (n < 0) { Log.w(TAG, "AudioRecord.read error $n"); return }
            if (n == 0) { if (++shortReads > 50) return; continue }
            shortReads = 0
            if (paused) { preRoll.clear(); if (inUtterance) { inUtterance = false; utter.reset() }; continue }

            val level = rms(frame, n)
            val now = SystemClock.elapsedRealtime()

            if (now - lastMusicCheck > 700L) {
                lastMusicCheck = now
                musicOn = try { isMusicPlaying() } catch (_: Exception) { false }
            }
            val selfNow = try { isSelfSpeaking() } catch (_: Exception) { false }
            if (selfNow) {
                if (!wasSelf) { echoLevel = 0.0; echoFrames = 0 }
                selfTailUntil = now + SELF_TAIL_MS
            }
            wasSelf = selfNow
            val selfActive = selfNow || now < selfTailUntil

            // Adaptive noise floor: falls quickly when the room gets quieter, rises slowly (music, traffic, a fan).
            if (!inUtterance && !selfActive) {
                noiseFloor = if (level < noiseFloor) noiseFloor * 0.90 + level * 0.10
                else noiseFloor + (level - noiseFloor) * 0.004
                if (noiseFloor < 40.0) noiseFloor = 40.0
            }

            // Learn how loud Jarvis's own voice is at the mic: the first half second, then only slow changes.
            if (selfNow) {
                if (echoFrames < 25) {
                    echoLevel = (echoLevel * echoFrames + level) / (echoFrames + 1)
                    echoFrames++
                } else if (level < echoLevel * 1.7) {
                    echoLevel = echoLevel * 0.98 + level * 0.02
                }
            }

            val musicFactor = if (musicOn) 1.2 else 1.0
            val baseThreshold = max(MIN_ABS_THRESHOLD * musicFactor, noiseFloor * 2.6 * musicFactor)
            val threshold = when {
                selfNow -> max(baseThreshold * 1.5, max(echoLevel * 3.0, MIN_ABS_THRESHOLD * 2.2))
                selfActive -> max(baseThreshold * 1.6, echoLevel * 2.0)   // the tail: echo is dying out
                else -> baseThreshold
            }
            val endThreshold = threshold * 0.62
            val isVoice = level > threshold

            levelTick++
            if (levelTick % 3 == 0) {
                try { listener.onLevel((level / 6000.0).coerceIn(0.0, 1.0).toFloat()) } catch (_: Exception) {}
            }

            val copy = frame.copyOf(n)
            if (!inUtterance) {
                preRoll.addLast(copy)
                while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()

                hotRun = if (isVoice) hotRun + 1 else 0
                val needed = if (selfActive) BARGE_FRAMES else START_FRAMES
                if (hotRun >= needed) {
                    inUtterance = true
                    startedWhileSelf = selfActive
                    utter.reset()
                    for (f in preRoll) writeFrame(utter, f, f.size)
                    preRoll.clear()
                    voicedFrames = hotRun
                    silenceMs = 0L
                    utterMs = hotRun * FRAME_MS
                    bargeFired = false
                    bargeHot = hotRun
                    hotRun = 0
                    specId = 0L
                    if (!startedWhileSelf) {
                        try { listener.onSpeechStart() } catch (_: Exception) {}
                    } else {
                        bargeFired = true
                        try { listener.onBargeIn() } catch (_: Exception) {}
                    }
                }
            } else {
                writeFrame(utter, copy, n)
                utterMs += FRAME_MS
                if (isVoice) { voicedFrames++; silenceMs = 0L; specId = 0L }
                else if (level < endThreshold || !selfActive) silenceMs += FRAME_MS
                else silenceMs += FRAME_MS / 2

                // The user began while Jarvis was quiet, then Jarvis started talking: still a barge-in only if it is loud enough.
                if (!bargeFired && selfNow) {
                    bargeHot = if (isVoice) bargeHot + 1 else 0
                    if (bargeHot >= BARGE_FRAMES) {
                        bargeFired = true
                        try { listener.onBargeIn() } catch (_: Exception) {}
                    }
                }

                if (specId == 0L && silenceMs >= PAUSE_PROBE_MS && voicedFrames >= MIN_VOICED_FRAMES && !(startedWhileSelf && !bargeFired)) {
                    specId = ++specCounter
                    try { listener.onPause(normalise(utter.toByteArray()), specId) } catch (_: Exception) {}
                }
                val over = silenceMs >= endSilenceMs(utterMs) || utterMs >= MAX_UTTERANCE_MS
                if (over) {
                    inUtterance = false
                    val bytes = utter.toByteArray()
                    utter.reset()
                    if (voicedFrames >= MIN_VOICED_FRAMES) {
                        // Voice heard only while Jarvis spoke and never loud enough to count as an interruption = echo.
                        val echoOnly = startedWhileSelf && !bargeFired
                        if (!echoOnly) {
                            try { listener.onUtterance(normalise(bytes), utterMs, bargeFired, startedWhileSelf || selfActive, specId) } catch (e: Exception) { Log.w(TAG, "utterance handler failed: ${e.message}") }
                        }
                    }
                    voicedFrames = 0
                    hotRun = 0
                    bargeHot = 0
                    specId = 0L
                }
            }
        }
    }

    /** Quiet or distant speech is amplified (max 8x) to a steady level, so the transcriber and the voiceprint hear it clearly. */
    private fun normalise(pcm: ByteArray): ByteArray {
        val n = pcm.size / 2
        if (n < 160) return pcm
        var sum = 0.0
        val v = ShortArray(n)
        for (i in 0 until n) {
            v[i] = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
            sum += v[i].toDouble() * v[i].toDouble()
        }
        val rmsAll = sqrt(sum / n)
        if (rmsAll < 20.0) return pcm
        val gain = (2800.0 / rmsAll).coerceIn(1.0, 8.0)
        if (gain < 1.1) return pcm
        val out = ByteArray(pcm.size)
        for (i in 0 until n) {
            val x = (v[i] * gain).toInt().coerceIn(-32768, 32767)
            out[2 * i] = (x and 0xFF).toByte()
            out[2 * i + 1] = ((x shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun writeFrame(out: ByteArrayOutputStream, f: ShortArray, n: Int) {
        val b = ByteArray(n * 2)
        var j = 0
        for (i in 0 until n) {
            val v = f[i].toInt()
            b[j++] = (v and 0xFF).toByte()
            b[j++] = ((v shr 8) and 0xFF).toByte()
        }
        out.write(b, 0, b.size)
    }
}
