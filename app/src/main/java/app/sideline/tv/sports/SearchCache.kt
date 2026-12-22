package app.sideline.tv.sports

/** A refresh may replace just the category map, leaving every channel unchanged. */
internal class SearchCache<T>(private val current: () -> Long) {
    private data class Entry<T>(val revision: Long, val value: T)
    private val entries = HashMap<String, Entry<T>>()
    @Synchronized fun put(id: String, revision: Long, value: T): Boolean {
        if (current() != revision) return false
        entries[id] = Entry(revision, value)
        return true
    }
    @Synchronized fun get(id: String): T? = entries[id]?.takeIf { it.revision == current() }?.value
}
