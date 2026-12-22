package app.sideline.tv.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

internal class RateLimited(val retryAt: Long) : java.io.IOException("Provider rate limit (429)")

internal fun retryDelay(header: String?, now: Long, consecutive: Int): Long {
    val raw = header?.trim().orEmpty()
    raw.toLongOrNull()?.takeIf { it >= 0 }?.let {
        return it.coerceIn(1L, (Long.MAX_VALUE - now) / 1000) * 1000
    }
    val date = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
            isLenient = false
        }.parse(raw)?.time
    }.getOrNull()
    if (date != null && date > now) return date - now
    return 30_000L shl consecutive.coerceIn(0, 4)
}

/** Provider API calls only. Playback does not wait behind downloads or guide lookups. */
internal object ProviderTraffic {
    private class Gate {
        val lock = Mutex()
        var next = 0L
        var consecutive = 0
        @Volatile var until = 0L
        @Volatile var limits = 0
        @Volatile var last = ""
    }
    private val hosts = ConcurrentHashMap<String, Gate>()
    private fun gate(url: String) = hosts.getOrPut(url.toHttpUrl().host) { Gate() }
    @Volatile var playing = false
    fun until(base: String) = runCatching { gate(base).until }.getOrDefault(0L)
    fun summary(base: String): String = runCatching {
        val g = gate(base)
        val wait = g.until - System.currentTimeMillis()
        val status = if (wait > 0) "Cooling down · ${(wait + 999) / 1000}s" else "No active cooldown"
        status + "  ·  ${g.limits} rate limits" + if (g.last.isEmpty()) "" else "  ·  Last 429 on ${g.last}"
    }.getOrDefault("Check provider address")

    suspend fun <T> run(url: String, operation: String, request: suspend () -> T): T {
        val g = gate(url)
        return g.lock.withLock {
            if (g.until > System.currentTimeMillis()) throw RateLimited(g.until)
            val wait = g.next - System.nanoTime() / 1_000_000
            if (wait > 0) delay(wait)
            try {
                request().also { g.consecutive = 0 }
            } catch (e: Provider429) {
                val now = System.currentTimeMillis()
                g.until = now + retryDelay(e.header, now, g.consecutive++)
                g.limits++
                g.last = operation
                throw RateLimited(g.until)
            } finally {
                g.next = System.nanoTime() / 1_000_000 + when {
                    operation == "get_short_epg" -> if (playing) 800L else 200L
                    playing -> 300L
                    else -> 120L
                }
            }
        }
    }
}

internal class Provider429(val header: String?) : java.io.IOException("Server answered 429")
