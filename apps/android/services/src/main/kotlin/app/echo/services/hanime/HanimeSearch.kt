package app.echo.services.hanime

import java.text.Normalizer
import java.util.Locale

/**
 * Search over the catalog in memory (docs/HANIME.md §7; `services/hanime/search-index.ts`). About 3,500 titles: each
 * query looks at every title, which takes about a millisecond, so there is no inverted index to keep.
 */
public object HanimeSearch {
    private val MARKS = Regex("[\\u0300-\\u036f]")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

    /** Japanese, Chinese and Korean: no spaces between words, so these are matched anywhere. */
    private val CJK = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff\\uac00-\\ud7af]")

    /** Lower-case, full-width → normal, accents removed, punctuation → spaces. */
    public fun normalise(text: String): String {
        val nfkd = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "")
        return Normalizer.normalize(nfkd, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(NOT_WORD, " ").trim()
    }

    /** One field of a title, ready for matching. [compact] is the text without spaces, for CJK matching. */
    public class Field(public val words: List<String>, public val compact: String)

    public fun field(text: String): Field {
        val norm = normalise(text)
        return Field(if (norm.isEmpty()) emptyList() else norm.split(' '), norm.replace(" ", ""))
    }

    /** The query's words. */
    public fun queryTokens(q: String): List<String> = normalise(q).let { if (it.isEmpty()) emptyList() else it.split(' ') }

    /** A Latin word matches the start of a word; a CJK word matches anywhere. */
    public fun fieldHas(f: Field, token: String): Boolean =
        if (CJK.containsMatchIn(token)) token in f.compact else f.words.any { it.startsWith(token) }

    public interface Searchable {
        public val name: Field

        /** Other-language titles and the studio. */
        public val other: Field
        public val tags: Field
        public val nameNorm: String
        public val slug: String
        public val views: Long
    }

    /**
     * How well a title matches, or 0 when some word of the query matches nowhere. A word found in the name counts
     * most, then other titles and the studio, then the tags. The whole name being the query, or starting with it,
     * counts above everything else.
     */
    public fun score(item: Searchable, tokens: List<String>, qNorm: String): Int {
        if (tokens.isEmpty()) return 0
        var total = 0
        for (token in tokens) {
            total += when {
                fieldHas(item.name, token) -> 300
                fieldHas(item.other, token) -> 200
                fieldHas(item.tags, token) -> 100
                else -> return 0
            }
        }
        if (item.nameNorm == qNorm || item.slug == qNorm.replace(' ', '-')) {
            total += 2000
        } else if (item.nameNorm.startsWith(qNorm)) {
            total += 1000
        }
        return total
    }
}
