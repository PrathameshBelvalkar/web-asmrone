package app.echo.core.update

/**
 * An app version, `MAJOR.MINOR.PATCH` with an optional `-beta.N` style suffix (`1.2.0-beta.1`). Ordered like semver:
 * by the numbers, then a pre-release sorts before the release with the same numbers (`1.2.0-beta.2 < 1.2.0`).
 */
public data class AppVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }).let { if (it != 0) return it }
        return when {
            preRelease == other.preRelease -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> comparePreRelease(preRelease, other.preRelease)
        }
    }

    override fun toString(): String = "$major.$minor.$patch" + (preRelease?.let { "-$it" } ?: "")

    public companion object {
        private val pattern = Regex("""^v?(\d{1,4})\.(\d{1,4})\.(\d{1,4})(?:-([0-9A-Za-z.-]+))?$""")

        /** `1.2.3`, `v1.2.3` or `1.2.3-beta.1`; null for anything else. */
        public fun parse(text: String): AppVersion? {
            val m = pattern.matchEntire(text.trim()) ?: return null
            val (major, minor, patch, pre) = m.destructured
            return AppVersion(major.toInt(), minor.toInt(), patch.toInt(), pre.ifEmpty { null })
        }

        /** Dot-separated identifiers: numbers compare as numbers and sort before words (`beta.2 < beta.10 < rc`). */
        private fun comparePreRelease(a: String, b: String): Int {
            val x = a.split('.')
            val y = b.split('.')
            for (i in 0 until minOf(x.size, y.size)) {
                val nx = x[i].toIntOrNull()
                val ny = y[i].toIntOrNull()
                val c = when {
                    nx != null && ny != null -> nx.compareTo(ny)
                    nx != null -> -1
                    ny != null -> 1
                    else -> x[i].compareTo(y[i])
                }
                if (c != 0) return c
            }
            return x.size.compareTo(y.size)
        }
    }
}
