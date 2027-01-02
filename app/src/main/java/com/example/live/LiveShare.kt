package com.example.live

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.engine.ActivityLauncher
import com.example.engine.RootCommandEngine
import com.example.utils.PhoneNumbers
import com.example.utils.ShellQuote
import java.io.File

/** Opens WhatsApp's send preview for one file. Pressing Send is a separate, confirmed tap. */
object LiveShare {
    suspend fun toWhatsApp(context: Context, path: String, number: String): String {
        if (!(path.startsWith("/sdcard/") || path.startsWith("/storage/")) || path.contains("..")) return "only files in shared storage can be sent"
        val digits = PhoneNumbers.toInternationalDigits(context, number)
        if (digits.length < 8) return "that contact has no usable number"
        val dir = File(context.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val copy = File(dir, File(path).name)
        val res = RootCommandEngine.execute("cp ${ShellQuote.q(path)} ${ShellQuote.q(copy.absolutePath)} && chmod 666 ${ShellQuote.q(copy.absolutePath)} && restorecon ${ShellQuote.q(copy.absolutePath)}")
        if (!res.success || !copy.exists()) return "could not read that file"
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", copy)
        // Normal or Business WhatsApp, whichever is installed.
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
            try { context.packageManager.getPackageInfo(it, 0); true } catch (e: android.content.pm.PackageManager.NameNotFoundException) { false }
        } ?: return "WhatsApp is not installed"
        context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val send = Intent(Intent.ACTION_SEND).setType("*/*").setPackage(pkg)
            .putExtra(Intent.EXTRA_STREAM, uri).putExtra("jid", "$digits@s.whatsapp.net")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try { ActivityLauncher.start(context, send); "" } catch (e: Exception) { "WhatsApp did not open: ${e.message}" }
    }
}
