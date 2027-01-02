package com.example.engine

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.util.Log
import com.example.brain.PersonalityEngine
import com.example.utils.ShellQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * FileSystemEngine (Jarvis AI OS)
 *
 * Capabilities:
 * - Search files across internal storage or root paths.
 * - Move, rename, copy files.
 * - Delete files (sensitive action requiring user confirmation).
 * - Compress files/directories to ZIP.
 * - Extract ZIP archives.
 * - Android DownloadManager integration.
 */
object FileSystemEngine {
    private const val TAG = "FileSystemEngine"

    data class FileSearchResult(
        val path: String,
        val name: String,
        val sizeBytes: Long,
        val isDirectory: Boolean
    )

    data class FileActionResult(
        val success: Boolean,
        val message: String,
        val spokenResponse: String
    )

    suspend fun searchFiles(
        query: String,
        searchRoot: String = "/sdcard",
        maxResults: Int = 20
    ): List<FileSearchResult> = withContext(Dispatchers.IO) {
        val results = mutableListOf<FileSearchResult>()
        try {
            // First attempt using fast find via root shell
            val safeQuery = query.replace(Regex("[*?\\[\\]]"), "")
            val rootCmd = "find ${ShellQuote.q(searchRoot)} -iname ${ShellQuote.q("*$safeQuery*")} 2>/dev/null | head -n ${maxResults.coerceIn(1, 100)}"
            val res = RootCommandEngine.execute(rootCmd)
            if (res.success && res.stdout.isNotBlank()) {
                res.stdout.lines().filter { it.isNotBlank() }.forEach { path ->
                    val f = File(path)
                    results.add(FileSearchResult(path, f.name, if (f.isFile) f.length() else 0L, f.isDirectory))
                }
                return@withContext results
            }
        } catch (e: Exception) {
            Log.w(TAG, "Root find failed: ${e.message}, falling back to Java File recursion.")
        }

        // Java File traversal fallback
        val root = File(searchRoot)
        if (root.exists() && root.canRead()) {
            searchRecursive(root, query.lowercase(), results, maxResults, 0)
        }
        results
    }

    private fun searchRecursive(
        dir: File,
        query: String,
        results: MutableList<FileSearchResult>,
        maxResults: Int,
        depth: Int
    ) {
        if (results.size >= maxResults || depth > 12) return
        val files = dir.listFiles() ?: return
        for (f in files) {
            if (results.size >= maxResults) return
            if (f.name.lowercase().contains(query)) {
                results.add(FileSearchResult(f.absolutePath, f.name, if (f.isFile) f.length() else 0L, f.isDirectory))
            }
            if (f.isDirectory && !f.name.startsWith(".")) {
                searchRecursive(f, query, results, maxResults, depth + 1)
            }
        }
    }

    // ---- shared safety rules (every entry point goes through these: the agent tools and the older intent path alike) ----

    private class Refused(val why: String) : Exception(why)

    private fun refuse(fact: String) = FileActionResult(false, fact.removePrefix("FACT:").trim(), fact)

    /** The one place that decides what must never be touched: system folders, app-private data, whole storage roots, "..". */
    private fun deniedReason(vararg paths: String): String? = paths.firstNotNullOfOrNull { p ->
        val v = com.example.agent.Guardrail.pathVerdict(p, write = true)
        if (v.level == com.example.agent.Guardrail.Level.DENY) "$p: ${v.reason}" else null
    }

    private suspend fun exists(path: String): Boolean =
        File(path).exists() || RootCommandEngine.execute("test -e ${ShellQuote.q(path)}").success

    private fun isInside(child: File, parent: File): Boolean = try {
        val c = child.canonicalPath; val p = parent.canonicalPath
        c == p || c.startsWith(p + File.separator)
    } catch (_: Exception) { false }

    /** Where [src] will end up when sent to [dst]: inside it when [dst] is an existing folder, otherwise [dst] itself. */
    private fun finalTarget(src: File, dst: File): File = if (dst.isDirectory) File(dst, src.name) else dst

    suspend fun moveFile(sourcePath: String, destPath: String): FileActionResult = withContext(Dispatchers.IO) {
        deniedReason(sourcePath, destPath)?.let { return@withContext refuse("FACT: nothing was moved because this path is protected ($it)") }
        val src = File(sourcePath)
        if (!exists(sourcePath)) return@withContext refuse("FACT: nothing was moved because '$sourcePath' does not exist")
        val target = finalTarget(src, File(destPath))
        if (isInside(target, src) && src.isDirectory) return@withContext refuse("FACT: a folder cannot be moved into itself, nothing was moved")
        if (exists(target.path)) return@withContext refuse("FACT: nothing was moved because '${target.path}' already exists and would be overwritten")
        target.parentFile?.mkdirs()
        val moved = src.renameTo(target) || RootCommandEngine.execute("mv ${ShellQuote.q(sourcePath)} ${ShellQuote.q(target.path)}").success
        val ok = moved && exists(target.path) && !exists(sourcePath)
        if (ok) FileActionResult(true, "moved to ${target.path}", "FACT: moved '$sourcePath' to '${target.path}' and checked that it is there")
        else refuse("FACT: moving '$sourcePath' did not work")
    }

