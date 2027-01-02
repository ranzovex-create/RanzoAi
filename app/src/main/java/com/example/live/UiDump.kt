package com.example.live

/** Reads the XML that `uiautomator dump` writes. Used when the accessibility service is not available. */
object UiDump {
    class Entry(val label: String, val id: String, val clickable: Boolean, val input: Boolean, val left: Int, val top: Int, val right: Int, val bottom: Int)
    class Parsed(val pkg: String, val entries: List<Entry>)

    private val nodeTag = Regex("<node\\s[^>]*>")
    private val attr = Regex("([\\w-]+)=\"([^\"]*)\"")
    private val box = Regex("\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)]")

    private fun decode(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&#10;", " ").replace("&#13;", " ").replace("&amp;", "&")

    fun parse(xml: String, maxEntries: Int = 80): Parsed {
        var pkg = ""
        val out = ArrayList<Entry>()
        for (tag in nodeTag.findAll(xml)) {
            val a = attr.findAll(tag.value).associate { it.groupValues[1] to decode(it.groupValues[2]) }
            if (pkg.isEmpty()) pkg = a["package"].orEmpty()
            val b = box.find(a["bounds"].orEmpty())?.groupValues?.drop(1)?.map { it.toInt() } ?: continue
            if (b[2] - b[0] <= 0 || b[3] - b[1] <= 0) continue
            val label = a["text"].orEmpty().ifBlank { a["content-desc"].orEmpty() }.replace('\n', ' ').trim()
            val clickable = a["clickable"] == "true"
            val input = a["class"].orEmpty().endsWith("EditText")
            if (label.isEmpty() && !clickable && !input) continue
            out.add(Entry(label.take(80), a["resource-id"].orEmpty().substringAfterLast('/'), clickable, input, b[0], b[1], b[2], b[3]))
            if (out.size >= maxEntries) break
        }
        return Parsed(pkg, out)
    }
}
