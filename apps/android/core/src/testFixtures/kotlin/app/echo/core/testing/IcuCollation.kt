package app.echo.core.testing

import app.echo.core.text.Collation
import com.ibm.icu.text.Collator
import com.ibm.icu.util.ULocale

/** Puts ICU's English collator in [Collation], as the app does with android.icu, so tests order text like Node. */
public object IcuCollation {
    public fun install() {
        val collator = Collator.getInstance(ULocale.ENGLISH)
        Collation.use { a, b -> collator.compare(a, b) }
    }
}
