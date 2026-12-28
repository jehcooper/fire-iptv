package app.sideline.tv.data

internal fun ProgressEntry.libraryKey() = if (kind == "episode") "series:$accountId:$seriesId" else key

internal data class ProgressIndex(
    val movies: Map<String, Movie> = emptyMap(),
    val series: Map<String, Series> = emptyMap()
)

internal fun progressIndex(films: List<Movie>, shows: List<Series>, wanted: Set<String>): ProgressIndex {
    val movies = mutableMapOf<String, Movie>()
    val series = mutableMapOf<String, Series>()
    if (wanted.any { it.startsWith("movie:") }) for (movie in films) {
        val key = "movie:" + movie.key
        if (key in wanted && key !in movies) movies[key] = movie
        if (movies.size == wanted.size) break
    }
    if (wanted.any { it.startsWith("series:") }) for (show in shows) {
        val key = "series:" + show.accountId + ":" + show.seriesId
        if (key in wanted && key !in series) series[key] = show
        if (series.size + movies.size == wanted.size) break
    }
    return ProgressIndex(movies, series)
}
