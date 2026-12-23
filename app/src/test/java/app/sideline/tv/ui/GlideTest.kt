package app.sideline.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GlideTest {
    @Test fun earlyScrollWhilePosterIsStillFullyVisible() {
        // 900 wide, goal is a centre at 297. The third card starts at 340.
        assertEquals(118f, rowDistance(340f, 150f, 900f), .01f)
        assertEquals(0f, rowDistance(222f, 150f, 900f), .01f)
        assertEquals(-162f, rowDistance(60f, 150f, 900f), .01f)
    }

    @Test fun movementConvergesForMoviesSeriesAndSportsAtDifferentDensities() {
        for (density in listOf(1f, 1.5f, 2f)) {
            for (width in listOf(150f, 222f, 292f)) {
                val size = width * density
                val viewport = 900f * density
                val initial = 500f * density
                val end = initial - rowDistance(initial, size, viewport)
                assertEquals(viewport * .33f, end + size / 2, .01f)
                assertEquals(0f, rowDistance(end, size, viewport), .01f)
            }
        }
        assertEquals(0f, rowDistance(0f, 600f, 500f), .01f)
    }
}
