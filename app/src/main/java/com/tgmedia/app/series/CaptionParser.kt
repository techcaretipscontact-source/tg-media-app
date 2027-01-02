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
    val isFanDub: Boolean = false,
    val multiAudio: Boolean = false
)

/**
 * Reads the show name, season, episode and quality from a caption, whatever its decoration:
 * "Name S19 Ep20 (413) 720p", "Season ➠ 02", "02x12", "S : 02" and so on. A caption with no
 * episode number (and not marked as a movie) gives null, so nothing is guessed.
 */
object CaptionParser {
    private const val SMALL_CAPS = "ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ"
    private const val PLAIN = "abcdeffghijklmnopqrstuvwyz"

    private val SPACES = Regex("[\\s\\u00A0]+")
    private val LEADING_SYMBOLS = Regex("^[^\\p{L}\\p{N}\\[(]+")
    private val TAGS = Regex("\\[[^\\]\n]*@[^\\]\n]*\\]|@\\w+|https?://\\S+|t\\.me/\\S+")

    // Anything that is not a letter or a digit may sit between a word and its number.
    private const val GAP = "[^\\p{L}\\p{N}]{0,16}"
    private fun rx(p: String) = Regex(p, setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

    private val BOTH = listOf(
        rx("(?<![\\p{L}\\p{N}])S ?(\\d{1,2})[^\\p{L}\\p{N}]{0,8}E(?:P|pisode)?[ ._]?(\\d{1,4})(?!\\d)"),
        rx("^(\\d{1,2})x(\\d{1,4})(?!\\d)")
    )
    // "[02] Season" and "2nd Season" come first, or the next line's number would be taken.
    private val SEASON = listOf(
        rx("(?<!\\d)(\\d{1,2})(?:st|nd|rd|th|\\]) ?season"),
        rx("^(\\d{1,2})(?: ?: ?| )season$"),
        rx("(?<!\\p{L})season(?: no| index)?$GAP(\\d{1,2})(?!\\d)"),
        rx("^ss ?[:=\\-─━_] ?(\\d{1,2})(?!\\d)"),
        rx("^\\[ ?s ?\\] ?(\\d{1,2})(?!\\d)"),
        rx("^s ?[:=\\-─━_] ?(\\d{1,2})(?!\\d)"),
        rx("(?<![\\p{L}\\p{N}])S(\\d{1,2})(?![\\p{L}\\p{N}])")
    )
    private val EPISODE = listOf(
        rx("(?<!\\d)(\\d{1,4})(?:st|nd|rd|th|\\]) ?episode"),
        rx("^(\\d{1,4})(?: ?: ?| )episode$"),
        rx("(?<!\\p{L})(?:episode|ep)(?: no| index)?$GAP(\\d{1,4})(?![\\dp])"),
        rx("(?<![\\p{L}\\p{N}])E(\\d{1,4})(?![\\p{L}\\p{N}])"),
        rx("^e ?[:=\\-─━_] ?(\\d{1,4})(?![\\dp])"),
        rx("^\\[ ?e ?\\] ?(\\d{1,4})(?!\\d)")
    )
    // "02 × 12" or "02.12" alone on a line. Used only when the caption also names a quality.
    private val PAIR = rx("^(\\d{1,2}) ?[×x/|.] ?(\\d{1,4})$")
    // A numbered list such as "01 ─ SEASON", where the number is only the position.
    private val LIST_ITEM = Regex("^\\d{1,2} ?[─\\-] ?(?:season|episode)$", RegexOption.IGNORE_CASE)
    private val DIMENSIONS = Regex("(?<!\\d)(\\d{3,4}) ?[×x] ?(\\d{3,4})(?!\\d)")
    private val QUALITY = Regex("(?<!\\d)(\\d{3,4}) ?p(?![a-z])", RegexOption.IGNORE_CASE)
    private val ABSOLUTE = Regex("\\((\\d{2,5})\\)")
    private val NAME_LINE = Regex(
        "^(?:chapter of )?(?:anime|name|title|series|movie|video)(?: name)? ?(?:[:=━]|:-| - ) ?(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val NAME_ALONE = Regex("^(?:name|title)$", RegexOption.IGNORE_CASE)
    // Where the numbers start on a line that begins with the name.
    private val CUT = Regex(
        "[ ._|\\-\\[(]+(?:S ?\\d{1,2}(?!\\p{L})|S\\d{1,2}E\\d|season\\b|episode\\b|EP? ?\\d|\\d{3,4} ?p\\b)",
        RegexOption.IGNORE_CASE
    )
    private val FIELD = Regex(
        "^(?:ss|season|episode|ep|quality|resolution|audio|language|lang|dub|status|type|video|print|format|hd|fhd|full hd|id|track|edition|version|release|sound|size|tag|official|hindi|s|e|res|aud)\\b|^\\d",
        RegexOption.IGNORE_CASE
    )
    // Headers such as "ANIME RELEASE" or "NEW EPISODE" are made only of these words.
    private val HEADER_WORDS = (
        "anime release new update episode drop log file card pulse hd post video info information data " +
            "station zone premiere alert time for now available fresh incoming is here media express stream " +
            "feed notice catalog moments corner book digital hub collection world arena universe empire " +
            "store download final next level quality watch enjoy thanks joining the don t miss it details " +
            "flix lover hindi dub of and"
        ).split(" ").toSet()
    // "unfficial" is how some channels actually spell it.
    private val FAN_DUB = Regex("fan ?-?dub|un-?o?fficial|hq ?-?dub|dub(?:bed)? ?by", RegexOption.IGNORE_CASE)
    private val NOT_A_NAME = Regex("powered by|\\bjoin\\b|dub(?:bed)? ?by", RegexOption.IGNORE_CASE)
    private val LANGUAGES = Regex("\\b(hindi|tamil|telugu|english|eng|japanese|jap|bengali|malayalam|kannada)\\b", RegexOption.IGNORE_CASE)
    private val MULTI = Regex("(multi|dual) ?-?audio", RegexOption.IGNORE_CASE)
    private val MOVIE = Regex("^(?:type ?[:\\-] ?movie|movie(?: name)? ?[:\\-])", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

    // "(S- 01)" or "Season 2" at the end of a name.
    private val SEASON_TAG = Regex(
        "(?<![\\p{L}'\u2019])[\\(\\[]? ?(?:season|s) ?[-:.]? ?(\\d{1,2}) ?[\\)\\]]?$",
        RegexOption.IGNORE_CASE
    )
    private val DECORATION = Regex("[\\p{So}\u2022\uFE0F\u200D\u20E3]+")

    /** A show name without ticks, emoji, a season tag or a stray bracket. */
    fun tidy(raw: String): String = strip(raw).replace(SEASON_TAG, "").trim(*EDGES)

    private val EDGES = charArrayOf(' ', '-', '.', '_', '|', ':', '*', ',', '「', '」', '『', '』', '【', '】')

    private fun strip(raw: String): String {
        var name = raw.replace(DECORATION, " ").replace(SPACES, " ").trim(*EDGES)
        for ((open, close) in listOf('(' to ')', '[' to ']')) {
            if (name.count { it == open } != name.count { it == close }) {
                name = name.replace(open.toString(), "").replace(close.toString(), "").trim(*EDGES)
            }
        }
        return name
    }

    private fun seasonIn(raw: String): Int? = SEASON_TAG.find(strip(raw))?.groupValues?.get(1)?.toInt()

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
        val name = tidy(raw)
        // A name written only in small capitals has no capital letters left, so add them.
        if (name.any { it.isUpperCase() }) return name
        return name.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
    }

    private fun find(patterns: List<Regex>, text: String): MatchResult? =
        patterns.firstNotNullOfOrNull { it.find(text) }

    private fun isHeader(line: String): Boolean =
        line.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }.all { it in HEADER_WORDS }

    private fun nameIn(lines: List<String>): String {
        for ((i, line) in lines.withIndex()) {
            val value = NAME_LINE.find(line)?.groupValues?.get(1)
                ?: if (NAME_ALONE.matches(line.trim(' ', ':'))) lines.getOrNull(i + 1) else null
            if (value != null && value.any { it.isLetter() } && !QUALITY.containsMatchIn(value)) return value
        }
        for (line in lines) {
            if (NOT_A_NAME.containsMatchIn(line) || FIELD.containsMatchIn(line)) continue
            val head = CUT.find(line)?.let { line.substring(0, it.range.first) } ?: line
            if (head.any { it.isLetter() } && !isHeader(head)) return head
        }
        return ""
    }

    /** "S E A S O N  0 2" becomes "SEASON 02". */
    private fun joinSpaced(line: String): String {
        val tokens = line.trim().split(SPACES)
        if (tokens.size < 6 || tokens.any { it.length != 1 }) return line
        return line.trim().split(Regex("[\\s\\u00A0]{2,}")).joinToString(" ") { it.replace(SPACES, "") }
    }

    fun parse(caption: String): ParsedCaption? {
        val lines = plain(caption).replace(TAGS, " ").lines()
            .map { joinSpaced(it) }
            .map { it.replace(SPACES, " ").replace(LEADING_SYMBOLS, "").trim() }
            .filter { line -> line.any { it.isLetterOrDigit() } && !LIST_ITEM.matches(line) }
        if (lines.isEmpty()) return null
        val text = lines.joinToString("\n")

        val movie = MOVIE.containsMatchIn(text)
        val both = find(BOTH, text)
        var season = both?.groupValues?.get(1)?.toInt() ?: find(SEASON, text)?.groupValues?.get(1)?.toInt()
        var found = both?.groups?.get(2) ?: find(EPISODE, text)?.groups?.get(1)

        // A list such as "480p / 720p / 1080p" says nothing about this file.
        var sizes = QUALITY.findAll(text).map { it.groupValues[1].toInt() }.toSet()
        if (sizes.isEmpty()) {
            sizes = DIMENSIONS.findAll(text)
                .map { minOf(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.toSet()
        }
        val quality = sizes.singleOrNull() ?: if (sizes.isEmpty() && text.contains("4k", ignoreCase = true)) 2160 else null

        if (found == null && season == null && quality != null) {
            PAIR.find(text)?.let {
                season = it.groupValues[1].toInt()
                found = it.groups[2]
            }
        }
        val episode = found?.value?.toInt()
        if (!movie && episode == null) return null

        // "(413)" right after the episode is the number counted from the very first one.
        val absolute = found?.let { ABSOLUTE.find(text.substring(it.range.last + 1).take(10))?.groupValues?.get(1)?.toInt() }
        val raw = nameIn(lines)
        val languages = LANGUAGES.findAll(text).map { it.value.lowercase().take(3) }.toSet()
        return ParsedCaption(
            cleanName(raw),
            if (movie) null else season ?: seasonIn(raw) ?: 1,
            if (movie) null else episode,
            if (movie) null else absolute,
            quality, movie, FAN_DUB.containsMatchIn(plain(caption)),
            MULTI.containsMatchIn(text) || languages.size > 1
        )
    }

    /** The name to show instead of a long caption. A caption that cannot be read stays as it is. */
    fun displayName(caption: String): String = parse(caption)?.show ?: caption
}
