package com.example.live

import android.content.Context
import android.util.Log
import com.example.utils.PreferencesManager
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Listens on the phone only, for one word: the name. Nothing is sent to Gemini before it is heard,
 * so family talk costs no credit and is never uploaded. If the small speech model is missing or fails,
 * [ready] stays false and Jarvis works as before (the on-server check in [Addressing] still protects).
 */
class NameGate(private val context: Context, private val log: (String) -> Unit) {
    @Volatile var ready = false; private set
    private val lock = Any()
    private val queue = java.util.concurrent.ArrayBlockingQueue<ByteArray>(6)
    @Volatile private var hit = false
    private var model: Model? = null
    private var recognizer: Recognizer? = null

    /** Loads the model, or downloads it once. Runs on its own thread. */
    fun start() {
        Thread({
            try {
                val dir = File(context.filesDir, "vosk/model")
                if (!File(dir, "ok").exists() && !download(dir)) { log("Name model not available yet, Jarvis listens without the name check"); return@Thread }
                val m = Model(dir.absolutePath)
                // Only the name (and "anything else") may be recognised: light on battery, and no free text is ever produced.
                recognizer = Recognizer(m, 16000f, "[\"jarvis\", \"[unk]\"]")
                model = m
                ready = true
                // The recogniser has its own thread. If the phone is too slow it simply skips frames; the microphone never waits for it.
                Thread({
                    while (ready) {
                        val f = try { queue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { break } ?: continue
                        if (hearNow(f, f.size)) hit = true
                    }
                }, "name-gate-worker").start()
                log("Name check is on: say \"Jarvis\" anywhere in the sentence")
            } catch (e: Throwable) {
                Log.w("NameGate", "start failed: ${e.message}")
                log("Name check could not start (${e.javaClass.simpleName}); listening without it")
            }
        }, "name-gate").start()
    }

    /** Hands one 100 ms frame to the worker. Never blocks. */
    fun feed(pcm: ByteArray, length: Int) {
        if (!ready) return
        val copy = pcm.copyOf(length)
        if (!queue.offer(copy)) { queue.poll(); queue.offer(copy) }
    }

    /** True once after the name was heard. */
    fun takeHit(): Boolean { val h = hit; hit = false; return h }

    private fun hearNow(pcm: ByteArray, length: Int): Boolean {
        // The native recogniser must not be closed while it is working, or the app would crash.
        synchronized(lock) {
            val r = recognizer ?: return false
            return try {
                val text = if (r.acceptWaveForm(pcm, length)) r.result else r.partialResult
                Addressing.mentionsName(text)
            } catch (e: Throwable) { false }
        }
    }

    fun close() {
        ready = false
        queue.clear()
        synchronized(lock) {
            try { recognizer?.close(); model?.close() } catch (e: Throwable) { Log.w("NameGate", "close: ${e.message}") }
            recognizer = null; model = null
        }
    }

    private fun download(dir: File): Boolean {
        val url = PreferencesManager.getString(context, "gate_model_url", DEFAULT_URL)
        val root = dir.parentFile ?: return false
        root.mkdirs()
        val zip = File(root, "model.zip")
        val unpacked = File(root, "unpacked").apply { deleteRecursively(); mkdirs() }
        return try {
            log("Downloading the small name model once (about 40 MB)")
            URL(url).openConnection().apply { connectTimeout = 15_000; readTimeout = 60_000 }.getInputStream()
                .use { input -> zip.outputStream().use { input.copyTo(it) } }
            ZipInputStream(zip.inputStream().buffered()).use { zin ->
                var e = zin.nextEntry
                while (e != null) {
                    val out = File(unpacked, e.name)
                    // A zip must not write outside its folder.
                    if (!out.canonicalPath.startsWith(unpacked.canonicalPath + File.separator)) throw SecurityException("bad zip entry")
                    if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { zin.copyTo(it) } }
                    e = zin.nextEntry
                }
            }
            val inner = unpacked.listFiles()?.firstOrNull { it.isDirectory } ?: return false
            dir.deleteRecursively()
            if (!inner.renameTo(dir)) return false
            File(dir, "ok").writeText("1")
            true
        } catch (e: Exception) {
            log("Name model download failed: ${e.message}")
            false
        } finally {
            zip.delete(); unpacked.deleteRecursively()
        }
    }

    private companion object {
        // Small Indian-English model; change the "gate_model_url" setting to use another one without a rebuild.
        const val DEFAULT_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
    }
}
