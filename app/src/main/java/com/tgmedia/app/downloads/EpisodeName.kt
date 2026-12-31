package com.tgmedia.app.downloads

import com.tgmedia.app.series.EpisodeBadge

private val LEADING_NUMBER = Regex("^(?:S(\\d+) )?(?:E|EP )(\\d+)(?: \\((\\d+)\\))?(?: · |$)")

/** "S1 E6 · name", or only the number when there is no name. */
fun episodeName(label: String?, name: String): String {
    val clean = name.trim()
    return when {
        label == null -> clean.ifBlank { "Video" }
        clean.isBlank() || clean == label -> label
        else -> label + " · " + clean
    }
}

/** The name shown for a saved episode. Works offline, because the number is saved in the title. */
fun DownloadEntry.displayName(badge: EpisodeBadge?, editedTitle: String?): String {
    val saved = LEADING_NUMBER.find(title)
    val savedName = if (saved != null) title.substring(saved.range.last + 1) else title
    val label = badge?.label()
        ?: saved?.value?.removeSuffix(" · ")
        ?: if (episodeOrder >= 0) "EP " + (episodeOrder + 1) else null
    return episodeName(label, editedTitle?.takeIf { it.isNotBlank() } ?: savedName)
}

/** Season and episode number read back from a saved title, for when there is no internet. */
fun numberFromTitle(title: String): Pair<Int?, Int>? {
    val m = LEADING_NUMBER.find(title) ?: return null
    val episode = m.groupValues[2].toIntOrNull() ?: return null
    return Pair(m.groupValues[1].toIntOrNull(), episode)
}

/** The total episode number, "(413)", read back from a saved title. */
fun absoluteFromTitle(title: String): Int? = LEADING_NUMBER.find(title)?.groupValues?.get(3)?.toIntOrNull()
