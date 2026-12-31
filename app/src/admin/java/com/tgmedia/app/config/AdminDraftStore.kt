package com.tgmedia.app.config

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Keeps the draft on the phone, so closing the app does not lose the edits. */
internal object DraftStore {
    private const val PREFS = "admin_draft"
    private const val KEY = "draft"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        File(context.filesDir, "draft_images").deleteRecursively()
    }

    /** A picked picture is moved out of the cache, which the phone may empty at any time. */
    fun keepImage(context: Context, path: String): String {
        val dir = File(context.filesDir, "draft_images").apply { mkdirs() }
        val source = File(path)
        val target = File(dir, source.name)
        source.copyTo(target, overwrite = true)
        source.delete()
        return target.absolutePath
    }

    fun save(context: Context, draft: Draft) {
        val groups = JSONArray()
        for (g in draft.groups) {
            val eps = JSONArray()
            for (e in g.episodes) {
                val qs = JSONArray()
                e.qualities.forEach { qs.put(JSONObject().put("id", it.id).put("q", it.label).put("h", it.height)) }
                eps.put(
                    JSONObject().put("main", e.main).put("s", e.season).put("e", e.episode).put("a", e.absolute)
                        .put("qs", qs).put("info", e.info).put("title", e.title).put("thumb", e.thumbPath)
                        .put("clear", e.clearThumb)
                )
            }
            groups.put(
                JSONObject().put("sid", g.sid).put("name", g.name).put("kind", g.kind).put("eps", eps)
                    .put("new", g.isNew).put("dirty", g.dirty).put("skip", g.skipped)
                    .put("coverId", g.coverFileId).put("cover", g.coverPath).put("merged", JSONArray(g.merged))
                    .put("baseName", g.baseName).put("base", JSONArray(g.baseEpisodes))
            )
        }
        val o = JSONObject().put("groups", groups).put("report", draft.report)
        prefs(context).edit().putString(KEY, o.toString()).apply()
    }

    fun load(context: Context): Draft? {
        val raw = prefs(context).getString(KEY, null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            Draft(o.getJSONArray("groups").objects().map { g ->
                DraftGroup(
                    sid = g.getString("sid"),
                    name = g.getString("name"),
                    kind = g.getString("kind"),
                    episodes = g.getJSONArray("eps").objects().map { e ->
                        DraftEpisode(
                            main = e.getLong("main"),
                            season = e.number("s"),
                            episode = e.number("e"),
                            absolute = e.number("a"),
                            qualities = e.getJSONArray("qs").objects().map {
                                DraftQuality(it.getLong("id"), it.getString("q"), it.getInt("h"))
                            },
                            info = e.getString("info"),
                            title = e.text("title"),
                            thumbPath = e.text("thumb"),
                            clearThumb = e.getBoolean("clear")
                        )
                    },
                    isNew = g.getBoolean("new"),
                    dirty = g.getBoolean("dirty"),
                    skipped = g.getBoolean("skip"),
                    coverFileId = g.getInt("coverId"),
                    coverPath = g.text("cover"),
                    merged = g.getJSONArray("merged").let { a -> (0 until a.length()).map { a.getString(it) } },
                    baseName = g.getString("baseName"),
                    baseEpisodes = g.getJSONArray("base").let { a -> (0 until a.length()).map { a.getLong(it) } }
                )
            }, o.getString("report"))
        }.getOrNull()
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.number(key: String): Int? = if (has(key)) getInt(key) else null
    private fun JSONObject.text(key: String): String? = if (has(key)) getString(key) else null
}
