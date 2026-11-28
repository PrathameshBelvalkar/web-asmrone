package app.echo.source.asmrone

import app.echo.core.model.music.Lyric
import app.echo.core.model.music.LyricLine
import app.echo.core.translation.moveFirstGroupToEnd

/** LRC and WebVTT subtitle files → timed lines (`extension/asmrone/lyrics/parse.ts`). */
public object LyricsParser {
    private val LRC_TIMESTAMP = Regex("""\[(\d{2}):(\d{2})\.(\d{2})]""")
    private val LRC_ANY = Regex("""\[\d{2}:\d{2}\.\d{2}]""")
    private val LINE_BREAK = Regex("\r\n|\n|\r")
    private val DIGITS = Regex("^\\d+$")
    private val SPACES = Regex("\\s+")

    /** LRC when the text starts with `[` and has an LRC timestamp; WebVTT otherwise. Untranslated. */
    public fun parse(text: String): List<LyricLine> {
        val isLrc = text.trimStart().startsWith("[") && LRC_ANY.containsMatchIn(text)
        return if (isLrc) parseLrc(text) else parseWebVtt(text)
    }

    /** LRC: one or more leading timestamps per line; each timestamp gets the same text. */
    public fun parseLrc(text: String): List<LyricLine> {
        data class Item(val text: String, val startTime: Long, var endTime: Long)
        val items = mutableListOf<Item>()
        for (raw in text.split(LINE_BREAK)) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val matches = LRC_TIMESTAMP.findAll(line).toList()
            if (matches.isEmpty()) continue
            val last = matches.last()
            val textStart = last.range.last + 1
            val content = if (textStart < line.length) line.substring(textStart) else ""
            for (m in matches) {
                val (min, sec, cs) = m.destructured
                val start = (min.toLong() * 60 + sec.toLong()) * 1000 + cs.toLong() * 10
                if (content.isNotEmpty()) items += Item(content, start, start + 5000)
            }
        }
        // Each line ends where the next one starts (the last keeps start + 5 s).
        for (i in 0 until items.size - 1) items[i].endTime = items[i + 1].startTime
        return items.map { LyricLine(it.text, it.startTime, it.endTime) }
    }

    /** WebVTT cues. Cue settings after the end time ("align:start") are ignored; the Kotlin parser failed on them. */
    public fun parseWebVtt(text: String): List<LyricLine> {
        val all = text.split(LINE_BREAK)
        val content = if (all.isNotEmpty() && all[0].trim() == "WEBVTT") all.drop(1) else all
        val items = mutableListOf<LyricLine>()
        var timing: Pair<Long, Long>? = null
        var cue = mutableListOf<String>()
        fun flush() {
            val t = timing
            if (t != null && cue.isNotEmpty()) items += LyricLine(cue.joinToString("\n").trim(), t.first, t.second)
            timing = null
            cue = mutableListOf()
        }
        for (raw in content) {
            val line = raw.trim()
            when {
                line.isEmpty() -> if (timing != null && cue.isNotEmpty()) flush()
                "-->" in line -> timing = parseTimestamp(line)
                !DIGITS.matches(line) && timing != null -> cue += line
            }
        }
        if (timing != null && cue.isNotEmpty()) flush()
        return items
    }

    private fun parseTimestamp(line: String): Pair<Long, Long> {
        val parts = line.split("-->")
        require(parts.size == 2) { "Invalid timestamp format: $line" }
        val start = parseTimeToMillis(parts[0].trim())
        // Keep only the time; anything after whitespace is a cue setting.
        val end = parts[1].trim().split(SPACES).first()
        return start to parseTimeToMillis(end)
    }

    /** HH:MM:SS.mmm or MM:SS.mmm. Missing or short millisecond parts are padded. */
    public fun parseTimeToMillis(time: String): Long {
        val parts = time.split(":")
        require(parts.size in 2..3) { "Invalid time format: $time" }
        val hours = if (parts.size == 3) toInt(parts[0]) else 0
        val minutes = if (parts.size == 3) toInt(parts[1]) else toInt(parts[0])
        val last = if (parts.size == 3) parts[2] else parts[1]
        val seconds = toInt(last.substringBefore('.'))
        val millis = if ('.' in last) toInt(last.substringAfter('.').substringBefore('.').padEnd(3, '0').take(3)) else 0
        return (hours * 3600L + minutes * 60L + seconds) * 1000 + millis
    }

    private fun toInt(text: String): Int {
        require(DIGITS.matches(text)) { "Invalid number in time: $text" }
        return text.toInt()
    }

    /** Timed lyrics, each line translated (`translateTimed`); untranslated when [translations] is null. */
    public fun timed(lines: List<LyricLine>, translations: Map<String, String>?): Lyric = Lyric.Timed(
        lines.map { l ->
            val text = translations?.get(l.text)?.let(::moveFirstGroupToEnd) ?: l.text
            LyricLine(text, l.startTime, l.endTime)
        },
        fillTimeGaps = true,
    )
}
