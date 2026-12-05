package app.echo.core.cache

import app.echo.core.Clock

/**
 * A bounded map that evicts the least recently used entry; `get` and `set` count as use
 * (`lib/lru-cache.ts`). Thread-safe: Kotlin callers run on several threads, Node's on one.
 */
public open class LruCache<K : Any, V : Any>(private val maxSize: Int) {
    init {
        require(maxSize >= 1) { "maxSize must be a positive integer" }
    }

    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxSize
    }

    @Synchronized public operator fun get(key: K): V? = map[key]

    @Synchronized public operator fun set(key: K, value: V) {
        // Node deletes then re-inserts, so a replaced key also becomes the most recent.
        map.remove(key)
        map[key] = value
    }

    @Synchronized public fun has(key: K): Boolean = map.containsKey(key)

    @Synchronized public fun delete(key: K) {
        map.remove(key)
    }

    @Synchronized public fun clear(): Unit = map.clear()

    public val size: Int @Synchronized get() = map.size
}

/**
 * An [LruCache] whose entries also go stale: each lookup passes the TTL to apply, because Node clients
 * keep one cache per site and pick the TTL by kind of page (`{ at, html }` + `freshCopy(key, ttl)`).
 * An entry is fresh while `now - storedAt < ttl`.
 */
public class TtlCache<K : Any, V : Any>(maxSize: Int, private val clock: Clock = Clock.System) {
    private class Entry<V>(val at: Long, val value: V)

    private val entries = LruCache<K, Entry<V>>(maxSize)

    /** The value if it was stored less than [ttlMs] ago, else null. */
    public fun get(key: K, ttlMs: Long): V? {
        val hit = entries[key] ?: return null
        return if (clock.now() - hit.at >= ttlMs) null else hit.value
    }

    public fun put(key: K, value: V) {
        entries[key] = Entry(clock.now(), value)
    }

    public fun delete(key: K): Unit = entries.delete(key)

    public fun clear(): Unit = entries.clear()

    public val size: Int get() = entries.size
}
