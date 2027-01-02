package com.example.security

import android.content.Context
import android.net.wifi.WifiManager
import com.example.engine.RootCommandEngine
import com.example.live.VoiceConsent
import com.example.utils.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSession

/** Runs the real checks (device discovery, nmap, web headers, TLS) and turns raw output into the report NetScan/WebRecon judge. */
class SecurityTools(private val context: Context) {

    private fun wifi() = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val known get() = PreferencesManager.getString(context, "known_ssids", "").split('\u0001').filter { it.isNotBlank() }.toSet()

    private fun currentSsid(): String = wifi().connectionInfo?.ssid?.trim('"').orEmpty().takeIf { it.isNotEmpty() && it != "<unknown ssid>" } ?: ""

    /** Never asks on a network already confirmed once. A fresh one needs one yes, and is then remembered. */
    suspend fun ownNetworkConfirmed(untrusted: Boolean, ask: suspend (String) -> Boolean): Boolean {
        val ssid = currentSsid()
        if (ssid.isEmpty() || ssid in known) return true
        if (!ask("'$ssid' नाम का network अभी पहली बार scan हो रहा है, ये आपका अपना network है ना?")) return false
        PreferencesManager.putString(context, "known_ssids", (known + ssid).joinToString("\u0001"))
        return true
    }

    /** Devices on the current WiFi: the phone's own ARP cache, filled in by actually reaching each host once (a ping). */
    suspend fun devicesOnThisNetwork(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (!wifi().isWifiEnabled || currentSsid().isEmpty()) return@withContext false to "phone किसी Wi-Fi से जुड़ा नहीं है, इसलिए वो Wi-Fi scan नहीं, सिर्फ़ आसपास के network नाम दिखा सकता है (wifi_names)"
        val dhcp = wifi().dhcpInfo
        val base = String.format("%d.%d.%d.", dhcp.ipAddress and 0xff, (dhcp.ipAddress shr 8) and 0xff, (dhcp.ipAddress shr 16) and 0xff)
        // A quick, real sweep: reaching a host is what makes it show up in /proc/net/arp a moment later.
        coroutineScope {
            (1..254).map { i ->
                async(Dispatchers.IO) { runCatching { Socket().use { it.connect(InetSocketAddress("$base$i", 80), 120) } } }
            }.awaitAll()
        }
        val arpText = runCatching { File("/proc/net/arp").readText() }.getOrNull()
            ?: RootCommandEngine.execute("cat /proc/net/arp").takeIf { it.success }?.stdout ?: ""
        val hosts = NetScan.parseArpTable(arpText).filter { it.ip.startsWith(base) }
        if (hosts.isEmpty()) return@withContext true to "कोई device arp table में नहीं दिखा (कुछ router client isolation पर रखते हैं)"
        val oui = NetScan.loadOui(File(context.filesDir, "oui-lite.tsv"))
        true to "network '${currentSsid()}' पर ${hosts.size} device मिले:\n" +
            hosts.joinToString("\n") { "- ${it.ip} ${NetScan.vendor(it.mac, oui).let { v -> if (v.isEmpty()) "" else "($v) " }}[${it.mac}]" }
    }

    fun nearbyWifiNames(): Pair<Boolean, String> {
        val results = try { wifi().scanResults } catch (e: SecurityException) { return false to "WiFi scan permission नहीं है" }
        if (results.isNullOrEmpty()) return true to "आसपास कोई WiFi network नहीं दिखा (या scan अभी पुराना है; फिर से बोलें)"
        return true to results.sortedByDescending { it.level }.take(20).joinToString("\n") {
            "- ${it.SSID.ifBlank { "(hidden)" }}  signal ${it.level} dBm  ${it.capabilities}"
        }
    }

