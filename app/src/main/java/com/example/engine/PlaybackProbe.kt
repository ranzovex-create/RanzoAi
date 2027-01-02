package com.example.engine

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.example.service.JarvisNotificationListenerService

/**
 * Asks Android what an app is really playing. `AudioManager.isMusicActive` is true for ANY sound (an earlier video, Jarvis's own voice),
 * so it cannot prove that the requested song started. A media session says: this app, this title, state PLAYING, at this position.
 * Needs the notification access Jarvis already uses; without it [read] returns null and callers fall back to the weaker check.
 */
object PlaybackProbe {
    data class State(val playing: Boolean, val title: String, val positionMs: Long)

    fun read(context: Context, packageName: String): State? = try {
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val listener = ComponentName(context, JarvisNotificationListenerService::class.java)
        val c = msm.getActiveSessions(listener).firstOrNull { it.packageName == packageName }
        if (c == null) State(false, "", 0L)
        else State(
            playing = c.playbackState?.state == PlaybackState.STATE_PLAYING,
            title = c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            positionMs = c.playbackState?.position ?: 0L
        )
    } catch (_: SecurityException) { null } catch (_: Exception) { null }

    /** True when [now] shows a playback that began after [before] was read (a different title, or the same title just started). */
    fun startedSince(before: State?, now: State?): Boolean {
        if (now == null || !now.playing) return false
        if (before == null || !before.playing) return true
        return now.title != before.title || now.positionMs < 15_000L
    }
}
