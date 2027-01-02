package app.sideline.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class NowPlayingTest {
    @Test fun namingAndRecovery() {
        assertEquals("Subtitles 2", trackName("  ", null, 1, false, false))
        assertEquals("Subtitles 1 · forced · for hard of hearing", trackName(null, "und", 0, true, true))
        assertEquals(java.util.Locale.ENGLISH.displayLanguage, trackName("", "en", 0, false, false))
        assertEquals(listOf("A", "A (2)"), uniqueNames(listOf("A", "A")))
        var preference = true
        subtitleChoice(false, false) { preference = it }
        assertEquals(true, preference)
        subtitleChoice(true, false) { preference = it }
        assertEquals(false, preference)
    }
    @Test fun routing() {
        for (mask in 0..127) {
            fun bit(i: Int) = mask and (1 shl i) != 0
            val owners = listOf(bit(1), bit(2), bit(3), bit(4) && !bit(0), bit(5), bit(6), true)
            assertEquals(KeyOwner.values()[owners.indexOf(true)],
                keyOwner(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6)))
        }
    }
    @Test fun timing() {
        assertEquals(500, changeOffset(0, 1))
        assertEquals(-500, changeOffset(0, -1))
        assertEquals(-10000, changeOffset(-10000, -1))
        assertEquals(10000, changeOffset(10000, 1))
        assertEquals(0, changeOffset(5000, 0))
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
