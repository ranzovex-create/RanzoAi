package com.example.agent

/**
 * The one place that decides whether an agent action may run: ALLOW, ask the user first (CONFIRM), or refuse (DENY).
 * Every tool call of the agent passes through here BEFORE it runs, so safety does not depend on what the model feels like doing.
 * Pure Kotlin on purpose: it is unit-tested without a phone.
 */
object Guardrail {
    enum class Level { ALLOW, CONFIRM, DENY }
    data class Verdict(val level: Level, val reason: String = "")

    /** Parts of the phone that must never be written, moved or deleted by an agent. */
    private val SYSTEM_PREFIXES = listOf(
        "/system", "/vendor", "/product", "/apex", "/boot", "/proc", "/sys", "/dev", "/oem", "/efs", "/persist", "/metadata",
        "/data/adb", "/data/system", "/data/misc", "/data/data", "/data/user", "/data/vendor", "/mnt/vendor"
    )

    /** Whole storage roots: never touched as a whole, only files and folders inside them. */
    private val STORAGE_ROOTS = setOf("", "/", "/sdcard", "/storage", "/storage/emulated", "/storage/emulated/0", "/data", "/mnt", "/mnt/sdcard")

    private val UNSAFE_RAW_SHELL = Regex(
        "(?i)(^|\\s)(rm|rmdir|mv|cp|dd|mkfs(\\.\\w+)?|wipe|fastboot|flash|chmod|chown|chcon|kill|killall|pkill|reboot|poweroff|shutdown|mount|umount|setprop|setenforce|resetprop|truncate|tee|magisk|su|sh|bash|python|perl|node)(\\s|$)|" +
            "(^|\\s)pm\\s+(install|uninstall|disable|disable-user|clear|hide|grant|revoke|enable|suspend)(\\s|$)|" +
            "(^|\\s)cmd(\\s|$)|(^|\\s)settings\\s+(put|delete)(\\s|$)|" +
            "(^|\\s)svc\\s+(power|wifi|data|bluetooth)(\\s|$)|(^|\\s)input(\\s|$)|" +
            "(^|\\s)wm\\s+dismiss-keyguard(\\s|$)|>"
    )

    fun normalize(path: String): String {
        val parts = path.trim().split('/').filter { it.isNotEmpty() && it != "." }
        return "/" + parts.joinToString("/")
    }

    fun pathVerdict(path: String, write: Boolean): Verdict {
        val raw = path.trim()
        if (raw.isBlank()) return Verdict(Level.DENY, "empty path")
        if (raw.contains('\u0000') || raw.contains('\n')) return Verdict(Level.DENY, "bad characters in path")
        if (raw.split('/').any { it == ".." }) return Verdict(Level.DENY, "path goes up with '..'")
        val n = normalize(raw).lowercase()
        if (n in STORAGE_ROOTS) return Verdict(Level.DENY, "that is a whole storage root, name a file or folder inside it")
        if (SYSTEM_PREFIXES.any { n == it || n.startsWith("$it/") }) {
            return if (write) Verdict(Level.DENY, "system or app-private area") else Verdict(Level.ALLOW)
        }
        return Verdict(Level.ALLOW)
    }

    /**
     * Raw shell is a privileged escape hatch, not a normal automation API.
     * Reject command separators / expansions so one approved line cannot hide a second command.
     * Even a read-only-looking command requires confirmation because shell aliases, wrappers and
     * device-specific binaries cannot be reliably classified by a regex.
     */
    fun shellVerdict(command: String, blocked: (String) -> Boolean): Verdict {
        val c = command.trim()
        if (c.isBlank()) return Verdict(Level.DENY, "empty command")
        if (c.length > 2_048) return Verdict(Level.DENY, "command is too long")
        if (c.any { it == '\u0000' || it == '\n' || it == '\r' }) {
            return Verdict(Level.DENY, "multi-line or null-byte shell input is not allowed")
        }
        if (blocked(c)) return Verdict(Level.DENY, "command is on the permanent block list")
        if (UNSAFE_RAW_SHELL.containsMatchIn(c)) return Verdict(Level.DENY, "this change must use a dedicated guarded device tool, not raw shell")
        if (Regex("[;&|<>`]|\\$\\(").containsMatchIn(c)) {
            return Verdict(Level.DENY, "shell chaining, redirection and command substitution are not allowed")
        }
        // v24 fix (H-2): substring regexes alone are bypassable (path-qualified binaries, find -delete, sed -i, curl -o ...).
        // Raw shell is now an ALLOWLIST of read-only diagnostic programs, matched on the exact first word.
        if (c.any { it == '$' || it == '\\' }) return Verdict(Level.DENY, "variable expansion and escapes are not allowed in raw shell")
        val tokens = c.split(Regex("\\s+"))
        val bin = tokens[0]
        if (bin.contains('/')) return Verdict(Level.DENY, "call the program by name, not by path")
        if (bin !in READ_ONLY_SHELL) return Verdict(Level.DENY, "'$bin' is not an allowed read-only diagnostic; use a dedicated guarded device tool")
        if (bin == "pm" && tokens.getOrNull(1) !in setOf("list", "path")) return Verdict(Level.DENY, "only 'pm list' and 'pm path' are allowed")
        if (bin == "ip" && tokens.drop(1).any { it in setOf("add", "del", "delete", "flush", "set", "replace", "change", "append") }) {
            return Verdict(Level.DENY, "ip may only be used to show information")
        }
        if (bin == "logcat" && tokens.none { it == "-d" }) return Verdict(Level.DENY, "logcat must use -d so it ends")
        val lower = c.lowercase()
        if (PRIVATE_DATA_PREFIXES.any { lower.contains(it) }) return Verdict(Level.DENY, "other apps' private data and system databases are off limits")
        return Verdict(Level.CONFIRM, "raw root shell access always requires explicit confirmation")
    }