    suspend fun renameFile(filePath: String, newName: String): FileActionResult = withContext(Dispatchers.IO) {
        val cleanName = ShellQuote.safeFileName(newName)
        if (cleanName.isBlank()) return@withContext refuse("FACT: that is not a usable file name, nothing was renamed")
        val src = File(filePath)
        val dst = File(src.parentFile ?: return@withContext refuse("FACT: that path has no folder, nothing was renamed"), cleanName)
        deniedReason(filePath, dst.path)?.let { return@withContext refuse("FACT: nothing was renamed because this path is protected ($it)") }
        if (!exists(filePath)) return@withContext refuse("FACT: nothing was renamed because '$filePath' does not exist")
        if (exists(dst.path)) return@withContext refuse("FACT: nothing was renamed because '${dst.path}' already exists")
        val renamed = src.renameTo(dst) || RootCommandEngine.execute("mv ${ShellQuote.q(filePath)} ${ShellQuote.q(dst.path)}").success
        val ok = renamed && exists(dst.path) && !exists(filePath)
        if (ok) FileActionResult(true, "renamed to $cleanName", "FACT: renamed to '$cleanName' and checked it")
        else refuse("FACT: renaming '$filePath' did not work")
    }

    suspend fun copyFile(sourcePath: String, destPath: String): FileActionResult = withContext(Dispatchers.IO) {
        deniedReason(sourcePath, destPath)?.let { return@withContext refuse("FACT: nothing was copied because this path is protected ($it)") }
        val src = File(sourcePath)
        if (!exists(sourcePath)) return@withContext refuse("FACT: nothing was copied because '$sourcePath' does not exist")
        val target = finalTarget(src, File(destPath))
        if (src.isDirectory && isInside(target, src)) return@withContext refuse("FACT: a folder cannot be copied into itself, nothing was copied")
        if (exists(target.path)) return@withContext refuse("FACT: nothing was copied because '${target.path}' already exists and would be overwritten")
        target.parentFile?.mkdirs()
        val copied = try { src.copyRecursively(target, overwrite = false) } catch (_: Exception) { false } ||
            RootCommandEngine.execute("cp -r ${ShellQuote.q(sourcePath)} ${ShellQuote.q(target.path)}").success
        if (copied && exists(target.path)) FileActionResult(true, "copied to ${target.path}", "FACT: copied '$sourcePath' to '${target.path}' and checked that the copy is there")
        else refuse("FACT: copying '$sourcePath' did not work")
    }

    suspend fun deleteFile(filePath: String): FileActionResult = withContext(Dispatchers.IO) {
        deniedReason(filePath)?.let { return@withContext refuse("FACT: nothing was deleted because this path is protected ($it); ask for a specific file or folder inside it") }
        if (!exists(filePath)) return@withContext refuse("FACT: nothing was deleted because '$filePath' does not exist")
        val f = File(filePath)
        if (!((f.exists() && f.delete()) || !exists(filePath))) RootCommandEngine.execute("rm -rf ${ShellQuote.q(filePath)}")
        if (!exists(filePath)) FileActionResult(true, "deleted $filePath", "FACT: deleted '$filePath' permanently and checked that it is gone")
        else refuse("FACT: '$filePath' could not be deleted")
    }

    suspend fun compressToZip(sourcePath: String, zipPath: String): FileActionResult = withContext(Dispatchers.IO) {
        deniedReason(sourcePath, zipPath)?.let { return@withContext refuse("FACT: nothing was zipped because this path is protected ($it)") }
        val src = File(sourcePath)
        val zip = File(zipPath)
        if (!exists(sourcePath)) return@withContext refuse("FACT: nothing was zipped because '$sourcePath' does not exist")
        if (src.isDirectory && isInside(zip, src)) return@withContext refuse("FACT: the zip file cannot be placed inside the folder it is made from")
        if (exists(zipPath)) return@withContext refuse("FACT: nothing was zipped because '$zipPath' already exists and would be overwritten")
        try {
            zip.parentFile?.mkdirs()
            ZipOutputStream(FileOutputStream(zip)).use { zos ->
                if (src.isDirectory) {
                    compressDirectory(src, src, zos)
                } else {
                    FileInputStream(src).use { fis ->
                        zos.putNextEntry(ZipEntry(src.name))
                        fis.copyTo(zos)
                        zos.closeEntry()
                    }
                }
            }
            FileActionResult(true, "zip created at $zipPath", "FACT: the zip file '$zipPath' was created from '$sourcePath'")
        } catch (e: Exception) {
            Log.e(TAG, "Compression error: ${e.message}")
            try { zip.delete() } catch (_: Exception) {}
            val rootRes = RootCommandEngine.execute("zip -r ${ShellQuote.q(zipPath)} ${ShellQuote.q(sourcePath)}")
            if (rootRes.success && exists(zipPath)) FileActionResult(true, "zip created at $zipPath", "FACT: the zip file '$zipPath' was created from '$sourcePath'")
            else refuse("FACT: the zip could not be made (${e.message})")
        }
    }

