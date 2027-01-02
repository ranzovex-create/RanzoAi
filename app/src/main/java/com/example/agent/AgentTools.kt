package com.example.agent

import android.content.Context
import com.example.brain.MemoryManager
import com.example.engine.AppAutomationEngine
import com.example.engine.AppManager
import com.example.engine.DeviceController
import com.example.engine.FileSystemEngine
import com.example.engine.RootCommandEngine
import com.example.engine.ScreenAgent
import com.example.engine.ScreenReader
import com.example.engine.YouTubeAIEngine
import com.example.utils.ContactResolutionResult
import com.example.utils.ContactResolver

/**
 * The tools of the agent. Each one is a thin, honest wrapper around an engine Jarvis already has; none contains a fixed script.
 * The Guardrail has already approved the call when [run] is reached.
 */
object AgentTools {
    data class Obs(val ok: Boolean, val text: String)

    enum class Risk { READ_ONLY, REVERSIBLE, EXTERNAL, DESTRUCTIVE }

    data class ToolInfo(
        val name: String,
        val category: String,
        val arguments: String,
        val description: String,
        val risk: Risk,
        val mayRequireConfirmation: Boolean
    )

    private class Tool(val name: String, val args: String, val does: String, val run: suspend (AgentLoop.Env, Map<String, String>) -> Obs)

    private fun a(m: Map<String, String>, vararg keys: String): String =
        keys.firstNotNullOfOrNull { m[it]?.trim()?.takeIf { v -> v.isNotEmpty() } } ?: ""

    private fun missing(vararg names: String) = Obs(false, "missing argument: ${names.joinToString(", ")}")

