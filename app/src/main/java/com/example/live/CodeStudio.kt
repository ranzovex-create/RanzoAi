package com.example.live

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.ai.RateGuard
import com.example.engine.ActivityLauncher
import com.example.engine.RootCommandEngine
import com.example.utils.PreferencesManager
import com.example.utils.ShellQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** What the code terminal on the screen shows. */
object CodeBoard {
    data class Snapshot(val status: String = "", val file: String = "", val text: String = "", val url: String = "", val version: Int = 0,
        val log: List<String> = emptyList(), val live: Boolean = false)
    val state = MutableStateFlow(Snapshot())
    @Synchronized fun show(status: String, file: String = state.value.file, text: String = state.value.text, url: String = state.value.url, live: Boolean = false) {
        state.value = state.value.copy(status = status, file = file, text = text, url = url, live = live, version = state.value.version + 1)
    }

    /** One line of what is happening, errors included. The last five stay on the screen. */
    @Synchronized fun note(line: String) {
        state.value = state.value.copy(log = (state.value.log + line.take(160)).takeLast(5), version = state.value.version + 1)
    }

    @Synchronized fun clear() { state.value = Snapshot(version = state.value.version + 1) }
}

/** Writes web projects with Gemini, keeps them on the phone, serves them locally and opens them in Chrome. */
class CodeStudio(private val context: Context) {

    private val client = OkHttpClient.Builder().readTimeout(160, TimeUnit.SECONDS).callTimeout(170, TimeUnit.SECONDS).build()
    private val home get() = File(context.filesDir, "projects")

    private val rules = """
        You are a senior web developer. Build a complete, polished, mobile-first project that works by opening index.html from a local static server.
        Use only HTML, CSS and JavaScript (no build step, no server code). Inline libraries are not available; CDN links are allowed only when really needed.
        Make it premium: good layout, spacing, colours, motion and empty/error states. Every button and field must work. Use localStorage where data should stay.
        For an existing project, return ONLY the files that change, each one complete. Never shorten a file with comments like "rest unchanged".
        Output nothing but files, each exactly like this:
        === FILE: index.html ===
        ...content...
        === END ===
    """.trimIndent()

    fun list(): String = home.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
        ?.sortedByDescending { it.lastModified() }?.joinToString { it.name }.orEmpty().ifEmpty { "no projects yet" }

