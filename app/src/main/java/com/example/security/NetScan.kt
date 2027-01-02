package com.example.security

import java.io.File

/** Parsing for the phone's own network tables and nmap's output. No network or process calls: pure text in, data out. */
object NetScan {
    data class Host(val ip: String, val mac: String, var vendor: String = "", var name: String = "", var online: Boolean = false)
    data class Port(val port: Int, val proto: String, val state: String, val service: String, val version: String)

    /** /proc/net/arp: every device this phone has ever talked to on this network, even ones asleep right now. */
    fun parseArpTable(text: String): List<Host> = text.lineSequence().drop(1).mapNotNull { line ->
        val c = line.trim().split(Regex("\\s+"))
        if (c.size < 6 || c[3] == "00:00:00:00:00:00") null else Host(c[0], c[3].lowercase())
    }.distinctBy { it.ip }.toList()

    /** The first half of a MAC address says who made the device (a real OUI table, shipped in assets, not guessed). */
    fun vendor(mac: String, ouiTable: Map<String, String>): String = ouiTable[mac.take(8).uppercase()] ?: ""

    /** nmap's simple "greppable" output (-oG -): one line per host, ports inline. */
    fun parseNmapGreppable(text: String): Map<String, List<Port>> {
        val out = LinkedHashMap<String, List<Port>>()
        for (line in text.lineSequence()) {
            if (!line.startsWith("Host:") || !line.contains("Ports:")) continue
            val ip = line.removePrefix("Host:").trim().substringBefore(' ')
            val portsPart = line.substringAfter("Ports:").substringBefore("Ignored").trim()
            val ports = portsPart.split(',').mapNotNull { seg ->
                val f = seg.trim().split('/')
                if (f.size < 7) null else Port(f[0].toIntOrNull() ?: return@mapNotNull null, f[2], f[1], f[4], f[6])
            }
            if (ports.isNotEmpty()) out[ip] = ports
        }
        return out
    }

    /** True risk, not a scare word: only ports with no auth by design, or famous unencrypted/old protocols. */
    private val risky = mapOf(
        23 to "Telnet: password, अगर कोई हो, बिना encryption के जाता है",
        21 to "FTP: सामान्यतः बिना encryption के login होता है",
        445 to "SMB: फ़ाइल शेयरिंग, कई पुराने हमलों (जैसे WannaCry) का रास्ता रहा है",
        3389 to "RDP: इंटरनेट पर खुला हो तो brute-force का निशाना बनता है",
        6379 to "Redis: डिफ़ॉल्ट पर अक्सर बिना password के खुला रहता है",
        27017 to "MongoDB: डिफ़ॉल्ट पर अक्सर बिना password के खुला रहता है",
        9200 to "Elasticsearch: डिफ़ॉल्ट पर अक्सर बिना password के खुला रहता है"
    )

    fun explain(port: Port): String? = risky[port.port]

    /** A short report in the boss's language: no fixed template sentence twice, built from real data. */
    fun report(host: Host, ports: List<Port>): String {
        val open = ports.filter { it.state == "open" }
        if (open.isEmpty()) return "${host.ip}${if (host.vendor.isNotEmpty()) " (${host.vendor})" else ""}: कोई open port नहीं मिला"
        val lines = open.joinToString("; ") { p ->
            val svc = listOfNotNull(p.service.takeIf { it.isNotEmpty() && it != "unknown" }, p.version.takeIf { it.isNotEmpty() }).joinToString(" ")
            "${p.port}/${p.proto}" + if (svc.isNotEmpty()) " ($svc)" else ""
        }
        val warn = open.mapNotNull { explain(it) }
        return "${host.ip}${if (host.vendor.isNotEmpty()) " (${host.vendor})" else ""}: $lines" +
            if (warn.isEmpty()) "" else "\n  ध्यान दें: " + warn.joinToString(" | ")
    }

    fun loadOui(file: File): Map<String, String> = if (!file.isFile) emptyMap() else
        file.readLines().mapNotNull { l -> val p = l.split('\t'); if (p.size == 2) p[0] to p[1] else null }.toMap()
}