    /** Read-only diagnostics that raw shell may run (after confirmation). Everything else must use a dedicated tool. */
    private val READ_ONLY_SHELL = setOf(
        "ls", "cat", "id", "whoami", "uname", "uptime", "date", "df", "du", "ps", "free", "getprop", "getenforce",
        "dumpsys", "pm", "ip", "ifconfig", "netstat", "ping", "stat", "wc", "head", "tail", "grep", "logcat", "echo"
    )
    private val PRIVATE_DATA_PREFIXES = listOf("/data/data", "/data/user", "/data/system", "/data/misc", "/data/adb", "/efs", "/persist")

    fun check(tool: String, args: Map<String, String>, blocked: (String) -> Boolean): Verdict {
        fun p(vararg keys: String) = keys.firstNotNullOfOrNull { args[it]?.takeIf { v -> v.isNotBlank() } } ?: ""
        return when (tool) {
            "files.delete" -> {
                val v = pathVerdict(p("path"), write = true)
                if (v.level == Level.DENY) v else Verdict(Level.CONFIRM, "deleting is permanent")
            }
            "files.delete_many" -> {
                val paths = p("paths").split('|').map { it.trim() }.filter { it.isNotEmpty() }
                when {
                    paths.isEmpty() -> Verdict(Level.DENY, "no paths given")
                    paths.size > 50 -> Verdict(Level.DENY, "at most 50 paths can be deleted in one action")
                    paths.distinct().size != paths.size -> Verdict(Level.DENY, "duplicate paths are not allowed")
                    else -> paths.map { pathVerdict(it, write = true) }
                        .firstOrNull { it.level == Level.DENY }
                        ?: Verdict(Level.CONFIRM, "deleting ${paths.size} file(s) is permanent")
                }
            }
            "files.move", "files.rename", "files.copy" -> {
                val from = p("from", "path")
                val to = p("to", "new_name")
                val source = pathVerdict(from, write = true)
                if (source.level == Level.DENY) return source
                if (tool != "files.rename") {
                    val destination = pathVerdict(to, write = true)
                    if (destination.level == Level.DENY) return destination
                }
                when (tool) {
                    "files.move" -> Verdict(Level.CONFIRM, "moving a file or folder changes its location")
                    "files.rename" -> Verdict(Level.CONFIRM, "renaming a file or folder changes its name")
                    else -> Verdict(Level.CONFIRM, "copying creates a new file or folder")
                }
            }
            "shell.run" -> shellVerdict(p("command"), blocked)
            "memory.forget" ->
                if (args["all"].equals("true", true) || p("kind").isNotBlank()) Verdict(Level.CONFIRM, "erasing many memories cannot be undone") else Verdict(Level.ALLOW)
            "app.uninstall" ->
                if (p("package").isBlank()) Verdict(Level.DENY, "no package given; find the app first")
                else Verdict(Level.CONFIRM, "removing an app deletes it and its data permanently")
            "message.delete" -> Verdict(Level.CONFIRM, "deleting a message cannot be undone")
            "message.send" -> {
                if (p("contact").isBlank() || p("text", "message").isBlank()) Verdict(Level.DENY, "recipient and message text are required")
                else Verdict(Level.CONFIRM, if (args["guessed"].equals("true", true)) "the contact match is approximate; verify recipient and message" else "sending a message is an external action")
            }
            "app.install" ->
                if (p("name").isBlank()) Verdict(Level.DENY, "app name is required") else Verdict(Level.CONFIRM, "installing an app changes the phone")
            "screen.do" ->
                if (p("goal").isBlank()) Verdict(Level.DENY, "screen task goal is required") else Verdict(Level.CONFIRM, "screen automation may submit, post, send or change information")
            "device.record_screen" -> Verdict(Level.CONFIRM, "screen recording may capture private information")
            "device.hotspot" -> Verdict(Level.CONFIRM, "enabling a hotspot shares this phone's network connection")
            else -> Verdict(Level.ALLOW)
        }
    }
}
