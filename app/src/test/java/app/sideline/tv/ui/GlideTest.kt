package app.sideline.tv.ui

import org.junit.Assert.*
import androidx.compose.ui.geometry.Rect
import org.junit.Test

class GlideTest {
    @Test fun reorderWithoutScrollUsesActualCardPosition() {
        val old = listOf("a","b","c")
        val new = listOf("c","a","b")
        assertEquals(0, movedIndex(old,new,"c"))
        assertEquals(-1, movedIndex(old,old,"b"))
        assertEquals(-1, movedIndex(old,new,null))
        assertEquals(8f, 8f - frameTravel(false, -214f), .001f)
        assertEquals(222f, 340f - frameTravel(true, 118f), .001f)
    }

    @Test fun removalUsesReplacementOrPrevious() {
        val keys = listOf("a","b","c")
        assertEquals(1, movedIndex(keys,listOf("a","c"),"b"))
        assertEquals(1, movedIndex(keys,listOf("a","b"),"c"))
        assertEquals(-1, movedIndex(listOf("a"), emptyList(), "a"))
    }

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

    @Test fun returningToFirstTwoMoviesDoesNotMoveTheDestination() {
        // 150 dp posters, 12 dp gaps and 8 dp left padding. Simulate every
        // intermediate offset while scrolling back toward the leading edge.
        for (scroll in 0..150) {
            for (left in listOf(8f, 170f, 332f)) {
                val x = left - scroll
                val target = x - settledDelta(x, 150f, 900f, scroll.toFloat(), 1000f)
                assertEquals(minOf(left, 222f), target, .01f)
            }
        }
        assertEquals(0f, settledDelta(170f, 150f, 900f, 0f, 0f), .01f)
        assertEquals(12f, settledDelta(540f, 150f, 900f, 600f, 12f), .01f)
    }

    @Test fun newFocusStartsAtLastPaintEvenWhenReversing() {
        val frame = GlideFrame()
        val first = Rect(8f, 0f, 158f, 225f)
        val second = Rect(170f, 0f, 320f, 225f)
        val one = Any()
        val two = Any()
        frame.move(one, first)
        frame.painted = first
        frame.clear(one)
        frame.move(two, second)
        assertNull(frame.leaving)
        val next = frame.flight!!
        assertEquals(0f, next.progress.value, .001f)
        assertEquals(first, next.start)
        frame.move(two, second)
        assertSame(next, frame.flight)
        val mid = Rect(85f, 0f, 235f, 225f)
        frame.painted = mid
        frame.move(one, first)
        frame.clear(two)
        assertNull(frame.leaving)
        assertEquals(mid, frame.flight!!.start)
        assertEquals(0f, frame.flight!!.progress.value, .001f)
    }

    @Test fun shapeTransitionsStartAtLastVisibleCorner() {
        val frame = GlideFrame()
        val action = Rect(0f, 0f, 120f, 34f)
        val face = Rect(0f, 80f, 96f, 176f)
        val poster = Rect(0f, 300f, 150f, 525f)
        frame.move(Any(), action, 17f)
        frame.painted = action
        frame.paintedRadius = 17f
        frame.move(Any(), face, 48f)
        val toFace = frame.flight!!
        assertEquals(17f, toFace.radiusAt(0f), .001f)
        assertEquals(48f, toFace.radiusAt(1f), .001f)
        frame.paintedRadius = toFace.radiusAt(.5f)
        frame.move(Any(), poster, 10f)
        assertEquals(32.5f, frame.flight!!.radiusAt(0f), .001f)
        assertEquals(10f, frame.flight!!.radiusAt(1f), .001f)
    }
}
