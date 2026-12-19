package com.tgmedia.app.player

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
        e.apply()
    }

    /** Phase 3: wipes every remembered resume position, used on logout. */
    fun clearAll() {
        if (!::prefs.isInitialized) return
        prefs.edit().clear().apply()
    }
}
