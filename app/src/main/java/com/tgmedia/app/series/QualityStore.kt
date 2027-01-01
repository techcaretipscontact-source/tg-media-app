package com.tgmedia.app.series

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tgmedia.app.config.MediaOverride
import org.json.JSONArray
import org.json.JSONObject

data class QualityVariant(
    val messageId: Long,
    val label: String,
    // Used to find the closest quality, so a renamed label ("HD") still works.
    val height: Int = label.filter { it.isDigit() }.toIntOrNull() ?: 0
)

/** Which posts are the same video in other qualities. The key is the main video's message id. */
object QualityStore {
    private const val PREFS = "player_quality"

    var sets by mutableStateOf<Map<Long, List<QualityVariant>>>(emptyMap())
        private set
    private var mains by mutableStateOf<Map<Long, Long>>(emptyMap())

    private const val LINKS = "quality_links"
    private var appContext: Context? = null

    /** Reads the links saved last time, so copies stay hidden before the config channel has loaded. */
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val raw = app.getSharedPreferences(LINKS, Context.MODE_PRIVATE).getString("sets", null) ?: return
        runCatching {
            val o = JSONObject(raw)
            val map = HashMap<Long, List<QualityVariant>>()
            for (key in o.keys()) {
                val arr = o.getJSONArray(key)
                map[key.toLong()] = (0 until arr.length()).map {
                    val v = arr.getJSONObject(it)
                    QualityVariant(v.getLong("id"), v.getString("q"), v.getInt("h"))
                }
            }
            apply(map)
        }
    }

    /** [save] is false for a partly loaded config, which must not replace the saved links. */
    fun replaceAll(map: Map<Long, List<QualityVariant>>, save: Boolean = true) {
        apply(map)
        if (!save) return
        val o = JSONObject()
        for ((main, list) in sets) {
            val arr = JSONArray()
            list.forEach { arr.put(JSONObject().put("id", it.messageId).put("q", it.label).put("h", it.height)) }
            o.put(main.toString(), arr)
        }
        appContext?.getSharedPreferences(LINKS, Context.MODE_PRIVATE)?.edit()?.putString("sets", o.toString())?.apply()
    }

    /** A main video with no custom title or picture of its own takes the one set on a copy. */
    fun withCopies(raw: Map<Long, MediaOverride>): Map<Long, MediaOverride> {
        val out = HashMap(raw)
        for ((main, list) in sets) {
            for (v in list) {
                val copy = raw[v.messageId] ?: continue
                if (v.messageId == main) continue
                val cur = out[main]
                out[main] = if (cur == null) copy else {
                    val keepPicture = cur.thumbnailFileId != 0 || cur.thumbCleared
                    MediaOverride(
                        title = cur.title ?: copy.title,
                        thumbnailFileId = if (keepPicture) cur.thumbnailFileId else copy.thumbnailFileId,
                        thumbCleared = if (keepPicture) cur.thumbCleared else copy.thumbCleared
                    )
                }
            }
        }
        return out
    }

    private fun apply(map: Map<Long, List<QualityVariant>>) {
        // One video is also a set: the admin has given it a quality.
        val clean = map.filterValues { it.isNotEmpty() }
        sets = clean
        mains = clean.flatMap { (main, list) -> list.map { it.messageId to main } }
            .filter { it.first != it.second }
            .toMap()
    }

    fun put(main: Long, list: List<QualityVariant>) = replaceAll(sets + (main to list))

    /** True for an extra quality post, which lists must not show as its own video. */
    fun isCopy(messageId: Long): Boolean = messageId in mains

    /** The main video of a post. A post that is not a copy is its own main video. */
    fun mainOf(messageId: Long): Long = mains[messageId] ?: messageId

    fun labelOf(messageId: Long): String? =
        sets[mainOf(messageId)]?.firstOrNull { it.messageId == messageId }?.label

    fun closest(list: List<QualityVariant>, height: Int): QualityVariant? =
        list.minByOrNull { kotlin.math.abs(it.height - height) }

    /** The quality last picked in the player or the download list. */
    fun preferredHeight(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = prefs.getString("label", null)?.removeSuffix("p")?.toIntOrNull() ?: 720
        return prefs.getInt("height", old)
    }

    fun setPreferredHeight(context: Context, height: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("height", height).apply()
    }
}
