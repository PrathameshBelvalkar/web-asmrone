package app.echo.services.hanime

/**
 * Finding a Hanime title's episode page on hentaibros.net (docs/HANIME.md §12.3; `services/hanime/stream-match.ts`).
 * The two sites spell titles differently (`boku-ni-sefure-ga-dekita-riyuu-3` and
 * `boku-ni-sexfriend-ga-dekita-riyuu-episode-3`), so names are compared as sets of words, and the episode number must
 * be the same. Tuned on the whole catalog on 2026-11-17: at 0.6, 2,322 of 3,462 titles find a page, and every match
 * checked between 0.6 and 0.75 was right; below 0.6 they weren't.
 */
public object StreamMatch {
    /** The least similarity accepted. */
    public const val MATCH_THRESHOLD: Double = 0.6

    /** One name containing the other whole (an added or dropped subtitle) counts this much. */
    private const val CONTAINED = 0.85
    private const val MIN_JOINED = 6

    /** Words that say nothing about which title it is. */
    private val NOISE = setOf(
        "the", "animation", "motion", "anime", "ova", "episode", "ep", "season", "no", "a", "of", "to", "wa", "ga", "wo",
        "ni", "de", "and",
    )

    public class StreamPost(
        public val slug: String,
        public val words: Set<String>,
        /** The words run together, for the containment check. */
        public val joined: String,
        /** The `-episode-N` number; null for a post without one (a one-off). */
        public val episode: Int?,
    )

    public interface MatchableTitle {
        public val slug: String
        public val name: String
        public val altTitles: List<String>
    }

    private val NOT_WORD = Regex("[^a-z0-9]+")
    private val SPLIT_EPISODE = Regex("^(.*?)(?:\\s+(?:ep|episode))?\\s+(\\d{1,3})$")
    private val POST_EPISODE = Regex("^(.+?)-episode-(\\d+)(?:-\\d+)?$")
    private val LETTER = Regex("[a-z]")

    private fun words(s: String): List<String> = s.lowercase().replace(NOT_WORD, " ").split(' ').filter { it.isNotEmpty() }

    private class Split(val base: String, val episode: Int?)

    /** `Name 3`, `Name ep 3`, `Name episode 3` → the name and 3. */
    private fun splitEpisode(s: String): Split {
        val text = words(s).joinToString(" ")
        val match = SPLIT_EPISODE.find(text) ?: return Split(text, null)
        return Split(match.groupValues[1], match.groupValues[2].toInt())
    }

    /** A post slug, ready to compare: `can-can-bunny-episode-2` → {can, bunny}, 2. */
    public fun streamPost(slug: String): StreamPost {
        val match = POST_EPISODE.find(slug)
        val base = match?.groupValues?.get(1) ?: slug
        val w = words(base).filter { it !in NOISE }
        return StreamPost(slug, w.toSet(), w.joinToString(""), match?.groupValues?.get(2)?.toInt())
    }

    /** The posts grouped by the episode they count as (no number counts as 1), keeping their order. */
    public class PostIndex(public val posts: List<StreamPost>) {
        internal val byEpisode: Map<Int, List<StreamPost>> = posts.groupBy { it.episode ?: 1 }
    }

    private class Base(val words: Set<String>, val joined: String)

    /**
     * The post that best matches the title, or null when none reaches [MATCH_THRESHOLD]. The title's episode comes
     * from its slug or name; a title or post without a number counts as episode 1.
     */
    public fun matchPost(title: MatchableTitle, posts: PostIndex): StreamPost? {
        val own = listOf(title.slug.replace('-', ' '), title.name)
        val episode = own.mapNotNull { splitEpisode(it).episode }.minOrNull() ?: 1
        val bases = (own + title.altTitles)
            .map { splitEpisode(it).base }
            .filter { LETTER.containsMatchIn(it) }
            .map { b -> words(b).filter { it !in NOISE } }
            .filter { it.isNotEmpty() }
            .map { Base(it.toSet(), it.joinToString("")) }

        var best: StreamPost? = null
        var bestScore = 0.0
        for (post in posts.byEpisode[episode].orEmpty()) {
            for (base in bases) {
                val shared = base.words.count { it in post.words }
                val union = base.words.size + post.words.size - shared
                var score = if (union == 0) 0.0 else shared.toDouble() / union
                if (base.joined.length >= MIN_JOINED && post.joined.length >= MIN_JOINED &&
                    (base.joined in post.joined || post.joined in base.joined)
                ) {
                    score = maxOf(score, CONTAINED)
                }
                if (score > bestScore) {
                    bestScore = score
                    best = post
                }
            }
        }
        return if (bestScore >= MATCH_THRESHOLD) best else null
    }

    public fun matchPost(title: MatchableTitle, posts: List<StreamPost>): StreamPost? = matchPost(title, PostIndex(posts))
}
