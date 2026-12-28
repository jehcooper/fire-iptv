package app.sideline.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeTimerTest {
    @Test fun pauseEvenAtLastTick() {
        val timer = EpisodeTimer()
        repeat(99) { timer.tick(true) }
        repeat(500) { assertEquals(1, timer.tick(false)) }
        assertEquals(0, timer.tick(true))
    }
}
