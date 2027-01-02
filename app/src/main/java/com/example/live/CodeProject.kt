package com.example.live

/** The text format generated projects arrive in, and the rules for their names. Pure Kotlin. */
object CodeProject {
    private val block = Regex("(?s)=== FILE: ([^\\n=]+?) ===\\r?\\n(.*?)\\r?\\n?=== END ===")
    private val types = setOf("html", "css", "js", "json", "svg", "txt", "md", "csv", "py", "kt", "java", "sh", "xml", "sql", "ts")

    fun slug(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "project" }

    /** A relative path inside the project, or null: nothing absolute, hidden, or climbing out. */
    fun safePath(path: String): String? {
        val p = path.trim()
        if (p.length !in 1..100 || !p.matches(Regex("[A-Za-z0-9_./-]+"))) return null
        if (p.split('/').any { it.isEmpty() || it.startsWith(".") }) return null
        return if (p.substringAfterLast('.', "").lowercase() in types) p else null
    }

    /** Only complete files count: a reply cut off in the middle must not overwrite a good file with half of one. */
    fun parse(reply: String): Map<String, String> =
        block.findAll(reply).mapNotNull { m -> safePath(m.groupValues[1])?.let { it to m.groupValues[2] + "\n" } }.toMap()
}