    private fun compressDirectory(root: File, source: File, zos: ZipOutputStream) {
        val files = source.listFiles() ?: return
        for (f in files) {
            if (f.isDirectory) {
                compressDirectory(root, f, zos)
            } else {
                val relativePath = root.toURI().relativize(f.toURI()).path
                zos.putNextEntry(ZipEntry(relativePath))
                FileInputStream(f).use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    const val MAX_ZIP_ENTRIES = 20_000
    const val MAX_ZIP_BYTES = 4L * 1024 * 1024 * 1024

    suspend fun extractZip(zipPath: String, destDirPath: String): FileActionResult = withContext(Dispatchers.IO) {
        deniedReason(zipPath, destDirPath)?.let { return@withContext refuse("FACT: nothing was extracted because this path is protected ($it)") }
        if (!exists(zipPath)) return@withContext refuse("FACT: nothing was extracted because '$zipPath' does not exist")
        try {
            val destDir = File(destDirPath)
            destDir.mkdirs()
            val destCanonical = destDir.canonicalPath
            java.util.zip.ZipFile(zipPath).use { zf ->
                val entries = zf.entries().toList()
                if (entries.size > MAX_ZIP_ENTRIES) throw Refused("the archive has more than $MAX_ZIP_ENTRIES files")
                // Check everything BEFORE writing anything: unsafe names, files that would be overwritten, an absurd size.
                var declared = 0L
                for (e in entries) {
                    val f = File(destDir, e.name)
                    // Zip-slip guard: an entry named "../../x" must not escape the destination folder.
                    if (!f.canonicalPath.startsWith(destCanonical + File.separator) && f.canonicalPath != destCanonical) {
                        throw SecurityException("Blocked unsafe path inside the archive: ${e.name}")
                    }
                    if (!e.isDirectory && f.exists()) throw Refused("'${e.name}' already exists in the destination and would be overwritten")
                    if (e.size > 0) declared += e.size
                }
                if (declared > MAX_ZIP_BYTES) throw Refused("the archive would unpack to more than ${MAX_ZIP_BYTES / (1024 * 1024 * 1024)} GB")
                var written = 0L
                for (e in entries) {
                    val f = File(destDir, e.name)
                    if (e.isDirectory) { f.mkdirs(); continue }
                    f.parentFile?.mkdirs()
                    zf.getInputStream(e).use { input ->
                        FileOutputStream(f).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                written += n
                                // the declared size can lie: the real count is what stops a zip bomb
                                if (written > MAX_ZIP_BYTES) throw Refused("the archive unpacks to more than ${MAX_ZIP_BYTES / (1024 * 1024 * 1024)} GB")
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
            }
            FileActionResult(true, "extracted to $destDirPath", "FACT: the zip '$zipPath' was extracted into '$destDirPath'; no existing file was overwritten")
        } catch (e: SecurityException) {
            refuse("FACT: the zip was not opened because it contains paths that try to write outside the destination folder")
        } catch (e: Refused) {
            refuse("FACT: the zip was not extracted because ${e.why}")
        } catch (e: Exception) {
            Log.e(TAG, "Extraction error: ${e.message}")
            // -n: never overwrite
            val rootRes = RootCommandEngine.execute("unzip -n ${ShellQuote.q(zipPath)} -d ${ShellQuote.q(destDirPath)}")
            if (rootRes.success) FileActionResult(true, "extracted to $destDirPath", "FACT: the zip '$zipPath' was extracted into '$destDirPath'; no existing file was overwritten")
            else refuse("FACT: the zip could not be opened (${e.message})")
        }
    }

    suspend fun getRecentDownloads(context: Context, limit: Int = 5): List<String> = withContext(Dispatchers.IO) {
        val list = mutableListOf<String>()
        try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return@withContext list
            val query = DownloadManager.Query()
            val cursor: Cursor? = dm.query(query)
            cursor?.use {
                val titleIdx = it.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val statusIdx = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
                while (it.moveToNext() && list.size < limit) {
                    val title = if (titleIdx >= 0) it.getString(titleIdx) else "File"
                    val status = if (statusIdx >= 0) it.getInt(statusIdx) else 0
                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        list.add(title)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error querying downloads: ${e.message}")
        }
        list
    }
}
