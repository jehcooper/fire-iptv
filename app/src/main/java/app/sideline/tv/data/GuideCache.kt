package app.sideline.tv.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Fixed lock count, bounded access-ordered storage, no work launched beyond caller lifetime. */
internal class GuideCache<T>(private val clock: () -> Long, private val capacity: Int = 256) {
    private data class CachedRows<T>(val expires: Long, val items: List<T>)
    private val entries = object : LinkedHashMap<String, CachedRows<T>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedRows<T>>) = size > capacity
    }
    private val locks = Array(64) { Mutex() }
    private var hits = 0
    private var requests = 0
    private var generation = 0

    @Synchronized fun clear() { generation++; entries.clear() }
    @Synchronized fun stats() = Triple(hits, requests, entries.size)
    @Synchronized private fun lookup(key: String): List<T>? {
        val entry = entries[key] ?: return null
        if (entry.expires <= clock()) { entries.remove(key); return null }
        hits++
        return entry.items
    }
    suspend fun get(key: String, fetch: suspend () -> List<T>): List<T> {
        lookup(key)?.let { return it }
        return locks[key.hashCode() and 63].withLock {
            lookup(key)?.let { return@withLock it }
            val version = synchronized(this) { requests++; generation }
            val result = fetch()
            coroutineContext.ensureActive()
            synchronized(this) {
                if (generation == version) {
                    val ttl = if (result.isEmpty()) 30_000L else 600_000L
                    entries[key] = CachedRows(clock() + ttl, result)
                }
            }
            result
        }
    }
}
