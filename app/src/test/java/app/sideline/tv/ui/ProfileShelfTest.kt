package app.sideline.tv.ui

import app.sideline.tv.data.Discover
import org.junit.Assert.*
import org.junit.Test

class ProfileShelfTest {
    @Test fun restoredCreditIsVisibleAcrossShortAndLongShelves() {
        assertEquals(0,profileStart(-1,0))
        for (count in listOf(1,5,6,7,35,500)) {
            for (i in 0 until count) {
                val start = profileStart(i,count)
                assertTrue(i in start until start+6)
                assertTrue(start >= 0 && start <= (count-6).coerceAtLeast(0))
            }
        }
    }

    @Test fun featuredDefersTalkAndNewsWithoutDroppingCredits() {
        fun title(name:String,tv:Boolean,genre:String) =
            Discover.Title(name,tv,name,"","",null,null,null,listOf(genre))
        val talk = title("Interview",true,"10767")
        val film = title("Feature",false,"18")
        val news = title("News",true,"10763")
        val series = title("Drama",true,"18")
        val popular = listOf(talk,film,news,series)
        assertEquals(listOf(film,series,talk,news),featuredCredits(popular))
        assertEquals(talk,popular.first())
    }
}