    private fun files(dir: File): Map<String, String> = dir.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(dir).path to it.readText() }

    /** Returns (worked, what to tell the model). The code itself never goes into the live conversation: that would cost tokens on every turn. */
    suspend fun build(project: String, request: String, repair: Boolean = true): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (request.isBlank()) return@withContext false to "say what to build or change"
        val name = CodeProject.slug(project.ifBlank { request.take(30) })
        val dir = File(home, name)
        val old = if (dir.isDirectory) files(dir) else emptyMap()
        val existing = old.entries.joinToString("\n") { "=== FILE: ${it.key} ===\n${it.value}=== END ===" }
        if (existing.length > 150_000) return@withContext false to "this project is too large to change in one go"
        val errors = if (LocalServer.folder() == name) LocalServer.errors() else emptyList()   // never another project's errors
        val ask = buildString {
            append("Task: ").append(request)
            if (errors.isNotEmpty()) append("\nThe page reported these script errors, fix them too: ").append(errors.joinToString("; "))
            if (existing.isNotEmpty()) append("\nThe project as it is now:\n").append(existing)
        }
        CodeBoard.clear()
        CodeBoard.note("> build $name")
        CodeBoard.show("Gemini is writing $name…", name, "")
        val reply = generate(ask)
        val changed = reply?.let { CodeProject.parse(it) }.orEmpty()
        if (changed.isEmpty()) {
            CodeBoard.note("ERROR no complete file came back; nothing changed")
            CodeBoard.show("failed")
            return@withContext false to "Gemini returned no complete file (limit reached, offline, or the answer was cut off). Nothing was changed."
        }
        if (old.isNotEmpty()) File(home, ".undo/$name").let { undo -> undo.deleteRecursively(); dir.copyRecursively(undo, true) }
        changed.forEach { (path, text) -> File(dir, path).apply { parentFile?.mkdirs(); writeText(text) } }
        changed.forEach { CodeBoard.note("✓ saved ${it.key} (${it.value.lines().size} lines)") }
        val open = preview(name)
        val (main, code) = changed.entries.first().let { it.key to it.value }
        CodeBoard.show("saved ${changed.size} file(s) · ${open.second}", "$name / $main", code)
        export(name)
        // The page has just loaded: if it reported script errors, fix them once without being asked.
        if (repair && open.first) {
            delay(5000L)
            if (LocalServer.errors().isNotEmpty()) {
                CodeBoard.note("> fixing errors the page reported")
                val fixed = build(name, "Fix the script errors", repair = false)
                return@withContext fixed.first to "project '$name' was built, had script errors, and ${if (fixed.first) "was repaired once. ${fixed.second}" else "could not be repaired"}"
            }
        }
        open.first to "project '$name': ${if (old.isEmpty()) "created" else "updated"} ${changed.keys.joinToString()}. ${open.second}"
    }

    /** Serves the project and opens it in Chrome (or whatever browser there is). */
    suspend fun preview(project: String): Pair<Boolean, String> {
        val name = if (project.isBlank()) home.listFiles()?.filter { !it.name.startsWith(".") }?.maxByOrNull { it.lastModified() }?.name.orEmpty()
        else CodeProject.slug(project)
        val dir = File(home, name)
        if (name.isEmpty() || !dir.isDirectory) return false to "no such project; projects: ${list()}"
        if (!File(dir, "index.html").isFile) return true to "saved; it has no index.html to open in a browser"
        LocalServer.onError = { CodeBoard.note("ERROR $it") }   // script errors appear as the page runs
        val url = LocalServer.serve(dir)
        CodeBoard.show("SERVER ${url.removePrefix("http://")}", url = url)
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            try { ActivityLauncher.start(context, Intent(view).setPackage("com.android.chrome")) } catch (e: Exception) { ActivityLauncher.start(context, view) }
            true to "opened at $url"
        } catch (e: Exception) { false to "saved, served at $url, but no browser opened" }
    }

    suspend fun undo(project: String): Pair<Boolean, String> {
        val name = CodeProject.slug(project)
        val undo = File(home, ".undo/$name")
        if (!undo.isDirectory) return false to "nothing to undo for $name"
        File(home, name).deleteRecursively()
        undo.copyRecursively(File(home, name), true)
        undo.deleteRecursively()
        return preview(name)
    }

    /** A copy the boss can find in the file manager. */
    private suspend fun export(name: String) {
        val to = "/sdcard/Documents/Jarvis/projects"
        RootCommandEngine.execute("mkdir -p $to && cp -r ${ShellQuote.q(File(home, name).absolutePath)} $to/")
    }

    private suspend fun generate(ask: String): String? {
        val key = PreferencesManager.getApiKey(context)
        if (key.isBlank()) return null
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", rules))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", ask)))))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 60000).put("temperature", 0.4))
            .toString()
        // The coding model first; when it is refused or its free limit is used up, the next one. Each model has its own limit.
        val models = mutableListOf("gemini-4-hydrogen", "gemini-3.8-flash", PreferencesManager.getSelectedModel(context), RateGuard.BACKUP)
        while (models.isNotEmpty()) {
            val model = RateGuard.take(models) ?: return null
            models.remove(model)
            val request = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse")
                .header("x-goog-api-key", key).post(body.toRequestBody("application/json".toMediaType())).build()
            CodeBoard.note("> $model")
            val (code, text) = stream(request)
            if (code == 429) RateGuard.refused(model)
            if (code in 200..299 && text.isNotEmpty()) return text
            CodeBoard.note("ERROR $model: ${if (code == 429) "free limit reached" else if (code == 0) "no connection" else "HTTP $code"}")
        }
        return null
    }

    /** Reads the answer as it is written and shows it on the terminal. Cancellable, so "stop" ends it at once. */
    private suspend fun stream(request: Request): Pair<Int, String> = suspendCancellableCoroutine { waiting ->
        val call = client.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (waiting.isActive) waiting.resume(0 to "") }
            override fun onResponse(call: Call, response: Response) {
                val all = StringBuilder()
                var shownAt = 0L
                val code = try {
                    response.use { r ->
                        if (r.code in 200..299) r.body?.charStream()?.buffered()?.forEachLine { line ->
                            if (!waiting.isActive || !line.startsWith("data:")) return@forEachLine
                            val parts = JSONObject(line.substring(5)).optJSONArray("candidates")?.optJSONObject(0)
                                ?.optJSONObject("content")?.optJSONArray("parts") ?: return@forEachLine
                            for (i in 0 until parts.length()) parts.optJSONObject(i)?.takeIf { !it.optBoolean("thought") }?.let { all.append(it.optString("text")) }
                            val now = System.currentTimeMillis()
                            if (now - shownAt > 250L && all.isNotEmpty()) {
                                shownAt = now
                                val file = all.substring(0).substringAfterLast("=== FILE:", "").substringBefore("===").trim()
                                CodeBoard.show("writing… ${all.count { it == '\n' }} lines", file.ifEmpty { CodeBoard.state.value.file }, all.takeLast(4000).toString(), live = true)
                            }
                        }
                        r.code
                    }
                } catch (e: Exception) { 0 }   // cut off, cancelled, or not readable
                if (waiting.isActive) waiting.resume(code to all.toString())
            }
        })
    }
}
