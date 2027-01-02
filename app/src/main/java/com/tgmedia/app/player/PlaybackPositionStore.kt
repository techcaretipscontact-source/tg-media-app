package com.tgmedia.app.player

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.content.Context
import android.content.SharedPreferences

/**
 * Remembers the last playback position (ms) per video, so playback can resume where it left off.
 * Positions very close to the end are not saved, so a finished video restarts from the beginning
 * next time.
 *
 * Phase 2: keyed by the message's stable messageId instead of the TDLib fileId, since a fileId is
 * not guaranteed to stay the same across app restarts. [messageId] should be 0 only for content
 * that has no stable id (should not normally happen); [fileId] is kept only as a fallback key for
 * that case, so a resume position is still remembered within the same run of the app.
 */
object PlaybackPositionStore {
    private const val PREFS = "playback_positions"
    private lateinit var prefs: SharedPreferences

    // Goes up on every change, so a list that shows progress redraws while a video plays.
    private var version by mutableStateOf(0)

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    private fun keyFor(messageId: Long, fileId: Int): String =
        if (messageId != 0L) "pos_m_$messageId" else "pos_f_$fileId"

    fun get(messageId: Long, fileId: Int): Long {
        if (!::prefs.isInitialized) return 0L
        return prefs.getLong(keyFor(messageId, fileId), 0L)
    }

    fun save(messageId: Long, fileId: Int, positionMs: Long, durationMs: Long) {
        if (!::prefs.isInitialized) return
        val nearEnd = durationMs > 0 && positionMs > durationMs - 5000
        val e = prefs.edit()
        val key = keyFor(messageId, fileId)
        if (positionMs < 3000 || nearEnd) {
            e.remove(key)
        } else {
            e.putLong(key, positionMs)
        }
        if (durationMs > 0) e.putLong("dur_$key", durationMs)
        // "Watched" stays, even when the video is played again later.
        if (nearEnd) e.putBoolean("done_$key", true)
        e.apply()
        version++
    }

    /** The video was played to its end. */
    fun markDone(messageId: Long, fileId: Int) {
        if (!::prefs.isInitialized) return
        prefs.edit().putBoolean("done_" + keyFor(messageId, fileId), true).apply()
        version++
    }

    /** How much was watched, 0 to 1. Exactly 1 only for a video watched to the end. */
    fun watched(messageId: Long, durationSec: Int): Float {
        version // read so that Compose follows changes
        if (!::prefs.isInitialized) return 0f
        val key = keyFor(messageId, 0)
        if (prefs.getBoolean("done_$key", false)) return 1f
        val duration = if (durationSec > 0) durationSec * 1000L else prefs.getLong("dur_$key", 0L)
        if (duration <= 0L) return 0f
        return (prefs.getLong(key, 0L).toFloat() / duration).coerceIn(0f, 0.97f)
    }

    /** Phase 3: wipes every remembered resume position, used on logout. */
    fun clearAll() {
        if (!::prefs.isInitialized) return
        prefs.edit().clear().apply()
        version++
    }
}
