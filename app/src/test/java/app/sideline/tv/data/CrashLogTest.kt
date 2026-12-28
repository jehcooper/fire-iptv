package app.sideline.tv.data

import org.junit.Assert.*
import org.junit.Test

class CrashLogTest {
    @Test fun oldLogAndNonConsecutiveRepeats() {
        val original = CrashLog.decode("1|35|Crash|main\nError\nframe").single()
        assertEquals(1,original.count)
        val others = listOf(original.copy(build=34),original.copy(kind="Note"),original.copy(text="Error\nother"))
        val updated = CrashLog.merge(others + original,original.copy(time=900000L))
        assertEquals(others,updated.drop(1))
        assertEquals(2,updated.first().count)
        assertEquals(900000L,updated.first().time)
        assertEquals(updated,CrashLog.decode(CrashLog.encode(updated)))
    }
}