package app.sideline.tv.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProviderTrafficTest {
    @Test fun retryPolicy() {
        assertEquals(42000L, retryDelay("42", 0, 0))
        assertEquals(60000L, retryDelay("Thu, 01 Jan 1970 00:01:00 GMT", 0, 0))
        assertEquals(30000L, retryDelay(null, 0, 0))
        assertEquals(60000L, retryDelay("invalid", 0, 1))
        assertEquals(120000L, retryDelay(null, 0, 2))
        assertEquals(480000L, retryDelay(null, 0, 40))
    }
    @Test fun sharedCooldown() {
        runBlocking {
            var calls = 0
            try {
                ProviderTraffic.run("https://a.invalid/categories", "categories") {
                    calls++
                    throw Provider429("120")
                }
            } catch (_: RateLimited) {}
            try {
                ProviderTraffic.run("https://a.invalid/guide", "guide") { calls++ }
                fail("same host should be cooling down")
            } catch (_: RateLimited) {}
            assertEquals(1, calls)
            ProviderTraffic.run("https://b.invalid/guide", "guide") { calls++ }
            assertEquals(2, calls)
        }
    }
    @Test fun retainOnlyConfiguredFeeds() {
        val a = Category("a","1","new")
        val b = Category("b","2","saved")
        val result = retainFeeds(listOf("a","b"), listOf(listOf(a) to listOf("a"), emptyList<Category>() to emptyList<String>()),
            listOf(b), listOf("a","b","removed")) { it }
        assertEquals(listOf(a,b), result.first)
        assertEquals(listOf("a","b"), result.second)
    }
}
