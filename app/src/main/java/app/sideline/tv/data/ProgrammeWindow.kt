package app.sideline.tv.data

internal fun programmeAt(items: List<EpgItem>, seconds: Long) =
    items.firstOrNull { seconds in it.start until it.end }

internal fun programmeWindow(items: List<EpgItem>, seconds: Long): Pair<EpgItem?, EpgItem?> {
    val current = programmeAt(items, seconds)
    val upcoming = items.filter { it.start > seconds && it.end > it.start }.minByOrNull { it.start }
    return current to upcoming
}

internal fun programmeProgress(item: EpgItem, now: Long): Float? {
    if (item.end <= item.start || now < item.start || now >= item.end) return null
    return ((now - item.start).toFloat() / (item.end - item.start)).coerceIn(0f, 1f)
}
