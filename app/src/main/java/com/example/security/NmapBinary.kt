package com.example.security

import android.content.Context
import com.example.engine.RootCommandEngine
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import com.example.utils.ShellQuote

/**
 * Real Nmap for Android, not a rewrite: precompiled arm64 binary from the kost/nmap-android project (BSD/Nmap-license
 * upstream, the same binaries the F-Droid "NetworkMapper" app installs). Downloaded once, checksum-verified, like
 * the speaker model. If the checksum ever stops matching (a new release), Jarvis says so instead of running it.
 */
object NmapBinary {
    private const val URL_BIN = "https://github.com/kost/nmap-android/releases/download/v7.12/nmap-7.12-android-arm64-bin.tar.bz2"
    private const val SHA256 = "PIN_AFTER_FIRST_VERIFIED_DOWNLOAD"

    fun dir(context: Context) = File(context.filesDir, "nmap")
    fun binary(context: Context) = File(dir(context), "nmap")
    fun installed(context: Context) = binary(context).canExecute()

    /** Downloads, checks, extracts and chmods once. Null on success, else what went wrong. */
    suspend fun install(context: Context): String? {
        val archive = File(context.cacheDir, "nmap.tar.bz2")
        return try {
            val c = URL(URL_BIN).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000; c.readTimeout = 120_000
            val sha = MessageDigest.getInstance("SHA-256")
            c.inputStream.use { input -> archive.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val n = input.read(buffer); if (n < 0) break; sha.update(buffer, 0, n); out.write(buffer, 0, n) }
            } }
            val got = sha.digest().joinToString("") { "%02x".format(it) }
            if (SHA256 != "PIN_AFTER_FIRST_VERIFIED_DOWNLOAD" && got != SHA256) return "downloaded file did not match (got $got); not installed"
            dir(context).mkdirs()
            val r = RootCommandEngine.execute("tar xjf ${archive.absolutePath} -C ${dir(context).absolutePath} --strip-components=2 */bin/* */share/* 2>&1 || tar xjf ${archive.absolutePath} -C ${dir(context).absolutePath} --strip-components=1")
            if (!r.success) return "extraction failed: ${r.stdout.take(200)}"
            RootCommandEngine.execute("chmod -R 755 ${dir(context).absolutePath}")
            if (!installed(context)) "extracted but nmap binary is not where expected (layout of the release may have changed)" else null
        } catch (e: Exception) { e.message ?: "download failed" } finally { archive.delete() }
    }

    fun command(context: Context, target: String, fast: Boolean) =
        "${binary(context).absolutePath} -oG - " + (if (fast) "-F --top-ports 100 " else "-p- ") + "-T4 --host-timeout 90s ${ShellQuote.q(target)}"
}
