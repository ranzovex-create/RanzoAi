package com.example.engine

import kotlinx.coroutines.delay

/**
 * Reading and driving the screen with ROOT, without the Accessibility service.
 * `uiautomator dump` gives the same view tree (text, description, id, bounds) that accessibility would,
 * and `input tap / swipe / keyevent` do the touching. On a rooted phone Jarvis therefore never has to ask for
 * the accessibility permission just to scroll, go back, tap a result or press a send button.
 */
object RootUi {

    data class Node(
        val pkg: String,
        val id: String,
        val text: String,
        val desc: String,
        val cls: String,
        val clickable: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width get() = right - left
        val height get() = bottom - top
        val cx get() = (left + right) / 2
        val cy get() = (top + bottom) / 2
        val label get() = (desc + " " + text).trim()
    }

    private const val DUMP_FILE = "/data/local/tmp/max_ui.xml"
    private val NODE_TAG = Regex("<node\\b([^>]*?)/?>")
    private val ATTR = Regex("([\\w:-]+)=\"([^\"]*)\"")
    private val BOUNDS = Regex("\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)]")

    private fun unescape(s: String): String = s
        .replace("&#10;", "\n").replace("&#13;", "\r")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Pure parser, kept separate so it can be unit-tested. */
    fun parse(xml: String): List<Node> {
        val out = ArrayList<Node>()
        for (m in NODE_TAG.findAll(xml)) {
            val attrs = HashMap<String, String>()
            for (a in ATTR.findAll(m.groupValues[1])) attrs[a.groupValues[1]] = unescape(a.groupValues[2])
            val b = BOUNDS.find(attrs["bounds"] ?: "") ?: continue
            out.add(
                Node(
                    pkg = attrs["package"].orEmpty(),
                    id = attrs["resource-id"].orEmpty(),
                    text = attrs["text"].orEmpty(),
                    desc = attrs["content-desc"].orEmpty(),
                    cls = attrs["class"].orEmpty(),
                    clickable = attrs["clickable"] == "true",
                    left = b.groupValues[1].toInt(),
                    top = b.groupValues[2].toInt(),
                    right = b.groupValues[3].toInt(),
                    bottom = b.groupValues[4].toInt()
                )
            )
        }
        return out
    }

    /**
     * The screen as nodes, in milliseconds. The Accessibility service reads the live window tree directly (all windows, no
     * file, no process). `uiautomator dump` through root is only the fallback: it needs 1-3 s, fails on a playing video and can
     * hang; it used to be tried three times with a 60 s limit each, behind a lock every other root command waited on, which is
     * why "what is on the screen" took five or six minutes. The fallback now has its own shell and a 9 s limit, once.
     */
    suspend fun dump(): List<Node> {
        // With the service running, its answer is final: `uiautomator dump` would switch accessibility off while it runs.
        snapshotAccessibility()?.let { return it }
        val res = RootCommandEngine.executeLong("uiautomator dump --compressed $DUMP_FILE >/dev/null 2>&1; cat $DUMP_FILE", 9_000L)
        if (res.stdout.contains("<hierarchy")) return parse(res.stdout)
        return emptyList()
    }

    /** Live window tree from the Accessibility service; null when the service is not running. Switches carry their state as [ON]/[OFF]. */
    fun snapshotAccessibility(): List<Node>? {
        val svc = com.example.service.JarvisAccessibilityService.instance ?: return null
        val out = ArrayList<Node>()
        try {
            val roots = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
            try { svc.windows?.forEach { w -> w.root?.let { roots.add(it) } } } catch (_: Exception) {}
            if (roots.isEmpty()) svc.rootInActiveWindow?.let { roots.add(it) }
            val r = android.graphics.Rect()
            fun walk(n: android.view.accessibility.AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 45 || out.size >= 800) return
                if (n.isVisibleToUser) {
                    n.getBoundsInScreen(r)
                    val state = if (n.isCheckable) (if (n.isChecked) " [ON]" else " [OFF]") else ""
                    out.add(
                        Node(
                            pkg = n.packageName?.toString().orEmpty(),
                            id = n.viewIdResourceName.orEmpty(),
                            text = n.text?.toString().orEmpty(),
                            desc = (n.contentDescription?.toString().orEmpty() + state).trim(),
                            cls = n.className?.toString().orEmpty(),
                            clickable = n.isClickable || n.isCheckable,
                            left = r.left, top = r.top, right = r.right, bottom = r.bottom
                        )
                    )
                }
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            for (root in roots) walk(root, 0)
        } catch (e: Exception) {
            return null
        }
        return out
    }

