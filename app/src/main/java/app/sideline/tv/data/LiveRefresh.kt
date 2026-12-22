package app.sideline.tv.data

/** Retain a provider's previous rows if a background refresh failed or came back empty. */
internal fun mergeLive(
    ids: List<String>, rows: List<Pair<List<Category>, List<Channel>>>,
    categories: List<Category>, channels: List<Channel>
): Pair<List<Category>, List<Channel>> {
    val previous = channels.groupBy { it.accountId }
    val labels = categories.groupBy { it.accountId }
    val merged = ids.mapIndexed { i, id ->
        val old = previous[id].orEmpty()
        val cats = labels[id].orEmpty()
        val (freshCats, fresh) = rows[i]
        when {
            fresh.isEmpty() -> cats to old
            freshCats.isEmpty() -> cats to fresh
            else -> freshCats to fresh
        }
    }
    return merged.flatMap { it.first } to merged.flatMap { it.second }
}

internal fun needsSportsRetry(total: Int, candidates: Int, categories: Int): Boolean =
    total == 0 || (total >= 100 && (candidates < 5 || categories == 0)) ||
        (total in 1..99 && candidates <= 2 && categories <= 1)

internal fun <T> retainFeeds(ids: List<String>, rows: List<Pair<List<Category>, List<T>>>,
    previousCats: List<Category>, previous: List<T>, owner: (T) -> String): Pair<List<Category>, List<T>> {
    val feeds = ids.mapIndexed { i, id ->
        val fresh = rows[i]
        if (fresh.second.isEmpty()) previousCats.filter { it.accountId == id } to previous.filter { owner(it) == id }
        else fresh
    }
    return feeds.flatMap { it.first } to feeds.flatMap { it.second }
}
