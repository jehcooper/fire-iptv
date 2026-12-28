package app.sideline.tv.ui

import org.junit.Assert.*
import org.junit.Test

class RefreshRowsTest {
    @Test fun retainUntilComplete() {
        val posters = RefreshRows<String>()
        val matches = RefreshRows<String>()
        for (state in listOf(posters,matches)) {
            state.commit(listOf("one","two"))
            state.commit(null)
            assertEquals(listOf("one","two"),state.display(null))
            assertEquals(emptyList<String>(),state.display(emptyList()))
            state.commit(listOf("two"))
            assertEquals(listOf("two"),state.display(null))
        }
        assertEquals(0,replacementIndex(listOf("two","one"),{it},"two",1))
        assertEquals(1,replacementIndex(listOf("two","one"),{it},"gone",5))
    }
}