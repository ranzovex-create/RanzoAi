package com.example.live

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.engine.AccessibilityBootstrap
import kotlinx.coroutines.delay
import com.example.engine.RootCommandEngine
import com.example.utils.ShellQuote
import com.example.service.JarvisAccessibilityService

/** Instant eyes and hands: reads the accessibility tree directly, with no extra model call. */
class LiveScreen(private val context: Context) {
    private class Item(val node: AccessibilityNodeInfo?, val label: String, val id: String, val clickable: Boolean, val input: Boolean, val bounds: Rect)
    @Volatile private var items: List<Item> = emptyList()
    @Volatile private var scannedAt = 0L
    @Volatile private var pkg = ""

    private fun service() = JarvisAccessibilityService.instance

    /** The screen as it is right now, rotation included. */
    private fun metrics(): DisplayMetrics {
        val dm = DisplayMetrics()
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm
    }

    /** Every window the user can see (app, dialog, open shade), the active one first. The keyboard and overlays are left out. */
    private fun roots(svc: JarvisAccessibilityService): List<AccessibilityNodeInfo> {
        val windows = runCatching { svc.windows }.getOrNull().orEmpty()
            .filter { it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            // The status and navigation bars only matter when they are what the user is in.
            .filter { it.isActive || it.isFocused || it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.root?.packageName != "com.android.systemui" }
            .sortedByDescending { (if (it.isActive) 2 else 0) + (if (it.type == AccessibilityWindowInfo.TYPE_APPLICATION) 1 else 0) }
        return windows.mapNotNull { it.root }.ifEmpty { listOfNotNull(svc.rootInActiveWindow) }
    }

    @Synchronized fun scan(): Boolean {
        val svc = service() ?: return false
        val roots = roots(svc)
        if (roots.isEmpty()) return false
        val found = ArrayList<Item>()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || found.size >= 120 || !n.isVisibleToUser) return
            val words = (n.text ?: n.contentDescription)?.toString().orEmpty().replace('\n', ' ').trim()
            val label = if (n.isCheckable) "$words ${if (n.isChecked) "[ON]" else "[OFF]"}".trim() else words
            val id = n.viewIdResourceName?.substringAfterLast('/').orEmpty()
            if (label.isNotEmpty() || n.isClickable || n.isEditable) found.add(Item(n, label.take(120), id, n.isClickable || n.isCheckable, n.isEditable, Rect().also { n.getBoundsInScreen(it) }))
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        roots.forEach { walk(it, 0) }
        items = found
        pkg = roots.first().packageName?.toString().orEmpty()
        scannedAt = SystemClock.elapsedRealtime()
        return found.isNotEmpty()
    }

    /** Fallback when accessibility gives nothing: a root dump of the screen. Slower (about a second) but needs no service. */
    suspend fun scanRoot(): Boolean {
        val r = RootCommandEngine.execute("uiautomator dump --compressed /data/local/tmp/jarvis_ui.xml >/dev/null 2>&1; cat /data/local/tmp/jarvis_ui.xml")
        if (!r.success || !r.stdout.contains("<node")) return false
        val parsed = UiDump.parse(r.stdout)
        synchronized(this) {
            items = parsed.entries.map { Item(null, it.label, it.id, it.clickable, it.input, Rect(it.left, it.top, it.right, it.bottom)) }
            pkg = parsed.pkg
            scannedAt = SystemClock.elapsedRealtime()
        }
        return true
    }

    /**
     * Accessibility reads in milliseconds. A root dump takes seconds and, while it runs, Android switches accessibility services off,
     * so it is used only when the service cannot be started at all. A tree that is empty for a moment is simply read again.
     */
    suspend fun refresh(): Boolean {
        if (service() == null) AccessibilityBootstrap.ensure(context)
        if (service() == null) return scanRoot()
        repeat(8) {
            if (scan()) return true
            delay(150L)
        }
        return false
    }

    /** Waits until the screen has stopped changing after a step, instead of a fixed pause. At most [maxMs]. */
    suspend fun settle(maxMs: Long = 2500L) {
        delay(250L)
        if (service() == null) { delay(500L); return }
        val end = SystemClock.elapsedRealtime() + maxMs
        var last = ""
        while (SystemClock.elapsedRealtime() < end) {
            val now = if (scan()) items.joinToString("|") { it.label + it.bounds.top } else ""
            if (now.isNotEmpty() && now == last) return
            last = now
            delay(200L)
        }
    }

    suspend fun foregroundPackage(): String { refresh(); return pkg }

    suspend fun elements(max: Int = 80): String {
        if (!refresh()) return "no readable text on this screen right now (a video, a game, a secured or locked screen). Use screen_look to see it as a picture."
        val d = metrics()
        val shown = items.take(max)
        return "app: $pkg (${if (d.widthPixels > d.heightPixels) "landscape" else "portrait"})\n" + shown.mapIndexed { i, it ->
            "$i. ${it.label.ifBlank { it.id.ifBlank { "unlabelled" } }.take(70)}${if (it.input) " [input]" else if (it.clickable) " [button]" else ""}"
        }.joinToString("\n") + if (items.size > max) "\n(${items.size - max} more)" else ""
    }

