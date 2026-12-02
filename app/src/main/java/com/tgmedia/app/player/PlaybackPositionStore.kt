package com.tgmedia.app.player

import android.content.Context
import android.content.SharedPreferences

/**
 * Remembers the last playback position (ms) per Telegram fileId, so playback
 * can resume where it left off. Positions very close to the end are not saved,
 * so a finished video restarts from the beginning next time.
 */
object PlaybackPositionStore {
    private const val PREFS = "playback_positions"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    fun get(fileId: Int): Long {
        if (!::prefs.isInitialized) return 0L
        return prefs.getLong("pos_$fileId", 0L)
    }

    fun save(fileId: Int, positionMs: Long, durationMs: Long) {
        if (!::prefs.isInitialized) return
        val nearEnd = durationMs > 0 && positionMs > durationMs - 5000
        val e = prefs.edit()
        if (positionMs < 3000 || nearEnd) {
            e.remove("pos_$fileId")
        } else {
            e.putLong("pos_$fileId", positionMs)
        }
        e.apply()
    }
}
