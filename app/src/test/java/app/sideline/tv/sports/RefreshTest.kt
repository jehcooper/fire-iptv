package app.sideline.tv.sports

import app.sideline.tv.data.*
import org.junit.Assert.*
import org.junit.Test

class RefreshTest {
    @Test fun oldSearchCannotReplaceNewCategories() {
        var revision = 1L
        val cache = SearchCache<List<String>> { revision }
        assertTrue(cache.put("SHU-Kentucky", 1, listOf("24/7")))
        revision++
        assertNull(cache.get("SHU-Kentucky"))
        assertTrue(cache.put("SHU-Kentucky", 2, listOf("College Basketball", "SEC Network")))
        assertFalse(cache.put("SHU-Kentucky", 1, listOf("24/7")))
        assertEquals(listOf("College Basketball", "SEC Network"), cache.get("SHU-Kentucky"))
    }

    @Test fun sparseSportsGuide() {
        assertTrue(needsSportsRetry(9857, 2, 1))
        assertTrue(needsSportsRetry(2, 2, 1))
        assertTrue(needsSportsRetry(9857, 50, 0))
        assertFalse(needsSportsRetry(9857, 180, 12))
    }

    @Test fun failedProviderKeepsPreviousChannelsAndRemovedProviderDisappears() {
        val a = Channel("a",1,"ESPN",null,"1",null,false,0)
        val b = a.copy(accountId = "b")
        val c = Category("a","1","Sports")
        val d = c.copy(accountId = "b")
        val result = mergeLive(listOf("a","b"), listOf(
            listOf(c.copy(name = "NCAAB")) to listOf(a), emptyList<Category>() to emptyList<Channel>()
        ), listOf(c,d),listOf(a,b,a.copy(accountId = "removed")))
        assertEquals(listOf("NCAAB","Sports"), result.first.map { it.name })
        assertEquals(listOf(a,b), result.second)
    }
}
