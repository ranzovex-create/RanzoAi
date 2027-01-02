package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.util.Log
import com.example.ai.GeminiBrain
import com.example.utils.ShellQuote
import kotlinx.coroutines.delay

/**
 * Installing and removing apps for real.
 *
 * Before: "install X" only opened the Play Store and "delete X" only opened the app, and Jarvis said so. Now:
 *  - install: Play Store search for the name, then ScreenAgent (looking at the screen after every step) opens the right result and presses Install;
 *    success is reported only when the new app really shows up in the phone's app list.
 *  - uninstall: the app is found by name (fuzzy, Hindi/English spelling is Gemini's job), the user confirms the exact app (agent guard), and root
 *    removes it. The user's own apps only; system apps and the root manager are refused. Jarvis can also remove itself (after it said goodbye).
 */
object AppManager {

    private const val TAG = "AppManager"

    data class AppInfo(val label: String, val pkg: String, val system: Boolean)
    data class Scored(val app: AppInfo, val score: Int)

    /** Packages that must never be removed by voice, whatever the user says. */
    private val PROTECTED = setOf(
        "android", "com.android.systemui", "com.android.settings", "com.android.phone", "com.android.vending",
        "com.google.android.gms", "com.topjohnwu.magisk", "io.github.vvb2060.magisk", "me.weishu.kernelsu",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.providers.contacts"
    )

