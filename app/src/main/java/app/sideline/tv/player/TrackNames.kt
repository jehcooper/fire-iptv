package app.sideline.tv.player

internal fun trackName(label: String?, language: String?, index: Int, forced: Boolean, hearing: Boolean): String {
    val lang = language?.trim()?.takeUnless { it.isBlank() || it == "und" }
    val base = label?.trim()?.takeIf { it.isNotEmpty() }
        ?: lang?.let { java.util.Locale.forLanguageTag(it).displayLanguage.ifBlank { it } }
        ?: "Subtitles ${index + 1}"
    return listOfNotNull(base, "forced".takeIf { forced }, "for hard of hearing".takeIf { hearing }).joinToString(" · ")
}

internal fun uniqueNames(names: List<String>): List<String> {
    val used = mutableSetOf<String>()
    return names.map { name ->
        var label = name
        var n = 1
        while (!used.add(label)) label = "$name (${++n})"
        label
    }
}

internal fun subtitleChoice(userAction: Boolean, enabled: Boolean, save: (Boolean) -> Unit) {
    if (userAction) save(enabled)
}
