package app.sideline.tv.ui

import org.junit.Assert.*
import org.junit.Test

class CinemaMotionTest {
    @Test fun heldDirectionDoesNotRestartEntranceUntilAfterRelease() {
        val gate = MotionGate()
        assertTrue(gate.start(0L, 125))
        for (press in 1..40) assertFalse(gate.start(press * 85L, 125))
        assertTrue(gate.start(3700L, 125))
    }

    @Test fun shelfSettlesAtHeadingAndKeepsTallPostersVisible() {
        assertEquals(0f, shelfDistance(48f, 230f, 400f, 48f), .01f)
        assertEquals(222f, shelfDistance(270f, 230f, 400f, 48f), .01f)
        assertEquals(-38f, shelfDistance(10f, 230f, 400f, 48f), .01f)
        assertEquals(0f, shelfDistance(10f, 390f, 400f, 48f), .01f)
        assertEquals(0f, shelfDistance(0f, 450f, 400f, 48f), .01f)
    }
}
