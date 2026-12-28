package app.sideline.tv.data

import org.junit.Assert.*
import org.junit.Test

class ProgrammeWindowTest {
    @Test fun switchOnlyAtStartAndNeverCallTheFutureNow() {
        val a = EpgItem("A","","",10,20)
        val b = EpgItem("B","","",25,30)
        val items = listOf(a,b)
        assertEquals(a to b, programmeWindow(items,19))
        assertEquals(null to b, programmeWindow(items,20))
        assertEquals(b to null, programmeWindow(items,25))
        assertEquals(null to null, programmeWindow(items,30))
    }
}
