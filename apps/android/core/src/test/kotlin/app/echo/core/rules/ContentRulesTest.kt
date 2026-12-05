package app.echo.core.rules

import app.echo.core.rules.ContentRules.BLOCKED_JAV_TITLE
import app.echo.core.rules.ContentRules.BLOCKED_TITLE
import app.echo.core.rules.ContentRules.BLOCKED_WORD
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContentRulesTest {
    @Test
    fun `blocked words match anywhere, but not Shotaro`() {
        listOf("loli", "Lolibaba", "SHOTA", "shota-kun", "toddler").forEach { assertTrue(BLOCKED_WORD.containsMatchIn(it), it) }
        listOf("Shotaro", "shotaro-san", "love").forEach { assertFalse(BLOCKED_WORD.containsMatchIn(it), it) }
    }

    // Ported from tests/unit/javdatabase.test.ts (BLOCKED_JAV_TITLE).
    @Test
    fun `jav titles also block school roles`() {
        listOf(
            "Schoolgirl After Class",
            "Wearing a School Uniform",
            "Sailor Uniform Special",
            "A JK Story",
            "女子校生の放課後",
        ).forEach { assertTrue(BLOCKED_JAV_TITLE.containsMatchIn(it), it) }
        listOf("Office Lady Overtime", "Female Teacher at the Hot Spring").forEach {
            assertFalse(BLOCKED_JAV_TITLE.containsMatchIn(it), it)
        }
        assertFalse(BLOCKED_TITLE.containsMatchIn("Schoolgirl After Class")) // only the JAV list has it
    }

    @Test
    fun `child words in English, Japanese and Chinese`() {
        listOf("Elementary School Trip", "junior high", "the children", "a kid", "小学生", "幼稚園", "ロリ", "萝莉", "JC")
            .forEach { assertTrue(BLOCKED_TITLE.containsMatchIn(it), it) }
        listOf("kidnapped", "Childish Games", "JCB card", "only").forEach {
            assertFalse(BLOCKED_TITLE.containsMatchIn(it), it)
        }
    }

    @Test
    fun `word boundaries are ASCII-only, as in JavaScript`() {
        // JavaScript: /\bJS\b/ matches "JS女子" because 女 is not an ASCII word character. ICU would not.
        assertTrue(BLOCKED_TITLE.containsMatchIn("JS女子"))
        assertTrue(BLOCKED_JAV_TITLE.containsMatchIn("制服JKの日"))
        assertTrue(BLOCKED_TITLE.containsMatchIn("kidの話"))
        assertFalse(BLOCKED_TITLE.containsMatchIn("JS_x")) // _ is a word character in both
        assertFalse(BLOCKED_JAV_TITLE.containsMatchIn("JK2"))
    }

    @Test
    fun `only real word-boundary escapes are rewritten`() {
        assertEquals("a\\\\b", ContentRules.asciiBoundaries("a\\\\b"))
        assertTrue(Regex(ContentRules.asciiBoundaries("\\bx\\b")).containsMatchIn("-x-"))
        assertFalse(Regex(ContentRules.asciiBoundaries("\\bx\\b")).containsMatchIn("axb"))
    }
}
