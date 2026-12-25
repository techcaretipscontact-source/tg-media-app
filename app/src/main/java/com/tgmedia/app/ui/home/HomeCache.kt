package com.tgmedia.app.ui.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One title on the saved Home. No picture is ever saved. */
data class CachedCard(val title: String, val subtitle: String, val kind: String, val badge: String = "")

/** What Home looked like the last time it loaded with internet: titles and their places only. */
data class CachedHome(
    val featured: List<CachedCard>,
    val latest: List<CachedCard>,
    val series: List<CachedCard>,
    val movies: List<CachedCard>,
    val fandubs: List<CachedCard>
)

object HomeCache {
    private const val PREFS = "home_cache"
    private const val KEY = "home"

    fun save(context: Context, home: CachedHome) {
        val o = JSONObject()
        o.put("featured", toJson(home.featured))
        o.put("latest", toJson(home.latest))
        o.put("series", toJson(home.series))
        o.put("movies", toJson(home.movies))
        o.put("fandubs", toJson(home.fandubs))
        prefs(context).edit().putString(KEY, o.toString()).apply()
    }

    fun load(context: Context): CachedHome? {
        val raw = prefs(context).getString(KEY, null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            CachedHome(
                featured = fromJson(o.getJSONArray("featured")),
                latest = fromJson(o.getJSONArray("latest")),
                series = fromJson(o.getJSONArray("series")),
                movies = fromJson(o.getJSONArray("movies")),
                fandubs = fromJson(o.getJSONArray("fandubs"))
            )
        }.getOrNull()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun toJson(list: List<CachedCard>): JSONArray {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject().put("t", c.title).put("s", c.subtitle).put("k", c.kind).put("b", c.badge)
            )
        }
        return arr
    }

    private fun fromJson(arr: JSONArray): List<CachedCard> = (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        CachedCard(o.optString("t"), o.optString("s"), o.optString("k"), o.optString("b"))
    }
}
