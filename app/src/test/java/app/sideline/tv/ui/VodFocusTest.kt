package app.sideline.tv.ui

import org.junit.Assert.*
import org.junit.Test

class VodFocusTest {
    @Test fun fixedAndAdaptiveRows() {
        for (width in listOf(3,5)) for (index in 0..11)
            assertEquals(index < width, firstPosterRow(index,width,-1))
        for (width in 1..6) for (index in 0..11)
            assertEquals(index < width, firstPosterRow(index,0,index / width))
        assertFalse(firstPosterRow(0,0,-1))
    }
    @Test fun downUsesVisibleKeyThenFirstVisible() {
        val visible = listOf("third","fourth","fifth")
        assertEquals("fifth", returnPoster("fifth",visible))
        assertEquals("third", returnPoster("second",visible))
        assertEquals("third", returnPoster(null,visible))
        assertNull(returnPoster("third",emptyList()))
    }
}
