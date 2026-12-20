package app.sideline.tv.data

import app.sideline.tv.BuildConfig
import android.content.Context
import android.os.Handler
import android.os.Looper
import app.sideline.tv.SidelineApp
import app.sideline.tv.player.Play
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Phone companion: a page on your home network (http://<TV address>:8643, beta 8743) where you can search your library
 * and channels — by voice, with your phone keyboard's microphone — and press "Play on TV", and upload profile
 * pictures. The first time a phone connects it must enter a 4-digit code shown on the TV; after that it's remembered.
 */
object PhoneRemote {
    val PORT = if (BuildConfig.EMPIRE_BETA) 8743 else 8643
    private var server: ServerSocket? = null
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    /** Runs a phone request on the TV's main thread; if it fails, it's noted in the problem log instead of closing the app. */
    private fun onMain(block: () -> Unit) { main.post { try { block() } catch (e: Exception) { CrashLog.skipped(e, "phone remote action") } } }

    /** The code shown on the TV while a phone is asking to connect (null otherwise). */
    private val _pairCode = MutableStateFlow<String?>(null)
    val pairCode: StateFlow<String?> = _pairCode
    @Volatile private var pairExpires = 0L

    val address: String? get() = Backup.localIp()?.let { "http://$it:$PORT" }

    private val sp get() = app.getSharedPreferences("companion", Context.MODE_PRIVATE)
    private fun tokens(): Set<String> = sp.getStringSet("tokens", emptySet()) ?: emptySet()

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (server != null) return
        val ss = try { ServerSocket(PORT) } catch (e: Exception) { return }
        server = ss
        thread(name = "companion", isDaemon = true) {
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) { try { handle(s) } catch (_: Exception) {} finally { try { s.close() } catch (_: Exception) {} } }
            }
        }
    }

    fun dismissPairing() { _pairCode.value = null }

    /** Forget every paired phone. */
    fun forgetPhones() { sp.edit().remove("tokens").apply() }

    private fun handle(s: Socket) {
        s.soTimeout = 30_000
        val input = BufferedInputStream(s.getInputStream())
        val requestLine = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val l = readLine(input) ?: break
            if (l.isEmpty()) break
            val i = l.indexOf(':'); if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
        }
        val parts = requestLine.split(" ")
        val method = parts.getOrNull(0) ?: ""
        val full = parts.getOrNull(1) ?: "/"
        val path = full.substringBefore('?')
        val query = full.substringAfter('?', "").split('&').filter { it.contains('=') }
            .associate { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val out = s.getOutputStream()
        fun bytes(max: Int): ByteArray? {
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            if (len <= 0 || len > max) return null
            val b = ByteArray(len); var read = 0
            while (read < len) { val n = input.read(b, read, len - read); if (n < 0) break; read += n }
            return b.copyOf(read)
        }
        val authed = headers["x-token"]?.let { it in tokens() } == true

        when {
            method == "GET" && (path == "/" || path == "/index.html") ->
                respond(out, 200, "text/html; charset=utf-8", app.assets.open("companion.html").use { it.readBytes() })
            method == "GET" && path == "/api/hello" -> json(out, buildJsonObject { put("ok", authed); put("profile", Profiles.current.name) })
            method == "POST" && path == "/api/pair-request" -> {
                val code = (1000..9999).random().toString()
                _pairCode.value = code
                pairExpires = System.currentTimeMillis() + 120_000
                json(out, buildJsonObject { put("ok", true) })
            }
            method == "POST" && path == "/api/pair" -> {
                val code = query["code"] ?: String(bytes(64) ?: ByteArray(0)).trim()
                if (_pairCode.value != null && code == _pairCode.value && System.currentTimeMillis() < pairExpires) {
                    val token = java.util.UUID.randomUUID().toString()
                    sp.edit().putStringSet("tokens", tokens() + token).apply()
                    _pairCode.value = null
                    json(out, buildJsonObject { put("ok", true); put("token", token) })
                } else json(out, buildJsonObject { put("ok", false); put("error", "That code didn't match. Ask for a new one.") })
            }
            !authed -> respond(out, 401, "application/json", """{"ok":false,"error":"pair"}""".toByteArray())
            method == "GET" && path == "/api/search" -> json(out, search(query["q"] ?: ""))
            method == "POST" && path == "/api/play" -> json(out, play(query["type"] ?: "", query["id"] ?: ""))
            method == "GET" && path == "/api/problems" -> respond(out, 200, "text/plain; charset=utf-8", CrashLog.asText().toByteArray())
            method == "GET" && path == "/api/profiles" -> json(out, buildJsonObject {
                putJsonArray("profiles") { Profiles.all.value.forEach { p -> addJsonObject { put("id", p.id); put("name", p.name); put("photo", p.avatar == "photo") } } }
            })
            method == "GET" && path == "/api/photo" -> {
                val f = Profiles.photoFile(query["id"] ?: "")
                if (f.exists()) respond(out, 200, "image/jpeg", f.readBytes()) else respond(out, 404, "text/plain", "none".toByteArray())
            }
            method == "POST" && path == "/api/photo" -> {
                val id = query["id"] ?: ""
                val b = bytes(15 * 1024 * 1024)
                val ok = b != null && Profiles.all.value.any { it.id == id } && Profiles.setPhoto(id, b)
                json(out, buildJsonObject { put("ok", ok); if (!ok) put("error", "Couldn't use that picture. Try a JPEG or PNG.") })
            }
            else -> respond(out, 404, "text/plain", "Not found".toByteArray())
        }
    }

    // ---------------- Search & play ----------------

    private fun search(q: String): JsonObject {
        val words = Discover.norm(q).split(' ').filter { it.isNotBlank() }
        fun hit(name: String): Boolean { val n = Discover.norm(name); return words.isNotEmpty() && words.all { n.contains(it) } }
        val repo = SidelineApp.repo
        val movies = repo.movies.value.asSequence().filter { hit(it.name) }.take(25).toList()
        val series = repo.series.value.asSequence().filter { hit(it.name) }.take(25).toList()
        val channels = repo.channels.value.asSequence().filter { hit(it.name) }.take(25).toList()
        return buildJsonObject {
            put("query", q)
            putJsonArray("movies") { movies.forEach { m -> addJsonObject {
                put("id", m.key); put("name", MovieInfoService.cleanTitle(m.name).first); put("year", m.year?.toString() ?: ""); put("image", m.poster ?: "")
            } } }
            putJsonArray("series") { series.forEach { s -> addJsonObject {
                put("id", "${s.accountId}:${s.seriesId}"); put("name", MovieInfoService.cleanTitle(s.name).first); put("year", s.year?.toString() ?: ""); put("image", s.cover ?: "")
            } } }
            putJsonArray("channels") { channels.forEach { c -> addJsonObject {
                put("id", c.key); put("name", c.name); put("image", c.logo ?: "")
                put("now", if (c.epgId == NO_GUIDE) "" else FullGuide.nowOn(c.epgId) ?: "")
            } } }
        }
    }

    private fun play(type: String, id: String): JsonObject {
        val repo = SidelineApp.repo
        val msg: String = when (type) {
            "movie" -> repo.movies.value.firstOrNull { it.key == id }?.let { m -> onMain { Play.movie(app, m) }; "Playing ${MovieInfoService.cleanTitle(m.name).first} on the TV" }
            "channel" -> repo.channel(id)?.let { c -> onMain { Play.channel(app, c) }; "Playing ${c.name} on the TV" }
            "series" -> {
                val acc = id.substringBefore(':'); val sid = id.substringAfter(':').toIntOrNull()
                val s = repo.series.value.firstOrNull { it.accountId == acc && it.seriesId == sid }
                if (s == null) null else {
                    // Carry on where you were; otherwise the first episode.
                    val p = SidelineApp.progress.entries.value.firstOrNull { it.kind == "episode" && it.accountId == acc && it.seriesId == sid }
                    if (p != null) { onMain { Play.resume(app, p) }; "Resuming ${p.title} ${p.subtitle} on the TV" }
                    else {
                        thread(isDaemon = true) {
                            val eps = try { kotlinx.coroutines.runBlocking { Trakt.episodesOf(s, 6 * 3600_000L) } } catch (e: Exception) { emptyList() }
                            eps.firstOrNull()?.let { e -> onMain { Play.episode(app, e, s.name, s.seriesId, s.cover) } }
                        }
                        "Starting ${MovieInfoService.cleanTitle(s.name).first} on the TV"
                    }
                }
            }
            else -> null
        } ?: return buildJsonObject { put("ok", false); put("error", "Couldn't find that on the TV.") }
        return buildJsonObject { put("ok", true); put("message", msg) }
    }

    // ---------------- HTTP bits ----------------

    private fun json(out: OutputStream, o: JsonObject) = respond(out, 200, "application/json; charset=utf-8", o.toString().toByteArray())

    private fun readLine(i: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = i.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val status = when (code) { 200 -> "OK"; 401 -> "Unauthorized"; else -> "Not Found" }
        val h = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
        out.write(h.toByteArray()); out.write(body); out.flush()
    }
}
