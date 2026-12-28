package app.sideline.tv.player

import org.junit.Assert.*
import org.junit.Test

class LivePauseTest {
    @Test fun requireRenderedPlaybackAndUsableBuffer() {
        assertFalse(canPauseChannel(false,true,false,100,false))
        assertFalse(canPauseChannel(true,false,false,100,false))
        assertFalse(canPauseChannel(true,true,true,100,false))
        assertFalse(canPauseChannel(true,true,false,0,false))
        assertFalse(canPauseChannel(true,true,false,100,true))
        assertTrue(canPauseChannel(true,true,false,100,false))
        assertTrue(canPauseChannel(true,true,false,null,false))
    }
}
