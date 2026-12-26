package app.sideline.tv.sports

import org.junit.Assert.*
import org.junit.Test

class Sports27Test {
    @Test fun leagueMonitoringRequiresOptIn() {
        assertFalse(SportsDesk.defaultOn("all"))
        assertTrue(SportsDesk.defaultOn("team:epl|1"))
        assertTrue(SportsDesk.defaultOn("game:fixture"))
    }

    @Test fun openerWindowAndMidseasonBreak() {
        val league=Leagues.byId("nfl")!!
        val now=java.time.Instant.parse("2026-08-01T00:00:00Z").toEpochMilli()
        fun event(date:String,state:String,year:Int) =
            """{"id":"$date","season":{"year":$year},"competitions":[{"date":"${date}T00:00Z","status":{"type":{"state":"$state"}},"competitors":[]}]}"""
        fun count(vararg rows:String):Int {
            val root=kotlinx.serialization.json.Json.parseToJsonElement("""{"events":[${rows.joinToString(",")}]}""") as kotlinx.serialization.json.JsonObject
            return EspnClient.fixtures(league,root,now).size
        }
        val far=event("2026-08-16","pre",2026)
        assertEquals(1,count(event("2026-08-15","pre",2026)))
        assertEquals(0,count(event("2026-01-01","post",2025),far))
        assertEquals(1,count(event("2026-07-31","post",2026),far))
    }
    @Test fun onlyDirectStreamsInPlayer() {
        val stream="https://example.org/video.m3u8?t=2"
        assertEquals(listOf(stream),SportsDesk.media(listOf(null,stream,stream,"https://example.org/page?file=clip.mp4")))
    }
    private val a = Competitor("1","Liverpool","Liverpool","LIV",null,null,"2",false)
    private val b = a.copy(id="2",name="Arsenal",score="1",home=true)
    private val live = Game("test","epl","Match",0L,"in","68'",listOf(a,b), emptyList())
    @Test fun goalAndCorrectionAreEvents() {
        val before=live.copy(competitors=listOf(a.copy(score="1"),b))
        assertTrue(live.scoreChangedFrom(before))
        assertTrue(before.scoreChangedFrom(live))
    }
    @Test fun duplicatesAndMissingValuesAreSilent() {
        assertFalse(live.scoreChangedFrom(live))
        assertFalse(live.scoreChangedFrom(live.copy(competitors=listOf(b,a))))
        assertFalse(live.scoreChangedFrom(live.copy(competitors=listOf(a.copy(score=""),b))))
    }
}
