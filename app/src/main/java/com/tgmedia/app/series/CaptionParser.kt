package com.tgmedia.app.series

import java.text.Normalizer

/** What a video caption says. [show] is empty when the caption has numbers but no name. */
data class ParsedCaption(
    val show: String,
    val season: Int?,
    val episode: Int?,
    val absolute: Int?,
    val quality: Int?,
    val isMovie: Boolean = false,
    val isFanDub: Boolean = false
)

/**
 * Reads two caption styles: one line ("Naruto Shippuden S19 Ep20 (413) 720p") and a list of
 * "Season: 01" lines. Anything it cannot read gives null, so nothing is guessed.
 */
object CaptionParser {
    private const val SMALL_CAPS = "ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ"
    private const val PLAIN = "abcdeffghijklmnopqrstuvwyz"

    private val SPACES = Regex("[\\s\\u00A0]+")
    private val LEADING_SYMBOLS = Regex("^[^\\p{L}\\p{N}\\[(]+")
    private val NAME_LINE = Regex("^(?:anime|name|title|series|movie)(?: name)? ?(?::-|:) ?(.+)$", RegexOption.IGNORE_CASE)
    private val KEY_LINE = Regex(
        "^(season|episodes?|quality|language|audio(?: track)?|type|genres?) ?(?::-|[:\\-–=])[:\\- ]*(.*)$",
        RegexOption.IGNORE_CASE
    )
    private val ONE_LINE = Regex(
        "^(.+?)[ ._\\-|]+S ?(\\d{1,3})[ ._\\-]*E(?:P|pisode)? ?(\\d{1,4})(?!\\d)(?: ?\\((\\d{1,5})\\))?(.*)$",
        RegexOption.IGNORE_CASE
    )
    private val SEASON_EPISODE = Regex("S ?(\\d{1,3}) ?E(?:P)? ?(\\d{1,4})", RegexOption.IGNORE_CASE)
    private val QUALITY = Regex("(?<!\\d)(\\d{3,4}) ?p(?![a-z])", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("\\d{1,4}")
    // "unfficial" is how some channels actually spell it.
    private val FAN_DUB = Regex("fan ?-?dub|un-?o?fficial|hq ?-?dub|dub(?:bed)? ?by", RegexOption.IGNORE_CASE)
    private val NOT_A_NAME = Regex("@|https?:|t\\.me/|\\bjoin\\b|powered by|dub(?:bed)? ?by", RegexOption.IGNORE_CASE)

    /** Turns decorated letters (bold, italic, small capitals) into plain ones. */
    private fun plain(text: String): String {
        val n = Normalizer.normalize(text, Normalizer.Form.NFKC)
        return buildString {
            for (c in n) {
                val i = SMALL_CAPS.indexOf(c)
                append(if (i >= 0) PLAIN[i] else c)
            }
        }
    }

    private fun cleanName(raw: String): String {
        val name = raw.trim(' ', '-', '.', '_', '|', ':', '*')
        // A name written only in small capitals has no capital letters left, so add them.
        if (name.any { it.isUpperCase() }) return name
        return name.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
    }

    fun parse(caption: String): ParsedCaption? {
        val whole = plain(caption)
        val lines = whole.lines()
            .map { it.replace(SPACES, " ").replace(LEADING_SYMBOLS, "").trim() }
            .filter { line -> line.any { it.isLetterOrDigit() } }
        if (lines.isEmpty()) return null
        val fan = FAN_DUB.containsMatchIn(whole)

        var name = ""
        var season: Int? = null
        var episode: Int? = null
        var quality: Int? = null
        var movie = false
        var keys = 0
        for (line in lines) {
            val named = NAME_LINE.find(line)
            val key = KEY_LINE.find(line)
            if (named != null) {
                name = named.groupValues[1]
            } else if (key != null) {
                keys++
                val field = key.groupValues[1].lowercase()
                val value = key.groupValues[2]
                val both = SEASON_EPISODE.find(value)
                when {
                    both != null -> {
                        season = both.groupValues[1].toInt()
                        episode = both.groupValues[2].toInt()
                    }
                    field == "season" -> season = NUMBER.find(value)?.value?.toInt()
                    field.startsWith("episode") -> episode = NUMBER.find(value)?.value?.toInt()
                    field == "quality" -> quality = QUALITY.find(value)?.groupValues?.get(1)?.toInt()
                        ?: if (value.contains("4k", ignoreCase = true)) 2160 else null
                    field == "type" -> movie = value.contains("movie", ignoreCase = true)
                }
            } else if (keys == 0 && name.isEmpty() && !NOT_A_NAME.containsMatchIn(line)) {
                // The name is the first free line above the list.
                name = line
            }
        }

        // No list, or a list without the numbers: they may be on the first line.
        if (keys == 0 || (!movie && episode == null)) {
            val first = lines.first()
            if (KEY_LINE.containsMatchIn(first)) return null
            val m = ONE_LINE.find(first) ?: return null
            val show = cleanName(m.groupValues[1])
            if (show.isEmpty()) return null
            return ParsedCaption(
                show, m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toIntOrNull(),
                QUALITY.find(m.groupValues[5])?.groupValues?.get(1)?.toIntOrNull() ?: quality, false, fan
            )
        }
        if (!movie && episode == null) return null
        return ParsedCaption(
            cleanName(name),
            if (movie) null else season ?: 1,
            if (movie) null else episode,
            null, quality, movie, fan
        )
    }

    /** The name to show instead of a long caption. A caption that cannot be read stays as it is. */
    fun displayName(caption: String): String = parse(caption)?.show ?: caption
}
