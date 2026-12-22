package app.sideline.tv.ui

import org.junit.Assert.*
import org.junit.Test

class VodIndexTest {
    @Test fun largeCatalogueSwitchesWithoutRescanning() {
        val titles = (0 until 32572).toList()
        var reads = 0
        val index = VodIndex(titles, {
            reads++
            when {
                it < 1475 -> "a:Christmas"
                it < 7163 -> "a:Comedy"
                else -> "b:Comedy"
            }
        }, { it.toString() })
        val comedy = index.rows("a:Comedy", true)
        repeat(1000) {
            assertEquals(1475, index.rows("a:Christmas", true).size)
            assertSame(comedy, index.rows("a:Comedy", true))
        }
        assertEquals(5688, comedy.size)
        assertEquals(1475, comedy.first())
        assertEquals(7162, comedy.last())
        assertEquals(32572, reads)
        assertTrue(index.rows("missing", true).isEmpty())
    }
    @Test fun duplicatesAndSortOrder() {
        val index = VodIndex(listOf(4, 2, 4, 1), { "a" }, { it.toString() })
        assertEquals(listOf(4, 2, 1), index.rows("a", true))
        assertEquals(4, index.count("a"))
        var reads = 0
        val ranked = sortList(index.rows("a", false), "rating", { "" }, { null }, { 0L },
            { reads++; if (it == 4) null else it.toDouble() })
        assertEquals(listOf(2, 1, 4, 4), ranked)
        assertEquals(4, reads)
    }
}
