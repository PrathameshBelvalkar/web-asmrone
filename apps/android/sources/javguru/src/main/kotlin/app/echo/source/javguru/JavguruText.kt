package app.echo.source.javguru

/**
 * A STREAM SB gateway token is the embed's file id written in hex and then reversed (`extension/javguru/token.ts`):
 * `77c6…47a6` → reversed `6a74…6c77` → hex of `jt0slmiufqlw`. The reversed form is what the gateway's `?xr=` takes.
 */
public object JavguruToken {
    private val FILE_ID = Regex("^[a-z0-9]{8,16}$", RegexOption.IGNORE_CASE)
    private val HEX = Regex("^(?:[0-9a-f]{2})+$", RegexOption.IGNORE_CASE)

    /** The token reversed: the value of the gateway's `?xr=`. */
    public fun gatewayValue(token: String): String = token.reversed()

    /** The embed file id a token stands for, or null when the token isn't one. */
    public fun fileIdOf(token: String): String? {
        val hex = gatewayValue(token)
        if (!HEX.matches(hex)) return null
        val id = hex.chunked(2).map { it.toInt(16).toChar() }.joinToString("") // latin1
        return id.takeIf { FILE_ID.matches(it) }
    }
}

/**
 * Undoes Dean Edwards' packer (`eval(function(p,a,c,k,e,d){…}('…',a,c,'…'.split('|'),0,{}))`) by reading its arguments
 * and swapping each word back (`extension/javguru/packer.ts`). The page's code is never run.
 *
 * Node finds the arguments with one regex; on Android a regex over a payload of tens of kilobytes overflows the stack
 * (Java's engine recurses once per repetition), so the same grammar is read by hand here.
 */
public object Packer {
    private val WORD = Regex("[A-Za-z0-9_]+")
    private val ESCAPE = Regex("""\\(['"\\])""")
    private const val START = "eval(function(p,a,c,k,e,"

    /** The unpacked source of the first packed script in [html], or null when there is none. */
    public fun unpack(html: String): String? {
        val start = html.indexOf(START)
        if (start < 0) return null
        val args = findArgs(html, start) ?: return null
        val base = args.base.toBigInteger()
        val count = args.count.toBigInteger()
        if (base < 2.toBigInteger() || base > 62.toBigInteger()) return null
        val words = unescapeJs(args.words).split('|')
        val dictionary = HashMap<String, String>()
        val b = base.toInt()
        var n = 0
        while (n.toBigInteger() < count && n < words.size) {
            val word = words[n]
            if (word.isNotEmpty()) dictionary[encode(n, b)] = word
            n++
        }
        return WORD.replace(unescapeJs(args.payload)) { dictionary[it.value] ?: it.value }
    }

    private class Args(val payload: String, val base: String, val count: String, val words: String)

    /** The leftmost `}('payload',base,count,'words'.split('|')` at or after [from]. */
    private fun findArgs(s: String, from: Int): Args? {
        var i = s.indexOf('}', from)
        while (i >= 0) {
            argsAt(s, i)?.let { return it }
            i = s.indexOf('}', i + 1)
        }
        return null
    }

    private fun argsAt(s: String, at: Int): Args? {
        var i = at + 1
        fun spaces() { while (i < s.length && s[i].isJsSpace()) i++ }
        fun take(c: Char): Boolean = (i < s.length && s[i] == c).also { if (it) i++ }
        fun string(): String? {
            if (!take('\'')) return null
            val begin = i
            while (i < s.length) {
                when (s[i]) {
                    '\\' -> if (i + 1 < s.length) i += 2 else return null
                    '\'' -> return s.substring(begin, i).also { i++ }
                    else -> i++
                }
            }
            return null
        }
        fun digits(): String? {
            val begin = i
            while (i < s.length && s[i] in '0'..'9') i++
            return if (i > begin) s.substring(begin, i) else null
        }
        spaces()
        if (!take('(')) return null
        spaces()
        val payload = string() ?: return null
        spaces(); if (!take(',')) return null; spaces()
        val base = digits() ?: return null
        spaces(); if (!take(',')) return null; spaces()
        val count = digits() ?: return null
        spaces(); if (!take(',')) return null; spaces()
        val words = string() ?: return null
        if (!s.startsWith(".split('|')", i)) return null
        return Args(payload, base, count, words)
    }

    /** JavaScript's `\s`. */
    private fun Char.isJsSpace(): Boolean = this in "\t\n\u000B\u000C\r       　﻿" || this in ' '..' '

    /** The packer's own number encoding: base `a`, with digits past 35 written as `A`–`Z`. */
    private fun encode(n: Int, base: Int): String {
        val rest = n % base
        val digit = if (rest > 35) (rest + 29).toChar().toString() else rest.toString(36)
        return (if (n < base) "" else encode(n / base, base)) + digit
    }

    /** A single-quoted JS string's escapes: `\'`, `\"` and `\\`. */
    private fun unescapeJs(text: String): String = ESCAPE.replace(text) { it.groupValues[1] }
}