    fun isProtected(pkg: String) = pkg in PROTECTED

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Pure and unit-tested: best matches first. 100 = same name, lower = partial. Empty when nothing is close. */
    fun rank(query: String, apps: List<AppInfo>): List<Scored> {
        val q = norm(query)
        if (q.isBlank()) return emptyList()
        val qTokens = q.split(" ")
        val out = ArrayList<Scored>()
        for (a in apps) {
            val l = norm(a.label)
            val pkgTail = a.pkg.lowercase()
            val lTokens = l.split(" ").filter { it.isNotBlank() }
            val score = when {
                l == q -> 100
                l.replace(" ", "") == q.replace(" ", "") -> 98
                qTokens.all { it in lTokens } -> 80 - (lTokens.size - qTokens.size).coerceAtLeast(0) * 5
                l.contains(q) -> 70
                q.contains(l) && l.length >= 3 -> 60
                qTokens.all { t -> t.length >= 3 && pkgTail.contains(t) } -> 50
                else -> 0
            }
            if (score > 0) out.add(Scored(a, score))
        }
        return out.sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.app.label.length })
    }

    /** One clear winner: top score at least 90, or far ahead of the second. */
    fun clearWinner(r: List<Scored>): Scored? {
        val top = r.firstOrNull() ?: return null
        val second = r.getOrNull(1)
        return if (top.score >= 90 && (second == null || second.score < 90) || (second != null && top.score - second.score >= 25) || (second == null && top.score >= 60)) top else null
    }

    @Suppress("DEPRECATION")
    fun installed(context: Context): List<AppInfo> {
        val pm = context.packageManager
        return try {
            pm.getInstalledApplications(0).map {
                AppInfo(pm.getApplicationLabel(it).toString(), it.packageName, (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
            }
        } catch (e: Exception) { Log.w(TAG, "app list failed: ${e.message}"); emptyList() }
    }

    /** Text for the agent: who matches the spoken name. */
    fun describeMatches(context: Context, name: String): Pair<Boolean, String> {
        val me = context.packageName
        val ranked = rank(name, installed(context))
        if (ranked.isEmpty()) return false to "no installed app is called '$name'"
        val win = clearWinner(ranked)
        fun line(s: Scored) = "${s.app.label} [package ${s.app.pkg}${if (s.app.system) ", SYSTEM app" else ""}${if (s.app.pkg == me) ", this is Jarvis itself" else ""}]"
        return if (win != null) true to "one clear match: ${line(win)}"
        else true to "several matches, ask the user which one: " + ranked.take(5).joinToString("; ") { line(it) }
    }

    data class Outcome(val ok: Boolean, val text: String)

    suspend fun uninstall(context: Context, pkg: String, label: String): Outcome {
        val p = pkg.trim()
        if (!Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+|android").matches(p)) return Outcome(false, "'$p' is not a package name; use app.find first")
        if (isProtected(p)) return Outcome(false, "$label is a protected system component; I do not remove it")
        val info = installed(context).firstOrNull { it.pkg == p } ?: return Outcome(false, "$p is not installed (anymore)")
        val self = p == context.packageName
        if (info.system && !self) return Outcome(false, "${info.label} is a system app; I only remove apps the user installed")

        if (!RootCommandEngine.isRootAvailable()) {
            return try {
                ActivityLauncher.start(context, Intent(Intent.ACTION_DELETE, Uri.parse("package:$p")))
                Outcome(false, "No root: I opened Android's own remove dialog for ${info.label}; the user must press OK. Not removed yet.")
            } catch (e: Exception) { Outcome(false, "could not start the removal: ${e.message}") }
        }
        if (self) {
            // The removal kills this process, so it is scheduled a few seconds ahead; the goodbye can still be spoken.
            val r = RootCommandEngine.execute("nohup sh -c 'sleep 12; pm uninstall ${ShellQuote.q(p)}' >/dev/null 2>&1 &")
            return if (r.success) Outcome(true, "Jarvis will remove itself in about 12 seconds. Say goodbye now.") else Outcome(false, "could not schedule the removal: ${r.stderr}")
        }
        val res = RootCommandEngine.executeLong("pm uninstall ${ShellQuote.q(p)}", 60_000L)
        val gone = installed(context).none { it.pkg == p }
        return if (gone) Outcome(true, "${info.label} is removed (checked: it is no longer in the app list)")
        else Outcome(false, "${info.label} is still installed. pm said: ${(res.stdout + " " + res.stderr).trim().take(160)}")
    }

    /**
     * Play Store install, driven by looking at the screen. Returns what really happened.
     * [name] is the app's name as Google Play shows it (the agent writes it in English letters).
     */
    suspend fun install(
        context: Context, brain: GeminiBrain, apiKey: String, model: String, name: String, onProgress: (String) -> Unit
    ): Outcome {
        val q = name.trim()
        if (q.isBlank()) return Outcome(false, "missing app name")
        val before = installed(context).map { it.pkg }.toSet()
        onProgress("Play Store पर '$q' खोज रहा हूँ...")
        try {
            ActivityLauncher.start(context, Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=${Uri.encode(q)}&c=apps")).setPackage("com.android.vending"))
        } catch (e: Exception) {
            return Outcome(false, "Play Store could not be opened (${e.message}); it may not be installed on this phone")
        }
        delay(1500L)
        val goal = "Google Play Store is showing search results for the app \"$q\". Open the result that is really the app \"$q\" (the official one; never an ad or a " +
            "'Sponsored' card, never a different app) and press its Install button (the green button; if it only says Open or Play, the app is already installed: say so). " +
            "If the app costs money, or asks to sign in or to pay, do not continue: answer ask. Stop with done as soon as the screen shows it is downloading or installing."
        val screen = ScreenAgent.run(context, brain, apiKey, model, goal, onProgress)
        if (!screen.success) return Outcome(false, "Play Store: ${screen.spoken}")

        // The download takes its time: wait until a new app really appears.
        onProgress("डाउनलोड और इंस्टॉल का इंतज़ार कर रहा हूँ...")
        val end = System.currentTimeMillis() + 150_000L
        while (System.currentTimeMillis() < end) {
            val now = installed(context)
            val added = now.filter { it.pkg !in before }
            if (added.isNotEmpty()) {
                val best = rank(q, added).firstOrNull()?.app ?: added.first()
                return Outcome(true, "${best.label} is installed now (checked: it appears in the app list)")
            }
            delay(3000L)
        }
        // Not new: maybe it was installed already (Play showed Open).
        val existing = rank(q, installed(context)).firstOrNull()
        return if (existing != null && existing.score >= 80) Outcome(true, "${existing.app.label} is already installed on this phone")
        else Outcome(false, "I pressed Install in the Play Store but the app did not appear within 2.5 minutes (slow download or a Play Store prompt). Screen agent said: ${screen.spoken}")
    }
}
