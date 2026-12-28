package app.sideline.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.sideline.tv.data.*

internal data class SearchResults(
    val lib: List<Any> = emptyList(),
    val titles: List<Discover.Title> = emptyList(),
    val people: List<TmdbApi.PersonHit> = emptyList(),
    val keywords: List<TmdbApi.Keyword> = emptyList(),
    val genres: List<TmdbApi.Genre> = emptyList(),
    val error: String? = null,
    val keywordsFirst: Boolean = false,
    val order: List<String> = emptyList(),
    val localDone: Boolean = false,
    val remoteDone: Boolean = false
)

internal fun searchKey(item: Any) = when (item) {
    is Movie -> "m" + item.key
    is Series -> "s" + item.accountId + ":" + item.seriesId
    else -> item.hashCode().toString()
}

// Each query owns its state. A cancelled job can only publish into its old session.
internal class SearchSession(val query: String) {
    var results by mutableStateOf(SearchResults())
        private set
    fun update(change: (SearchResults) -> SearchResults) {
        val next = change(results)
        val order = buildList {
            addAll(results.order)
            if (next.lib.isNotEmpty()) add("lib")
            if (next.titles.isNotEmpty()) add("titles")
            if (next.people.isNotEmpty()) add("people")
            if (next.genres.isNotEmpty() || next.keywords.isNotEmpty()) add("tags")
        }.distinct()
        results = next.copy(order = order, keywordsFirst = results.keywordsFirst || (next.keywords.isNotEmpty() && next.genres.isEmpty()))
    }
    fun library(items: List<Any>) = update {
        it.copy(lib = (it.lib + items).distinctBy(::searchKey), localDone = true)
    }
    fun failure(message: String) = update { it.copy(error = message) }
}
