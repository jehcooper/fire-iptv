package app.sideline.tv.sports

import org.junit.Assert.*
import org.junit.Test

class Sports27Test {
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
