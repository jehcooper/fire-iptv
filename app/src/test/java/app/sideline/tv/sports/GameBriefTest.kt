package app.sideline.tv.sports

import org.junit.Assert.*
import org.junit.Test

class GameBriefTest {
    private val a = Competitor("1", "Ottawa", "Ottawa", "OTT", null, null, "2", false)
    private val h = a.copy(id = "2", abbr = "TOR", home = true)
    private val game = Game("g", "nhl", "Ottawa at Toronto", 3600000L, "in", "P2",
        listOf(h, a), emptyList(), hockey = HockeyInfo(12, 15, "away", "5v4", "1:10", null))

    @Test fun contextFollowsState() {
        assertTrue(game.brief(0, false).first().startsWith("OTT power play"))
        assertTrue(game.brief(0, true).isEmpty())
        assertEquals(listOf("Shots on goal  ·  OTT 12   TOR 15"), game.copy(state = "post").brief(0, false))
        assertTrue(game.copy(hockey = null).brief(0, false).isEmpty())
    }
    @Test fun countdown() {
        val pre = game.copy(state = "pre", detail = "Scheduled")
        assertEquals(listOf("Starts in 60 min"), pre.brief(0, true))
        assertEquals(listOf("Starts in 1 min"), pre.brief(3599999, false))
        assertTrue(pre.brief(3600000, false).isEmpty())
        assertTrue(pre.copy(detail = "Postponed").brief(0, false).isEmpty())
    }
}
