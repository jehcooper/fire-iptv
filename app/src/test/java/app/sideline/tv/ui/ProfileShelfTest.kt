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

    @Test fun matchedMoviesAndSeriesComeFirstWithoutLosingOtherCredits() {
        val movie = app.sideline.tv.data.Movie("a",1,"Arrival",null,"","mp4",null,2016)
        val series = app.sideline.tv.data.Series("b",2,"The Boys",null,"",null,null)
        val index = Discover.Index(listOf(movie),listOf(series))
        fun credit(name:String, tv:Boolean, year:String) =
            Discover.Title(year,tv,name,year,"",null,null,null)
        val wrongYear = credit("Arrival",false,"1996")
        val show = credit("The Boys",true,"2019")
        val wrongType = credit("The Boys",false,"2018")
        val film = credit("Arrival",false,"2016")
        val all = listOf(wrongYear,show,wrongType,film)
        val row = profileShelf(all,index,"Library first")
        assertEquals(listOf(show,film,wrongYear,wrongType),row.map { it.t })
        assertEquals(listOf(true,true,false,false),row.map { it.playable })
        assertEquals(all,profileShelf(all,index,"Popular").map { it.t })
    }

    @Test fun missingRatingNeverInventsAScore() {
        assertEquals("▶  ★ 8.4",profileRating(8.42,true))
        assertEquals("★ 8.4",profileRating(8.42,false))
        assertEquals("★ —",profileRating(null,false))
        assertEquals("▶  ★ —",profileRating(0.0,true))
    }
}
