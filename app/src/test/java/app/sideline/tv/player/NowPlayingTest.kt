package app.sideline.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class NowPlayingTest {
    @Test fun routing() {
        for (mask in 0..127) {
            fun bit(i: Int) = mask and (1 shl i) != 0
            val owners = listOf(bit(1), bit(2), bit(3), bit(4) && !bit(0), bit(5), bit(6), true)
            assertEquals(KeyOwner.values()[owners.indexOf(true)],
                keyOwner(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6)))
        }
    }
    @Test fun times() {
        assertEquals("", remaining(-1, 0))
        assertEquals("", remaining(0, 0))
        assertEquals("Less than 1 min left", remaining(1000, 1000))
        assertEquals("Less than 1 min left", remaining(60000, 1000))
        assertEquals("60 min left", remaining(3600000, 0))
        assertEquals("61 min left", remaining(3600001, 0))
    }
}
