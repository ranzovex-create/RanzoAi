package com.example.security

/**
 * Real HTTP checks, written directly (not a ported Nikto/WhatWeb, since those need Perl/Ruby this phone does not have).
 * This file only judges headers and text that is handed to it; the fetching lives in NetTools. Pure logic, pure Kotlin.
 */
object WebRecon {
    data class Finding(val severity: String, val note: String)   // severity: info | low | medium

    /** What the response headers say about the server and its hardening, read only, named plainly. */
    fun fromHeaders(headers: Map<String, String>): Pair<String, List<Finding>> {
        val lower = headers.mapKeys { it.key.lowercase() }
        val server = lower["server"].orEmpty()
        val found = mutableListOf<Finding>()
        if (server.isNotEmpty() && Regex("[0-9]").containsMatchIn(server))
            found += Finding("low", "Server header अपना exact version बता रहा है ($server): attacker को जानी-पहचानी कमज़ोरियाँ ढूँढने में मदद मिलती है")
        if ("x-powered-by" in lower) found += Finding("low", "X-Powered-By header (${lower["x-powered-by"]}) तकनीक उजागर करता है")
        if ("strict-transport-security" !in lower) found += Finding("medium", "HSTS header नहीं है: browser को HTTPS पर रहने की ज़बरदस्ती नहीं है")
        if ("x-frame-options" !in lower && "content-security-policy" !in lower) found += Finding("low", "Clickjacking रोकने वाला header (X-Frame-Options/CSP) नहीं है")
        if ("x-content-type-options" !in lower) found += Finding("info", "X-Content-Type-Options नहीं है")
        return server to found
    }

    /** One path, one response: does it look like something that should not be public. [body] may be truncated; that is fine. */
    fun judgePath(path: String, status: Int, body: String): Finding? = when {
        status !in 200..299 -> null
        path == "/.env" && Regex("=|KEY|SECRET|PASSWORD", RegexOption.IGNORE_CASE).containsMatchIn(body) ->
            Finding("medium", "$path public है और keys/secrets जैसा दिखता है")
        path == "/.git/config" -> Finding("medium", "$path public है: पूरा source code history से निकाला जा सकता है")
        path.endsWith(".sql") || path.endsWith(".bak") -> Finding("medium", "$path public है: ये backup/data file नहीं दिखनी चाहिए")
        path == "/phpinfo.php" && body.contains("PHP Version") -> Finding("low", "$path server की पूरी configuration दिखा रहा है")
        path == "/server-status" && body.contains("Apache Server Status") -> Finding("low", "$path live requests दिखा रहा है")
        else -> null
    }

    /** Certificate facts already read by the caller (native TLS); this only turns them into plain findings. */
    fun judgeCertificate(daysLeft: Long, matchesHost: Boolean, protocol: String): List<Finding> {
        val out = mutableListOf<Finding>()
        if (!matchesHost) out += Finding("medium", "Certificate इस domain के नाम से मेल नहीं खाता")
        if (daysLeft < 0) out += Finding("medium", "Certificate expire हो चुका है")
        else if (daysLeft < 14) out += Finding("low", "Certificate सिर्फ़ $daysLeft दिन में expire होगा")
        if (protocol in setOf("SSLv3", "TLSv1", "TLSv1.1")) out += Finding("low", "पुराना protocol $protocol अभी भी चल रहा है")
        return out
    }

    val COMMON_PATHS = listOf("/.env", "/.git/config", "/backup.sql", "/db.bak", "/phpinfo.php", "/server-status", "/.well-known/security.txt", "/wp-login.php", "/admin")
}