    private val tools: List<Tool> = listOf(
        Tool("files.search", "query, root (optional, default /sdcard)", "Find files or folders by name. Returns paths and sizes.") { _, m ->
            val q = a(m, "query"); if (q.isBlank()) return@Tool missing("query")
            val r = FileSystemEngine.searchFiles(q, a(m, "root").ifBlank { "/sdcard" }, 15)
            if (r.isEmpty()) Obs(true, "no file matches '$q'")
            else Obs(true, r.joinToString("; ") { "${it.path} (${if (it.isDirectory) "folder" else "${it.sizeBytes / 1024} KB"})" })
        },
        Tool("files.move", "from, to", "Move a file or folder.") { _, m ->
            val f = a(m, "from"); val t = a(m, "to"); if (f.isBlank() || t.isBlank()) return@Tool missing("from", "to")
            FileSystemEngine.moveFile(f, t).let { Obs(it.success, it.message) }
        },
        Tool("files.copy", "from, to", "Copy a file or folder.") { _, m ->
            val f = a(m, "from"); val t = a(m, "to"); if (f.isBlank() || t.isBlank()) return@Tool missing("from", "to")
            FileSystemEngine.copyFile(f, t).let { Obs(it.success, it.message) }
        },
        Tool("files.rename", "path, new_name", "Rename a file or folder (new_name is only the name).") { _, m ->
            val p = a(m, "path"); val n = a(m, "new_name"); if (p.isBlank() || n.isBlank()) return@Tool missing("path", "new_name")
            FileSystemEngine.renameFile(p, n).let { Obs(it.success, it.message) }
        },
        Tool("files.delete", "path", "Delete ONE file or folder permanently. The user is asked first.") { _, m ->
            val p = a(m, "path"); if (p.isBlank()) return@Tool missing("path")
            FileSystemEngine.deleteFile(p).let { Obs(it.success, it.message) }
        },
        Tool("gallery.list", "kind (photo|video|screenshot|any, default photo), from (newest|oldest, default newest), skip (default 0), count (default 2)", "Pick photos or videos from the gallery the way the user counts them. The gallery shows the NEWEST first: \"first 2 photos\" = from newest, skip 0, count 2; \"last 2\" = from oldest, count 2; \"middle 2\" = work out skip from the total that is returned. Returns exact file paths, dates and the total. Does not change anything.") { env, m ->
            val kind = com.example.engine.GalleryEngine.kindOf(a(m, "kind"))
            val all = com.example.engine.GalleryEngine.list(env.context, kind)
            if (all.isEmpty()) return@Tool Obs(false, "no ${kind.name.lowercase()} found in the gallery (or the phone did not allow reading it)")
            val picked = com.example.engine.GalleryEngine.pick(all, a(m, "from").ifBlank { "newest" }, a(m, "skip").toIntOrNull() ?: 0, a(m, "count").toIntOrNull() ?: 2)
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
            Obs(true, "total ${all.size}; picked ${picked.size}: " + picked.joinToString(" | ") { "${it.path} (${fmt.format(java.util.Date(it.takenMs))})" } +
                "\nUse files.delete_many with these paths (joined by |) to delete them.")
        },
        Tool("files.delete_many", "paths (full paths separated by |, at most 50)", "Delete several files at once, permanently, with ONE confirmation from the user. Use it for \"delete these photos\".") { env, m ->
            val rawPaths = a(m, "paths")
            if (rawPaths.isBlank()) return@Tool missing("paths")
            val parsed = rawPaths.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            if (parsed.size > 50) return@Tool Obs(false, "too many paths: maximum is 50; nothing was deleted")
            if (parsed.isEmpty()) return@Tool missing("paths")
            if (parsed.distinct().size != parsed.size) return@Tool Obs(false, "duplicate paths found; nothing was deleted")
            val blocked = parsed.firstOrNull { Guardrail.pathVerdict(it, write = true).level == Guardrail.Level.DENY }
            if (blocked != null) return@Tool Obs(false, "protected or invalid path '$blocked'; nothing was deleted")
            val list = parsed
            val failed = ArrayList<String>(); var ok = 0
            for (p in list) { if (FileSystemEngine.deleteFile(p).success) ok++ else failed.add(p) }
            // tell the gallery app the files are gone
            list.filterNot { it in failed }.forEach { RootCommandEngine.execute("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d ${com.example.utils.ShellQuote.q("file://$it")}") }
            Obs(failed.isEmpty(), "deleted $ok of ${list.size}" + if (failed.isNotEmpty()) "; not deleted: " + failed.joinToString(", ") else "")
        },
        Tool("shell.run", "command", "Run a single-line diagnostic root command. Raw mutations, command chaining, interpreters and permission changes are blocked; allowed diagnostics still require confirmation.") { _, m ->
            val c = a(m, "command"); if (c.isBlank()) return@Tool missing("command")
            val r = RootCommandEngine.execute(c)
            Obs(r.success, (r.stdout + (if (r.stderr.isNotBlank()) "\n[stderr] " + r.stderr else "")).trim().take(1500).ifBlank { "(no output)" })
        },
        Tool("device.capabilities", "", "What this phone can really do right now (root, accessibility, permissions, installed apps). Check it before attempting something the phone might not support.") { env, _ ->
            Obs(true, com.example.engine.DeviceCapabilities.report(env.context).text())
        },
        Tool("device.status", "", "Battery, storage, RAM, temperature and CPU of the phone, as measured (unknown values are left out).") { env, _ ->
            Obs(true, DeviceController.getSystemMetrics(env.context).summaryHindi)
        },
        Tool("device.volume", "action (up|down|mute|max|set), level (0-100 for set)", "Adjust media volume using Android audio controls.") { env, m ->
            val action = a(m, "action").lowercase().ifBlank { return@Tool missing("action") }
            val level = a(m, "level").toIntOrNull()
            if (action == "set" && level == null) return@Tool missing("level")
            DeviceController.setVolume(env.context, action, level).let { Obs(it.success, it.message) }
        },
        Tool("device.brightness", "level (0-100)", "Set screen brightness to a percentage.") { _, m ->
            val level = a(m, "level", "percent").toIntOrNull()?.coerceIn(0, 100) ?: return@Tool missing("level")
            DeviceController.setBrightness(level).let { Obs(it.success, it.message) }
        },
        Tool("device.flashlight", "state (on|off|toggle)", "Turn the phone flashlight on, off or toggle it.") { env, m ->
            val state = a(m, "state").lowercase().ifBlank { return@Tool missing("state") }
            val enabled = when (state) { "on" -> true; "off" -> false; "toggle" -> null; else -> return@Tool Obs(false, "state must be on, off or toggle") }
            DeviceController.toggleFlashlight(env.context, enabled).let { Obs(it.success, it.message) }
        },
        Tool("device.wifi", "state (on|off)", "Turn Wi-Fi on or off using the device controller.") { _, m ->
            val enabled = when (a(m, "state").lowercase()) { "on" -> true; "off" -> false; else -> return@Tool Obs(false, "state must be on or off") }
            DeviceController.toggleWiFi(enabled).let { Obs(it.success, it.message) }
        },
        Tool("device.bluetooth", "state (on|off)", "Turn Bluetooth on or off using the device controller.") { _, m ->
            val enabled = when (a(m, "state").lowercase()) { "on" -> true; "off" -> false; else -> return@Tool Obs(false, "state must be on or off") }
            DeviceController.toggleBluetooth(enabled).let { Obs(it.success, it.message) }
        },
        Tool("device.battery_saver", "state (on|off)", "Enable or disable Android battery saver.") { _, m ->
            val enabled = when (a(m, "state").lowercase()) { "on" -> true; "off" -> false; else -> return@Tool Obs(false, "state must be on or off") }
            DeviceController.toggleBatterySaver(enabled).let { Obs(it.success, it.message) }
        },
        Tool("device.screenshot", "", "Capture a screenshot and report the exact saved path.") { _, _ ->
            DeviceController.takeScreenshot().let { Obs(it.success, it.message) }
        },
        Tool("device.record_screen", "seconds (5-60, default 15)", "Start a screen recording for a bounded duration and report the saved path.") { _, m ->
            val seconds = a(m, "seconds").toIntOrNull() ?: 15
            DeviceController.recordScreen(seconds).let { Obs(it.success, it.message) }
        },
        Tool("device.hotspot", "state (on|off)", "Enable or disable the Wi-Fi hotspot.") { _, m ->
            val enabled = when (a(m, "state").lowercase()) { "on" -> true; "off" -> false; else -> return@Tool Obs(false, "state must be on or off") }
            DeviceController.toggleHotspot(enabled).let { Obs(it.success, it.message) }
        },
        Tool("device.auto_rotation", "state (on|off)", "Enable or disable automatic screen rotation.") { _, m ->
            val enabled = when (a(m, "state").lowercase()) { "on" -> true; "off" -> false; else -> return@Tool Obs(false, "state must be on or off") }
            DeviceController.toggleAutoRotation(enabled).let { Obs(it.success, it.message) }
        },
        Tool("call.answer", "", "Answer the currently ringing phone call and verify call state.") { _, _ ->
            DeviceController.answerCall().let { Obs(it.success, it.message) }
        },
        Tool("call.reject", "", "Reject the currently ringing phone call and verify call state.") { _, _ ->
            DeviceController.rejectCall().let { Obs(it.success, it.message) }
        },
        Tool("time.alarm", "hour (0-23), minute (0-59), label (optional)", "Create an alarm using the Android clock app.") { env, m ->
            val hour = a(m, "hour").toIntOrNull()?.takeIf { it in 0..23 } ?: return@Tool missing("hour (0-23)")
            val minute = a(m, "minute").toIntOrNull()?.takeIf { it in 0..59 } ?: return@Tool missing("minute (0-59)")
            val result = com.example.engine.AutomationEngine.setAlarm(env.context, hour, minute, a(m, "label").ifBlank { "Jarvis Alarm" })
            Obs(result.success, result.spokenResponse.removePrefix("FACT:").trim())
        },
        Tool("time.timer", "seconds (1-86400), label (optional)", "Start a countdown timer using the Android clock app.") { env, m ->
            val seconds = a(m, "seconds").toIntOrNull()?.takeIf { it in 1..86_400 } ?: return@Tool missing("seconds (1-86400)")
            val result = com.example.engine.AutomationEngine.setTimer(env.context, seconds, a(m, "label").ifBlank { "Jarvis Timer" })
            Obs(result.success, result.spokenResponse.removePrefix("FACT:").trim())
        },
        Tool("network.status", "", "Read the current network type, local/public IP and gateway where available.") { env, _ ->
            val n = com.example.engine.NetworkController.getNetworkDetails(env.context)
            Obs(true, "network=${if (n.isWifi) "Wi-Fi" else if (n.isCellular) "cellular" else "other/offline"}; local_ip=${n.localIp}; public_ip=${n.publicIp}; gateway=${n.gateway}; interface=${n.interfaceName}; dns=${n.dnsServers.joinToString(",")}")
        },
        Tool("network.wifi_scan", "", "List nearby Wi-Fi networks with measured signal and security metadata; requires Android location/Wi-Fi scan access.") { env, _ ->
            val rows = com.example.engine.NetworkController.scanNearbyWifi(env.context, env.onProgress)
            if (rows.isEmpty()) Obs(false, "no Wi-Fi scan results; check location permission and system Wi-Fi scanning")
            else Obs(true, rows.take(20).joinToString("; ") { "${it.ssid} (${it.signalDbm} dBm, ${it.frequencyMhz} MHz, ${it.capabilities})" })
        },
        Tool("app.find", "name (the app's name in English letters)", "Find an INSTALLED app by its name. Returns the exact label and package, or several candidates. Always use this before app.uninstall.") { env, m ->
            val n = a(m, "name"); if (n.isBlank()) return@Tool missing("name")
            AppManager.describeMatches(env.context, n).let { Obs(it.first, it.second) }
        },
        Tool("app.uninstall", "package (exact, from app.find), label (the app's name, to say it aloud)", "Remove an installed app permanently. The user is asked first, naming the app. Works for user apps and for Jarvis itself.") { env, m ->
            val p = a(m, "package"); if (p.isBlank()) return@Tool missing("package")
            AppManager.uninstall(env.context, p, a(m, "label").ifBlank { p }).let { Obs(it.ok, it.text) }
        },
        Tool("app.install", "name (the app's name as Google Play shows it, English letters)", "Install an app from the Google Play Store: searches, opens the right result, presses Install and checks that the app really appeared. Takes up to a few minutes.") { env, m ->
            val n = a(m, "name"); if (n.isBlank()) return@Tool missing("name")
            AppManager.install(env.context, env.brain, env.apiKey, env.model, n, env.onProgress).let { Obs(it.ok, it.text) }
        },
        Tool("app.open", "app (name or package)", "Open an app.") { env, m ->
            val app = a(m, "app"); if (app.isBlank()) return@Tool missing("app")
            DeviceController.openApp(env.context, app).let { Obs(it.success, it.message) }
        },
        Tool("app.close", "app (name or package)", "Close a user app without uninstalling it.") { env, m ->
            val app = a(m, "app"); if (app.isBlank()) return@Tool missing("app")
            DeviceController.closeApp(app, env.context).let { Obs(it.success, it.message) }
        },
        Tool("media.youtube", "query (only the song or video name)", "Play a song or video on YouTube directly.") { env, m ->
            val q = a(m, "query"); if (q.isBlank()) return@Tool missing("query")
            YouTubeAIEngine.playVideo(env.context, q, env.onProgress).let { Obs(it.success, it.message) }
        },
        Tool("contact.find", "name", "Look up a person in the contacts (handles spelling and Hindi/English names). Returns matches.") { env, m ->
            val n = a(m, "name"); if (n.isBlank()) return@Tool missing("name")
            when (val r = ContactResolver.resolveSmart(env.context, n)) {
                is ContactResolutionResult.SingleMatch -> Obs(true, "one match: ${r.contact.name} (number ends ${r.contact.phoneNumber.takeLast(4)})" +
                    if (r.contact.name.equals(n, true)) ", exact" else ", approximate (searched '$n')")
                is ContactResolutionResult.MultipleMatches -> Obs(true, "several matches: " + r.matches.joinToString("; ") { "${it.name} (ends ${it.phoneNumber.takeLast(4)})" })
                ContactResolutionResult.NoMatch -> Obs(false, "no contact matches '$n'")
            }
        },
        Tool("message.send", "app (whatsapp|telegram|sms|messenger, default whatsapp), contact, text, guessed (true if the contact was an approximate match)", "Send a text message to a contact.") { env, m ->
            val name = a(m, "contact"); val text = a(m, "text", "message")
            if (name.isBlank() || text.isBlank()) return@Tool missing("contact", "text")
            when (val r = ContactResolver.resolveSmart(env.context, name)) {
                is ContactResolutionResult.SingleMatch -> {
                    if (!r.contact.name.equals(name, true) && !m["guessed"].equals("true", true)) {
                        return@Tool Obs(false, "'$name' only approximately matches '${r.contact.name}'. Call again with guessed=true so the user is asked first.")
                    }
                    val res = AppAutomationEngine.automateMessaging(env.context, a(m, "app").ifBlank { "whatsapp" }, r.contact.name, text, r.contact.phoneNumber, env.onProgress)
                    Obs(res.success, res.spokenResponse)
                }
                is ContactResolutionResult.MultipleMatches -> Obs(false, "ambiguous: " + r.matches.joinToString("; ") { it.name } + ". Ask the user which one.")
                ContactResolutionResult.NoMatch -> Obs(false, "no contact matches '$name'. Try another spelling or ask the user.")
            }
        },
        Tool("message.delete", "app, contact, which (words that identify the message, e.g. 'my last message'), ", "Delete one message in a chat, by operating the app's screen. The user is asked first.") { env, m ->
            val c = a(m, "contact"); val which = a(m, "which"); if (c.isBlank() || which.isBlank()) return@Tool missing("contact", "which")
            val app = a(m, "app").ifBlank { "whatsapp" }
            val goal = "Open the $app chat with $c and delete exactly this one message (delete for me, never the whole chat): $which"
            ScreenAgent.run(env.context, env.brain, env.apiKey, env.model, goal, env.onProgress, allowDelete = true).let { Obs(it.success, it.spoken) }
        },
        Tool("screen.read", "question", "Read or look at the current screen and answer a question about it.") { env, m ->
            val q = a(m, "question").ifBlank { "what is on the screen" }
            ScreenReader.answer(env.context, env.brain, env.apiKey, env.model, q, "read", "").let { Obs(it.success, it.spoken) }
        },
        Tool("screen.do", "goal", "Operate the phone screen (tap, type, scroll) until a goal is reached, looking after every step.") { env, m ->
            val g = a(m, "goal"); if (g.isBlank()) return@Tool missing("goal")
            ScreenAgent.run(env.context, env.brain, env.apiKey, env.model, g, env.onProgress).let { Obs(it.success, it.spoken) }
        },
        Tool("screen.guide", "goal", "The user does the task themselves: look at the screen and tell them the one next step, calmly and exactly. Does not touch the screen.") { env, m ->
            val g = a(m, "goal"); if (g.isBlank()) return@Tool missing("goal")
            ScreenAgent.guide(env.context, env.brain, env.apiKey, env.model, g).let { Obs(it.success, it.spoken) }
        },
        Tool("memory.remember", "key, value, kind (short_term|long_term|preference|personal|project|task|automation, default long_term), stated (true when the user said it, false when you only guess)", "Remember something about the user. Duplicates are merged, a newer fact replaces an older one, and a guess never overwrites something the user said.") { env, m ->
            val k = a(m, "key"); val v = a(m, "value"); if (k.isBlank() || v.isBlank()) return@Tool missing("key", "value")
            if (Regex("(?i)(pin|password|पासवर्ड|पिन|otp)").containsMatchIn(k + " " + v)) return@Tool Obs(false, "secrets are never stored")
            val kind = a(m, "kind").lowercase().takeIf { it in com.example.brain.MemoryStore.USER_KINDS } ?: com.example.brain.MemoryStore.LONG_TERM
            val assumed = a(m, "stated").equals("false", true)
            when (com.example.brain.MemoryStore.put(env.context, k, v, kind, assumed)) {
                com.example.brain.MemoryStore.PutResult.NEW -> Obs(true, "remembered")
                com.example.brain.MemoryStore.PutResult.UPDATED -> Obs(true, "updated the older memory")
                com.example.brain.MemoryStore.PutResult.UNCHANGED -> Obs(true, "I already knew that")
                com.example.brain.MemoryStore.PutResult.KEPT_CONFIRMED -> Obs(false, "kept what the user said earlier; a guess does not replace it")
            }
        },
        Tool("memory.recall", "query (words about what to find)", "Find remembered facts related to some words.") { env, m ->
            val q = a(m, "query", "key"); if (q.isBlank()) return@Tool missing("query")
            val r = com.example.brain.MemoryStore.search(env.context, q)
            if (r.isEmpty()) Obs(false, "nothing remembered about '$q'") else Obs(true, com.example.brain.MemoryStore.describe(r))
        },
        Tool("memory.list", "kind (optional: short_term|long_term|preference|personal|project|task|automation|style|device|conversation)", "Show what is remembered about the user, so the user can inspect it.") { env, m ->
            val kind = a(m, "kind").lowercase().takeIf { it in com.example.brain.MemoryStore.USER_KINDS }
            val r = com.example.brain.MemoryStore.list(env.context, kind).take(25)
            Obs(true, com.example.brain.MemoryStore.describe(r))
        },
        Tool("memory.forget", "what (a key or words), or kind=<kind>, or all=true", "Erase memories the user asks to forget.") { env, m ->
            when {
                a(m, "all").equals("true", true) -> Obs(true, "erased ${com.example.brain.MemoryStore.forgetAll(env.context)} memories")
                a(m, "kind").isNotBlank() -> Obs(true, "erased ${com.example.brain.MemoryStore.forgetKind(env.context, a(m, "kind").lowercase())} memories of kind ${a(m, "kind")}")
                a(m, "what").isNotBlank() -> com.example.brain.MemoryStore.forget(env.context, a(m, "what")).let { n -> if (n > 0) Obs(true, "forgot $n memory item(s)") else Obs(false, "found nothing about '${a(m, "what")}'") }
                else -> missing("what | kind | all")
            }
        },
        Tool("wait", "ms (200 to 5000)", "Wait a moment for the screen or an app to settle.") { _, m ->
            kotlinx.coroutines.delay((a(m, "ms").toLongOrNull() ?: 1000L).coerceIn(200L, 5000L)); Obs(true, "waited")
        }
    )

    fun exists(name: String) = tools.any { it.name == name }

    /** Stable capability metadata for Control Center, diagnostics and model prompts. */
    fun catalog(): List<ToolInfo> = tools.map { tool ->
        val name = tool.name
        val risk = when {
            name in setOf("files.delete", "files.delete_many", "files.move", "files.copy", "files.rename",
                "app.uninstall", "message.delete", "memory.forget", "shell.run") -> Risk.DESTRUCTIVE
            name in setOf("message.send", "screen.do", "app.install", "device.record_screen", "device.hotspot") -> Risk.EXTERNAL
            name in setOf("files.search", "gallery.list", "device.capabilities", "device.status",
                "network.status", "network.wifi_scan", "contact.find", "screen.read", "screen.guide",
                "memory.recall", "memory.list") -> Risk.READ_ONLY
            name.startsWith("device.") || name.startsWith("call.") || name.startsWith("time.") ||
                name.startsWith("app.") || name.startsWith("media.") -> Risk.REVERSIBLE
            else -> Risk.REVERSIBLE
        }
        ToolInfo(name, name.substringBefore('.').replaceFirstChar { it.uppercase() }, tool.args,
            tool.does, risk, risk == Risk.EXTERNAL || risk == Risk.DESTRUCTIVE)
    }

    fun describe(): String = catalog().joinToString("\n") {
        "- ${it.name}(${it.arguments}) [${it.risk}${if (it.mayRequireConfirmation) ", confirmation may be required" else ""}]: ${it.description}"
    }

    suspend fun run(env: AgentLoop.Env, call: AgentLoop.Call): Obs =
        tools.firstOrNull { it.name == call.tool }?.run?.invoke(env, call.args) ?: Obs(false, "unknown tool")
}