    /** Screen off or on the lock screen: wake it, and dismiss a lock screen that has no PIN. Harmless when it is already on. */
    suspend fun wakeScreen() {
        RootCommandEngine.execute("input keyevent 224; wm dismiss-keyguard")
        delay(500L)
    }

    suspend fun tap(x: Int, y: Int): Boolean = RootCommandEngine.execute("input tap $x $y").success

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 320): Boolean =
        RootCommandEngine.execute("input swipe $x1 $y1 $x2 $y2 $durationMs").success

    suspend fun key(code: Int): Boolean = RootCommandEngine.execute("input keyevent $code").success

    suspend fun screenSize(): Pair<Int, Int> {
        val out = RootCommandEngine.execute("wm size").stdout
        val m = Regex("(\\d{3,5})x(\\d{3,5})").findAll(out).lastOrNull()
        return if (m != null) Pair(m.groupValues[1].toInt(), m.groupValues[2].toInt()) else Pair(1080, 2400)
    }

    /**
     * One screen action by name. Returns true/false for done/not done, or null when this action is not something
     * root can do on its own (the caller then tries Accessibility).
     */
    suspend fun perform(action: String, params: Map<String, String>, times: Int): Boolean? {
        val a = action.lowercase().replace(" ", "_")
        return when {
            a.contains("scroll") || a.contains("swipe_up") || a.contains("swipe_down") -> {
                val (w, h) = screenSize()
                // "scroll_down" / "swipe_up" = see content further down = the finger moves up.
                val backward = a.contains("scroll_up") || a.contains("swipe_down")
                var ok = true
                repeat(times) {
                    val fromY = if (backward) (h * 0.30).toInt() else (h * 0.72).toInt()
                    val toY = if (backward) (h * 0.72).toInt() else (h * 0.30).toInt()
                    ok = swipe(w / 2, fromY, w / 2, toY) && ok
                    delay(450L)
                }
                ok
            }
            a.contains("swipe_left") || a == "next" -> { val (w, h) = screenSize(); swipe((w * 0.80).toInt(), h / 2, (w * 0.20).toInt(), h / 2) }
            a.contains("swipe_right") || a == "previous" -> { val (w, h) = screenSize(); swipe((w * 0.20).toInt(), h / 2, (w * 0.80).toInt(), h / 2) }
            a.contains("back") -> key(4)
            a.contains("home") -> key(3)
            a.contains("recent") -> key(187)
            a.contains("notification") -> RootCommandEngine.execute("cmd statusbar expand-notifications").success
            a.contains("tap_nth") || a.contains("tap_first") || a.contains("tap_item") || a.contains("click_nth") -> {
                val idx = (params["index"]?.toIntOrNull() ?: 1).coerceAtLeast(1)
                val items = dump().filter { it.clickable && it.width > 120 && it.height > 80 && it.pkg != "com.android.systemui" }
                    .sortedWith(compareBy({ it.top }, { it.left }))
                val n = items.getOrNull(idx - 1) ?: return false
                tap(n.cx, n.cy)
            }
            a.contains("tap") || a.contains("click") -> {
                val wanted = (params["text"] ?: params["target"] ?: "").trim().lowercase()
                if (wanted.isBlank()) return false
                val n = dump().filter { it.label.lowercase().contains(wanted) }.minByOrNull { it.width * it.height } ?: return false
                tap(n.cx, n.cy)
            }
            else -> null
        }
    }
}
