package app.sideline.tv.data

import org.junit.Assert.*
import org.junit.Test

class ProgressIndexTest {
    @Test fun resolveOnlyRequestedTitlesAcrossAccounts() {
        val film = Movie("a",1,"Movie",null,"","mp4","7.5")
        val series = Series("b",1,"Series",null,"",null,"8")
        val episode = ProgressEntry("ep:b:2","episode","b","Series",position=0,duration=0,updated=1,seriesId=1)
        val index = progressIndex(listOf(film.copy(accountId="b"),film,film.copy(name="duplicate")),
            listOf(series.copy(accountId="a"),series), setOf("movie:a:1",episode.libraryKey()))
        assertEquals(mapOf("movie:a:1" to film),index.movies)
        assertEquals(mapOf("series:b:1" to series),index.series)
    }
}
