package app.sideline.tv.data

import org.junit.Assert.*
import org.junit.Test

class NextEpisodeTest {
    private val five = ProgressEntry("ep:a:5", "episode", "a", "Show", position=2400000,
        duration=2500000, updated=1, seriesId=10, episodeId="5", season=2, episode=5)
    private val six = five.copy(key="ep:a:6",episodeId="6", episode=6,position=0,duration=0)
    private val other = five.copy(accountId="b",key="ep:b:5")

    @Test fun finishedReplacesOnlyThisSeriesAndSurvivesImmediateExit() {
        val queued = progressAfter(listOf(five,other), five, six, true)
        assertEquals(listOf(six,other),queued)
        assertTrue(queued.first().queued)
        assertEquals(queued,progressAfter(queued,six.copy(position=1000,duration=2500000),null,false))
        assertEquals(listOf(other),progressAfter(queued,six,null,true))
    }

    @Test fun orderedAcrossSeasonsAndNoWrap() {
        val seven = six.copy(season=3,episode=1,episodeId="7").toEpisode()
        val eps = listOf(seven, six.toEpisode(), five.toEpisode())
        assertEquals("6",episodeTarget(eps,null){ it.id=="5" }?.id)
        assertEquals("6",episodeTarget(eps,six){ false }?.id)
        assertEquals(seven,episodeTarget(eps,null){ it.season==2 })
        assertNull(episodeTarget(eps,null){ true })
    }

    @Test fun shortEpisodesAreNotFinishedAtStart() {
        assertFalse(episodeComplete(1000,180000))
        assertTrue(episodeComplete(179000,180000))
    }
}
