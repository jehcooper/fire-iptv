package app.sideline.tv.ui

/** One index per visible catalogue. Lists share the original titles and preserve provider order. */
internal class VodIndex<T>(titles: List<T>, category: (T) -> String, key: (T) -> String) {
    private val groups = titles.groupBy(category)
    private val unique = groups.mapValues { (_, rows) -> rows.distinctBy(key) }
    fun count(id: String) = groups[id]?.size ?: 0
    fun rows(id: String, providerOrder: Boolean): List<T> =
        (if (providerOrder) unique else groups)[id].orEmpty()
}
