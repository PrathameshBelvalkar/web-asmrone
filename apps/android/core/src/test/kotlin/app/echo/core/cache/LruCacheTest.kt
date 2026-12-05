package app.echo.core.cache

import app.echo.core.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class LruCacheTest {
    // Ported from tests/unit/stores.test.ts › LruCache.
    @Test
    fun `evicts the least recently used entry`() {
        val cache = LruCache<String, Int>(2)
        cache["a"] = 1
        cache["b"] = 2
        assertEquals(1, cache["a"]) // a is now most recent
        cache["c"] = 3
        assertFalse(cache.has("b"))
        assertEquals(1, cache["a"])
        assertEquals(3, cache["c"])
    }

    @Test
    fun `rejects a non-positive size`() {
        assertFailsWith<IllegalArgumentException> { LruCache<String, Int>(0) }
    }

    @Test
    fun `setting a key again makes it the most recent`() {
        val cache = LruCache<String, Int>(2)
        cache["a"] = 1
        cache["b"] = 2
        cache["a"] = 10
        cache["c"] = 3
        assertFalse(cache.has("b"))
        assertEquals(10, cache["a"])
        assertEquals(2, cache.size)
    }

    @Test
    fun `ttl cache serves an entry only while it is younger than the ttl asked for`() {
        var now = 1_000L
        val cache = TtlCache<String, String>(10, Clock { now })
        cache.put("page", "html")
        now += 299
        assertEquals("html", cache.get("page", ttlMs = 300))
        now += 1
        assertNull(cache.get("page", ttlMs = 300)) // now - at == ttl is stale, as in freshCopy()
        assertEquals("html", cache.get("page", ttlMs = 3_600_000)) // another kind of page, longer ttl
    }

    @Test
    fun `ttl cache is bounded`() {
        val cache = TtlCache<Int, Int>(2, Clock { 0 })
        (1..3).forEach { cache.put(it, it) }
        assertNull(cache.get(1, Long.MAX_VALUE))
        assertEquals(2, cache.size)
    }
}
