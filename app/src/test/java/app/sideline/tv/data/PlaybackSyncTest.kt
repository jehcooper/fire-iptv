package app.sideline.tv.data

import org.junit.Assert.*
import org.junit.Test

class PlaybackSyncTest {
    @Test fun twoDevicesConvergeDespiteStaleLocalRows() {
        val phone = listOf(queued(5,200),film)
        assertEquals(phone,traktShelf(listOf(queued(8,300)),phone,emptySet()))
        assertEquals(phone,traktShelf(emptyList(),phone.reversed(),emptySet()))
        assertEquals(listOf(queued(8,300)),traktShelf(listOf(queued(8,300),film),emptyList(),setOf(queued(8,300).groupKey)))
    }

    @Test fun retryAfterSupportsBothHeaderForms() {
        assertEquals(254000L,retryDelayMs("254",0L))
        assertEquals(60000L,retryDelayMs(null,0L))
        assertEquals(90000L,retryDelayMs("Thu, 01 Jan 1970 00:01:30 GMT",0L))
    }

    private val film = ProgressEntry("movie:a:1","movie","a","Movie",position=120000,duration=7200000,updated=100)
    private val show = Series("a",2,"Show",null,"",null,null)
    private fun episode(n: Int) = Episode("a","$n","Episode $n",2,n,"mp4",null,null)
    private fun queued(n: Int, time: Long) = queuedEpisode(show,episode(n),time)
    private fun merge(old: List<ProgressEntry>, remote: List<ProgressEntry>, done: Map<String,Long> = emptyMap(),
                      dismissed: Map<String,Long> = emptyMap(), guarded: Set<String> = emptySet()) =
        reconcileProgress(old,remote,done,dismissed,guarded)

    @Test fun latestPauseWinsEvenWhenRewound() {
        val rewind = film.copy(position=75000,updated=101)
        assertEquals(listOf(rewind),merge(listOf(film),listOf(rewind)))
        assertEquals(listOf(rewind),merge(listOf(rewind),listOf(film)))
    }

    @Test fun completionClearsStaleCopiesAndAllowsRewatch() {
        val done = mapOf(film.key to 200L)
        assertTrue(merge(listOf(film),listOf(film),done).isEmpty())
        val rewatch = film.copy(updated=201)
        assertEquals(listOf(rewatch),merge(emptyList(),listOf(rewatch),done))
        assertEquals(listOf(rewatch),merge(listOf(rewatch),emptyList(),done))
    }

    @Test fun nextEpisodeAndLastEpisode() {
        val five = queued(5,100)
        val six = queued(6,200)
        val episodes = listOf(episode(5),episode(6))
        assertEquals(episode(6),nextAfterWatch(episodes,2,5,setOf("2:5")))
        assertNull(nextAfterWatch(episodes,2,6,setOf("2:5","2:6")))
        assertEquals(listOf(six),merge(listOf(five),listOf(six),mapOf(five.key to 200L)))
        assertTrue(merge(listOf(six),emptyList(),mapOf(six.key to 201L)).isEmpty())
    }

    @Test fun episodeProgressBeatsQueueAndDuplicateRows() {
        val partial = queued(6,300).copy(position=900000,duration=1800000)
        for (rows in listOf(listOf(partial,queued(5,50)),listOf(queued(5,50),partial))) {
            assertEquals(listOf(partial),merge(listOf(queued(6,100)),rows))
        }
        assertEquals(listOf(partial),merge(listOf(partial),listOf(queued(6,310))))
    }

    @Test fun protectOfflinePlaybackAndRespectDismissal() {
        assertEquals(listOf(film),merge(listOf(film),emptyList(),mapOf(film.key to 101L),guarded=setOf(film.key)))
        assertTrue(merge(emptyList(),listOf(queued(6,100)),dismissed=mapOf("series:a:2" to 101L)).isEmpty())
        assertEquals(listOf(film),merge(emptyList(),listOf(film),dismissed=mapOf(film.key to 99L)))
    }
}
