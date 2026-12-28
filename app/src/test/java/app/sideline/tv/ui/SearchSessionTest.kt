package app.sideline.tv.ui

import app.sideline.tv.data.*
import org.junit.Assert.*
import org.junit.Test

class SearchSessionTest {
    private val hit = Movie("a",1,"Tulsa",null,"","mp4",null)
    @Test fun libraryIsVisibleWhileWaitingAndSurvivesFailure() {
        val session = SearchSession("tulsa")
        session.library(listOf(hit))
        assertFalse(session.results.remoteDone)
        assertEquals(listOf(hit),session.results.lib)
        session.failure("Offline")
        assertEquals("Offline",session.results.error)
        assertEquals(listOf(hit),session.results.lib)
    }
    @Test fun lateResultCannotChangeNextQuery() {
        val first = SearchSession("tulsa")
        val second = SearchSession("dalmatian street")
        second.library(listOf(hit.copy(name="Dalmatian Street",streamId=2)))
        val displayed = second.results
        first.library(listOf(hit))
        first.failure("Late response")
        assertSame(displayed,second.results)
        assertNull(second.results.error)
    }
    @Test fun lateLibraryPrecedesTags() {
        val session = SearchSession("john")
        session.update { it.copy(genres=listOf(TmdbApi.Genre("1","Comedy",false))) }
        session.library(listOf(hit))
        session.library(listOf(hit.copy(streamId=2),hit))
        assertEquals(listOf("lib","tags"),session.results.order)
        assertEquals(listOf(hit,hit.copy(streamId=2)),session.results.lib)
    }

    @Test fun exactSeriesWinsEvenAfterThirtyPartialMatches() {
        val series = Series("a",2,"South Park",null,"",null,null)
        val films = List(40) { hit.copy(streamId=it,name="South Park Movie $it") }
        val session = SearchSession("south park")
        session.library(emptyList(), done=false)
        assertFalse(session.results.localDone)
        session.library(Discover.Index(films,listOf(series)).matches("south park"))
        session.update { it.copy(genres=listOf(TmdbApi.Genre("1","Comedy",false))) }
        assertEquals("lib",session.results.order.first())
        assertEquals(series,session.results.lib.first())
    }
    @Test fun compareLocalSearchOnSyntheticLibrary() {
        val movies = List(36785) { hit.copy(streamId=it,name="Feature $it (2024) HD") }
        val series = List(3786) { Series("a",it,when(it) {
            3720 -> "Tulsa King"
            3750 -> "101 Dalmatian Street"
            else -> "Series $it (2020)"
        },null,"",null,null) }
        val queries = listOf("tulsa","dalmatian street")
        fun old(q: String) = movies.filter { Discover.norm(it.name).contains(q) }.take(30) +
            series.filter { Discover.norm(it.name).contains(q) }.take(30)
        val start = System.nanoTime()
        val index = Discover.Index(movies,series)
        println("SearchBench index ms=" + (System.nanoTime()-start)/1e6)
        for (q in queries) {
            val expected = old(q)
            assertEquals(1,expected.size)
            assertEquals(expected,index.matches(q))
            val before = List(3) { kotlin.system.measureNanoTime { assertEquals(expected,old(q)) } }.sorted()[1]
            val after = List(3) { kotlin.system.measureNanoTime { assertEquals(expected,index.matches(q)) } }.sorted()[1]
            println("SearchBench $q old ms=" + before/1e6 + " indexed ms=" + after/1e6)
        }
    }
}