    /** One IP, real nmap if installed, else the phone's own TCP-connect scan of common ports (slower, still real). */
    suspend fun portsOf(target: String, fast: Boolean): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (NmapBinary.installed(context)) {
            val r = RootCommandEngine.execute(NmapBinary.command(context, target, fast))
            if (r.success) {
                val ports = NetScan.parseNmapGreppable(r.stdout)[target] ?: NetScan.parseNmapGreppable(r.stdout).values.firstOrNull()
                return@withContext true to (if (ports == null) "nmap से कोई parse करने लायक result नहीं मिला:\n${r.stdout.take(400)}"
                    else NetScan.report(NetScan.Host(target, ""), ports))
            }
        }
        val commonPorts = listOf(21, 22, 23, 25, 53, 80, 110, 143, 443, 445, 3306, 3389, 5432, 6379, 8080, 8443, 27017)
        val open = commonPorts.filter { p -> runCatching { Socket().use { it.connect(InetSocketAddress(target, p), 400); true } }.getOrDefault(false) }
        if (open.isEmpty()) true to "$target पर इन common ports में से कोई खुला नहीं मिला (nmap install होने पर पूरी जाँच होगी: \"nmap install करो\")"
        else true to NetScan.report(NetScan.Host(target, ""), open.map { NetScan.Port(it, "tcp", "open", "", "") }) +
            "\n(पूरी service/version जानकारी के लिए बोलें: nmap install करो)"
    }

    suspend fun installNmap(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (NmapBinary.installed(context)) return@withContext true to "nmap पहले से installed है"
        val failed = NmapBinary.install(context)
        if (failed == null) true to "nmap install हो गया, असली scan अब इससे होगा"
        else false to "nmap install नहीं हो पाया: $failed. तब तक सीधा port check (कम जानकारी वाला) इस्तेमाल होगा"
    }

    /** Headers + a handful of well-known paths + the live TLS certificate, all with a real HTTP/TLS connection. */
    suspend fun webCheck(site: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val url = if (site.startsWith("http")) site else "https://$site"
        val findings = mutableListOf<WebRecon.Finding>()
        var serverName = ""
        try {
            val head = URL(url).openConnection() as HttpURLConnection
            head.connectTimeout = 8000; head.readTimeout = 8000; head.instanceFollowRedirects = true
            head.connect()
            val headers = head.headerFields.mapNotNull { (k, v) -> k?.let { it to v.joinToString() } }.toMap()
            val (server, headerFindings) = WebRecon.fromHeaders(headers)
            serverName = server; findings += headerFindings
            if (head is HttpsURLConnection) {
                val cert = head.serverCertificates.firstOrNull() as? java.security.cert.X509Certificate
                if (cert != null) {
                    val daysLeft = (cert.notAfter.time - System.currentTimeMillis()) / 86_400_000L
                    val matches = runCatching { cert.subjectAlternativeNames?.any { it[1].toString().equals(URL(url).host, true) } }.getOrDefault(true)
                    findings += WebRecon.judgeCertificate(daysLeft, matches ?: true, head.cipherSuite.substringBefore('_'))
                }
            }
            head.disconnect()
        } catch (e: Exception) { return@withContext false to "site से जुड़ नहीं पाया: ${e.message}" }
        for (path in WebRecon.COMMON_PATHS) {
            val f = try {
                val c = URL(url.trimEnd('/') + path).openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000; c.instanceFollowRedirects = false
                val body = c.inputStream?.bufferedReader()?.readText(50_000) ?: ""
                WebRecon.judgePath(path, c.responseCode, body)
            } catch (e: Exception) { null }
            if (f != null) findings += f
        }
        true to (if (serverName.isNotEmpty()) "Server: $serverName\n" else "") +
            (if (findings.isEmpty()) "कोई आम समस्या नहीं मिली (ये पूरा security audit नहीं है, सिर्फ़ एक जल्दी जाँच है)"
            else findings.joinToString("\n") { "[${it.severity}] ${it.note}" })
    }

    private fun java.io.Reader.readText(max: Int): String { val b = CharArray(max); val n = read(b); return String(b, 0, maxOf(0, n)) }
}
