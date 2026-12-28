package app.sideline.tv.sports

import org.junit.Assert.*
import org.junit.Test

class ScoreMergeTest {
    @Test fun failureEmptyRecoveryAndRemoval() {
        val first = mergeScores(emptyMap(), mapOf("a" to listOf(1), "b" to listOf(2), "c" to listOf(3)))
        val second = mergeScores(first, mapOf("a" to null, "b" to emptyList<Int>()))
        assertEquals(listOf(1), second["a"])
        assertEquals(emptyList<Int>(), second["b"])
        assertFalse("c" in second)
        assertEquals(listOf(4), mergeScores(second, mapOf("a" to listOf(4)))["a"])
    }
}
