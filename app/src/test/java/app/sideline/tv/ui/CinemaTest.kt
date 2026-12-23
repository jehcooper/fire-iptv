package app.sideline.tv.ui

import app.sideline.tv.data.Movie
import org.junit.Assert.*
import org.junit.Test

class CinemaTest {
    private fun film(i: Int) = Movie("a", i, "Title #$i!", null, "", "mp4", null, 2000 + i % 24, i.toLong() % 21)

    @Test fun boundedSelectionMatchesFullSort() {
        val library = List(32572) { film(it) }
        assertEquals(library.sortedWith(compareByDescending<Movie> { it.year }.thenByDescending { it.added }).take(30),
            latestReleases(library))
        val noYear = library.take(40).map { it.copy(year = null) }
        assertEquals(noYear.takeLast(30).reversed(), latestReleases(noYear))
    }

    @Test fun galleryUsesLocalTitlesOnceAndCapsAtEight() {
        val films = List(14) { film(it) }
        assertEquals(films.take(8), featuredMovies(emptyList(), null, films.flatMap { listOf(it, it) }).map { it.movie })
        assertTrue(featuredMovies(emptyList(), null, emptyList()).isEmpty())
    }

    @Test fun shelfSettingsSurviveRestartAndUnknownKeys() {
        val layout = HomeLayout().move(Shelf.Sports, -1).toggle(Shelf.Trakt)
        assertEquals(Shelf.Sports, layout.rows[2])
        assertEquals(layout, HomeLayout.decode(layout.encode() + ",Removed,Recent"))
        assertEquals(HomeLayout(), HomeLayout.decode(""))
        assertEquals(layout, layout.move(layout.rows.first(), -1))
    }
}
