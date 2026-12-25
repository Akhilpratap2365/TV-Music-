package com.music.bitchord.data

/**
 * Thread-safe, access-order LRU cache that keeps expensive value computations
 * outside its internal lock.
 */
internal class BoundedLruCache<K : Any, V : Any>(
    initialCapacity: Int = 16,
) {
    private val lock = Any()
    private val map = LinkedHashMap<K, V>(initialCapacity, 0.75f, true)

    val size: Int
        get() = synchronized(lock) { map.size }

    operator fun get(key: K): V? = synchronized(lock) { map[key] }

    fun put(key: K, value: V, maxEntries: Int? = null): V? = synchronized(lock) {
        val prev = map.put(key, value)
        if (maxEntries != null) trimLocked(maxEntries)
        prev
    }

    /**
     * Inserts [value] if [key] is absent and returns the winning value currently
     * stored under [key], promoting it to MRU and enforcing [maxEntries].
     */
    fun putIfAbsentOrGet(key: K, value: V, maxEntries: Int? = null): V = synchronized(lock) {
        val existing = map[key]
        if (existing != null) return@synchronized existing
        map[key] = value
        if (maxEntries != null) trimLocked(maxEntries)
        value
    }

    /**
     * Returns the cached value for [key] or computes one outside the lock.
     * On concurrent misses for the same key, the first completed insertion wins.
     */
    inline fun getOrPut(
        key: K,
        maxEntries: Int? = null,
        compute: () -> V,
    ): V {
        get(key)?.let { return it }
        val computed = compute()
        return putIfAbsentOrGet(key, computed, maxEntries)
    }

    fun trimToSize(maxEntries: Int) {
        synchronized(lock) { trimLocked(maxEntries) }
    }

    fun removeIf(predicate: (K, V) -> Boolean) {
        synchronized(lock) {
            val iter = map.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (predicate(entry.key, entry.value)) {
                    iter.remove()
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) { map.clear() }
    }

    private fun trimLocked(maxEntries: Int) {
        val cap = maxEntries.coerceAtLeast(0)
        if (map.size <= cap) return
        val iter = map.entries.iterator()
        while (map.size > cap && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }
}
