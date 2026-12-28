package app.sideline.tv.data

import org.junit.Assert.*
import org.junit.Test

class ProgrammeWindowTest {
    @Test fun visibleRowChangesAtTheExactBoundary() {
        val list = listOf(EpgItem("Old","","",0,60), EpgItem("New","","",60,120))
        assertEquals("Old", programmeAt(list,59)?.title)
        assertEquals("New", programmeAt(list,60)?.title)
        assertNull(programmeAt(list,120))
    }
    @Test fun switchOnlyAtStartAndNeverCallTheFutureNow() {
        val a = EpgItem("A","","",10,20)
        val b = EpgItem("B","","",25,30)
        val items = listOf(a,b)
        assertEquals(a to b, programmeWindow(items,19))
        assertEquals(null to b, programmeWindow(items,20))
        assertEquals(b to null, programmeWindow(items,25))
        assertEquals(null to null, programmeWindow(items,30))
    }
    @Test fun progressUsesOnlyTheCurrentProgramme() {
        val item = EpgItem("News","","",100,200)
        assertNull(programmeProgress(item,99))
        assertEquals(0f,programmeProgress(item,100))
        assertEquals(.5f,programmeProgress(item,150))
        assertEquals(.99f,programmeProgress(item,199))
        assertNull(programmeProgress(item,200))
        assertNull(programmeProgress(item.copy(end=100),100))
        assertNull(programmeProgress(item.copy(end=90),100))
    }
}
