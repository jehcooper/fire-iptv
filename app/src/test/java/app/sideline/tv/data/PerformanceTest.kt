package app.sideline.tv.data

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PerformanceTest {
    @Test fun largeLists() {
        for (count in listOf(7000, 40000)) {
            val file = File.createTempFile("catalogue", ".json")
            try {
                file.bufferedWriter().use { w ->
                    w.write("[")
                    repeat(count) { i ->
                        if (i > 0) w.write(",")
                        w.write("""{"name":"Montréal $i","stream_id":"$i","meta":[null,{"id":2}]}""")
                    }
                    w.write("]")
                }
                val items = readCatalogue(Json { isLenient = true }, file.inputStream()) {
                    it["name"]!!.jsonPrimitive.content
                }
                assertEquals(count, items.size)
                assertEquals("Montréal 0", items.first())
                assertEquals("Montréal ${count-1}", items.last())
            } finally { file.delete() }
        }
    }
    @Test fun malformedAndEmpty() {
        fun read(s: String) = readCatalogue(Json, s.byteInputStream()) { it["id"]?.jsonPrimitive?.content }
        assertTrue(read("[]").isEmpty())
        assertEquals(listOf("4"), read("""[{},null,{"id":4}]"""))
        for (bad in listOf("", """{"error":"server"}""", """[{"id":2},""")) {
            assertTrue(runCatching { read(bad) }.isFailure)
        }
    }
    @Test fun sharedFetchAndBounds() = runBlocking {
        var now = 0L
        val cache = GuideCache<Int>({ now }, 2)
        var calls = 0
        val all = List(40) { async { cache.get("live:42") { calls++; delay(10); listOf(42) } } }.awaitAll()
        assertTrue(all.all { it == listOf(42) })
        assertEquals(1, calls)
        assertEquals(Triple(39,1,1), cache.stats())
        cache.get("second:42") { listOf(43) }
        cache.get("live:42") { error("expected cached item") }
        cache.get("live:3") { listOf(3) }
        assertEquals(2,cache.stats().third)
        assertEquals(listOf(44), cache.get("second:42") { listOf(44) })
        now = 600001L
        assertEquals(listOf(45), cache.get("second:42") { listOf(45) })
        cache.clear()
        assertEquals(0,cache.stats().third)
    }
    @Test fun emptyRetryAndInvalidation() = runBlocking {
        var now = 0L
        val cache = GuideCache<Int>({ now })
        cache.get("a") { emptyList() }
        now = 30001
        assertEquals(listOf(1),cache.get("a") { listOf(1) })
        cache.get("b") { cache.clear(); listOf(2) }
        assertEquals(0,cache.stats().third)
    }
}
