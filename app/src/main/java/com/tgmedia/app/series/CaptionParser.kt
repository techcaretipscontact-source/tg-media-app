package com.tgmedia.app.series

/** What a caption such as "Naruto Shippuden  S19  Ep20 (413)  720p" says about a video. */
data class ParsedCaption(
    val show: String,
    val season: Int,
    val episode: Int,
    val absolute: Int?,
    val quality: Int?
)

object CaptionParser {
    private val SPACES = Regex("[\\s\\u00A0]+")
    private val EPISODE = Regex(
        "^(.+?)[ ._\\-|]+S ?(\\d{1,3})[ ._\\-]*E(?:P|pisode)? ?(\\d{1,4})(?!\\d)(?: ?\\((\\d{1,5})\\))?(.*)$",
        RegexOption.IGNORE_CASE
    )
    private val QUALITY = Regex("(?<!\\d)(\\d{3,4}) ?p(?![a-z])", RegexOption.IGNORE_CASE)

    /** Null when the first line has no show name with a season and episode number. */
    fun parse(caption: String): ParsedCaption? {
        val line = caption.lineSequence().map { it.replace(SPACES, " ").trim() }
            .firstOrNull { it.isNotEmpty() } ?: return null
        val m = EPISODE.find(line) ?: return null
        val show = m.groupValues[1].trim(' ', '-', '.', '_', '|', ':')
        if (show.isEmpty()) return null
        return ParsedCaption(
            show = show,
            season = m.groupValues[2].toInt(),
            episode = m.groupValues[3].toInt(),
            absolute = m.groupValues[4].toIntOrNull(),
            quality = QUALITY.find(m.groupValues[5])?.groupValues?.get(1)?.toIntOrNull()
        )
    }
}
