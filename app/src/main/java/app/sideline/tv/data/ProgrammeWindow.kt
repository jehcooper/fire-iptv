package app.sideline.tv.data

internal fun programmeAt(items: List<EpgItem>, seconds: Long) =
    items.firstOrNull { seconds in it.start until it.end }

internal fun programmeWindow(items: List<EpgItem>, seconds: Long): Pair<EpgItem?, EpgItem?> {
    val current = programmeAt(items, seconds)
    val upcoming = items.filter { it.start > seconds && it.end > it.start }.minByOrNull { it.start }
    return current to upcoming
}
