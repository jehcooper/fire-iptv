package app.sideline.tv.sports

/** Only requested leagues survive. An empty response is authoritative. */
internal fun <T> mergeScores(previous: Map<String, List<T>>, updates: Map<String, List<T>?>): Map<String, List<T>> =
    updates.mapValues { (id, games) -> games ?: previous[id].orEmpty() }
