package app.echo.core.text

import java.text.Collator
import java.util.Locale

/**
 * Locale-aware string order, as Node's `localeCompare` and `Intl.Collator('en')`, which use ICU. The JVM's own
 * `java.text.Collator` orders some text differently (Japanese long vowels, for one), so the app plugs in Android's
 * ICU collator at start (`android.icu.text.Collator`) and the tests plug in ICU4J; both then match Node.
 */
public object Collation {
    @Volatile private var comparator: Comparator<String> = javaCollator()

    /** Uses [comparator] (an ICU English collator) for every locale-aware comparison from now on. */
    public fun use(comparator: Comparator<String>) {
        this.comparator = comparator
    }

    /** `a.localeCompare(b)` (en). */
    public fun compare(a: String, b: String): Int = comparator.compare(a, b).coerceIn(-1, 1)

    private fun javaCollator(): Comparator<String> = Collator.getInstance(Locale.ENGLISH).let { c -> Comparator { a, b -> c.compare(a, b) } }
}