    /** First element whose words match, newest scan. -1 when none. */
    fun findIndexBy(test: (label: String, clickable: Boolean, input: Boolean) -> Boolean): Int =
        items.indexOfFirst { test(it.label, it.clickable, it.input) }

    fun findIndex(regex: Regex): Int = findIndexBy { label, clickable, _ -> clickable && regex.containsMatchIn(label) }

    /** Words that describe what a tap on [index] would do, including the buttons inside it. Null when the screen changed. */
    @Synchronized fun describe(index: Int): String? {
        val item = items.getOrNull(index) ?: return null
        val node = item.node
        if (node != null && !node.refresh()) return null
        val words = StringBuilder("${item.label} ${item.id}")
        fun inner(n: AccessibilityNodeInfo, depth: Int) {
            words.append(' ').append(n.text ?: "").append(' ').append(n.contentDescription ?: "")
                .append(' ').append(n.viewIdResourceName?.substringAfterLast('/') ?: "")
            if (depth < 3) for (i in 0 until n.childCount) n.getChild(i)?.let { inner(it, depth + 1) }
        }
        if (node != null) inner(node, 0)
        return words.toString().trim()
    }

    suspend fun tap(index: Int): Boolean {
        var item = synchronized(this) { items.getOrNull(index) } ?: return false
        // After a turn of the phone or a few seconds, the old numbers may point at something else: find the same element again.
        if (SystemClock.elapsedRealtime() - scannedAt > 2500L || item.node?.refresh() == false) {
            val wanted = item
            if (!refresh()) return false
            // Lists repeat the same words ("Play", "Open"): take the one nearest to where it was.
            item = items.filter { it.label == wanted.label && it.id == wanted.id }
                .minByOrNull { Math.abs(it.bounds.centerY() - wanted.bounds.centerY()) + Math.abs(it.bounds.centerX() - wanted.bounds.centerX()) } ?: return false
        }
        var n: AccessibilityNodeInfo? = item.node
        while (n != null && !n.isClickable) n = n.parent
        if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        // No service, or the click was refused: touch the middle of the element with root.
        val r = item.bounds
        return !r.isEmpty && RootCommandEngine.execute("input tap ${r.centerX()} ${r.centerY()}").success
    }

    /** The words of the smallest element under a point given as parts of the screen (0..1). Empty when unknown. */
    suspend fun wordsAt(fx: Double, fy: Double): String {
        if (!refresh()) return ""
        val d = metrics()
        val x = (fx * d.widthPixels).toInt(); val y = (fy * d.heightPixels).toInt()
        val hit = items.filter { it.bounds.contains(x, y) }.minByOrNull { it.bounds.width().toLong() * it.bounds.height() }
        return if (hit == null) "" else "${hit.label} ${hit.id}"
    }

    suspend fun point(fx: Double, fy: Double, action: String): Boolean {
        val d = metrics()
        val x = (fx * d.widthPixels).toInt().coerceIn(0, d.widthPixels - 1)
        val y = (fy * d.heightPixels).toInt().coerceIn(0, d.heightPixels - 1)
        val command = when (action) {
            "long_press" -> "input swipe $x $y $x $y 800"
            "double_tap" -> "input tap $x $y && input tap $x $y"
            else -> "input tap $x $y"
        }
        return RootCommandEngine.execute(command).success
    }

    suspend fun move(direction: String): Boolean {
        val svc = service()
        val d = metrics()
        val w = d.widthPixels; val h = d.heightPixels
        val cx = w / 2; val cy = h / 2
        return when (direction.lowercase()) {
            // Root presses the key when accessibility is not connected or refuses.
            "back" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true || RootCommandEngine.execute("input keyevent 4").success
            "home" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true || RootCommandEngine.execute("input keyevent 3").success
            "recents" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) == true || RootCommandEngine.execute("input keyevent 187").success
            "down" -> RootCommandEngine.execute("input swipe $cx ${h * 3 / 4} $cx ${h / 4} 200").success
            "up" -> RootCommandEngine.execute("input swipe $cx ${h / 4} $cx ${h * 3 / 4} 200").success
            "left" -> RootCommandEngine.execute("input swipe ${w * 9 / 10} $cy ${w / 10} $cy 200").success
            "right" -> RootCommandEngine.execute("input swipe ${w / 10} $cy ${w * 9 / 10} $cy 200").success
            // The keyboard's search/send key, after text_type.
            "enter" -> pressEnter()
            else -> false
        }
    }

    private suspend fun pressEnter(): Boolean {
        val box = service()?.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (box != null && android.os.Build.VERSION.SDK_INT >= 30 && box.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
        return RootCommandEngine.execute("input keyevent 66").success
    }

    /** Accessibility first. Without it, root can type plain English letters and digits only. */
    suspend fun type(text: String): String {
        val svc = service()
        val root = svc?.rootInActiveWindow
        val box = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: root?.let { svc.findInputField(it) }
        if (box != null) {
            val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            if (box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return ""
        }
        if (!text.all { it.code in 32..126 }) return "no text box could be filled by accessibility, and root can only type English letters and digits"
        val ok = RootCommandEngine.execute("input text ${ShellQuote.q(text.replace(" ", "%s"))}").success
        return if (ok) "" else "typing failed"
    }
}
