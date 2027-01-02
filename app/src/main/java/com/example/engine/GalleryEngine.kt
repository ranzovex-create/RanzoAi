package com.example.engine

import android.content.Context
import android.content.pm.PackageManager
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.utils.ShellQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's gallery as the user sees it: photos and videos, newest first. Lets Jarvis pick "the first 2 photos", "the last 3 videos",
 * "the 2 in the middle" and hand exact file paths to the delete / share steps. Nothing here deletes anything.
 */
object GalleryEngine {
    data class Item(val path: String, val takenMs: Long)

    enum class Kind { PHOTO, VIDEO, SCREENSHOT, ANY }

    private val PHOTO_EXT = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
    private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "3gp", "webm", "avi")

    fun kindOf(word: String): Kind = when (word.trim().lowercase()) {
        "video", "videos" -> Kind.VIDEO
        "screenshot", "screenshots" -> Kind.SCREENSHOT
        "any", "all", "media" -> Kind.ANY
        else -> Kind.PHOTO
    }

    /** Lines of `stat -c '%Y|%n'` (seconds since epoch | path) to gallery items of the wanted kind, newest first. Hidden, trashed and thumbnail files are skipped. */
    fun parseStat(lines: List<String>, kind: Kind): List<Item> {
        val out = ArrayList<Item>()
        for (line in lines) {
            val i = line.indexOf('|')
            if (i <= 0) continue
            val secs = line.substring(0, i).trim().toLongOrNull() ?: continue
            val path = line.substring(i + 1).trim()
            if (path.isEmpty()) continue
            val lower = path.lowercase()
            val name = lower.substringAfterLast('/')
            if (name.startsWith(".") || lower.contains("/.thumbnails/") || lower.contains("/.trashed") || lower.contains("/.trash/")) continue
            val ext = name.substringAfterLast('.', "")
            val isShot = lower.contains("screenshot") || lower.contains("screen_shot") || lower.contains("screen shot")
            val ok = when (kind) {
                Kind.PHOTO -> ext in PHOTO_EXT && !isShot
                Kind.VIDEO -> ext in VIDEO_EXT
                Kind.SCREENSHOT -> ext in PHOTO_EXT && isShot
                Kind.ANY -> ext in PHOTO_EXT || ext in VIDEO_EXT
            }
            if (ok) out.add(Item(path, secs * 1000L))
        }
        return out.sortedByDescending { it.takenMs }
    }

    /** All gallery items of [kind], newest first. MediaStore when the app may read it, otherwise root. */
    suspend fun list(context: Context, kind: Kind): List<Item> = withContext(Dispatchers.IO) {
        val viaStore = fromMediaStore(context, kind)
        if (viaStore != null) return@withContext viaStore
        val roots = listOf("/sdcard/DCIM", "/sdcard/Pictures", "/sdcard/Movies", "/sdcard/Download")
            .joinToString(" ") { ShellQuote.q(it) }
        val r = RootCommandEngine.execute("find $roots -type f -exec stat -c '%Y|%n' {} + 2>/dev/null")
        parseStat(r.stdout.lines(), kind)
    }

    private fun fromMediaStore(context: Context, kind: Kind): List<Item>? {
        fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        val photos = granted("android.permission.READ_MEDIA_IMAGES") || granted("android.permission.READ_EXTERNAL_STORAGE")
        val videos = granted("android.permission.READ_MEDIA_VIDEO") || granted("android.permission.READ_EXTERNAL_STORAGE")
        val wantPhotos = kind != Kind.VIDEO
        val wantVideos = kind == Kind.VIDEO || kind == Kind.ANY
        if ((wantPhotos && !photos) || (wantVideos && !videos)) return null
        return try {
            val lines = ArrayList<String>()
            fun scan(uri: android.net.Uri) {
                val proj = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DATE_MODIFIED)
                context.contentResolver.query(uri, proj, null, null, null)?.use { c ->
                    val d = c.getColumnIndex(MediaStore.MediaColumns.DATA); val t = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    while (c.moveToNext() && lines.size < 20000) {
                        val path = c.getString(d) ?: continue
                        lines.add("${c.getLong(t)}|$path")
                    }
                }
            }
            if (wantPhotos) scan(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            if (wantVideos) scan(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            parseStat(lines, kind)
        } catch (_: Exception) { null }
    }

    /**
     * [from] "newest" (what the gallery shows first) or "oldest"; [skip] items are passed over, then [count] are taken.
     * Returns the chosen items in the order they were counted.
     */
    fun pick(all: List<Item>, from: String, skip: Int, count: Int): List<Item> {
        val ordered = if (from.trim().lowercase().startsWith("old")) all.reversed() else all
        return ordered.drop(skip.coerceAtLeast(0)).take(count.coerceIn(1, 50))
    }
}
