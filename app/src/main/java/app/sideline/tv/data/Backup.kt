package app.sideline.tv.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Backup & restore of everything you've set up — accounts, favourites, hidden and renamed channels,
 * teams, reminders, progress, keys — as one file.
 *
 * While the Backup page is open in Settings, the stick serves a small web page on your home Wi-Fi.
 * Open the address it shows on a phone or computer to download the backup, or upload one to restore.
 * The address includes a random 4-digit code and the page closes when you leave that screen.
 */
object Backup {
    private fun read(ctx: Context, name: String): Store =
        ctx.getSharedPreferences(name, Context.MODE_PRIVATE).all.mapValues { requireNotNull(it.value) }

    fun export(ctx: Context): String {
        val profiles = read(ctx, "profiles")
        val people = BackupFormat.people(profiles)
        val stores = BackupFormat.names(people).associateWith { if (it == "profiles") profiles else read(ctx, it) }
        val photos = people.mapNotNull { person ->
            Profiles.photoFile(person.id).takeIf { it.isFile && it.length() > 0 }?.let { person.id to it.readBytes() }
        }.toMap()
        return BackupFormat.export(Snapshot(stores, photos))
    }

    @Suppress("UNCHECKED_CAST")
    private fun replace(ctx: Context, name: String, data: Store) {
        val edit = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
        for ((key, v) in data) when (v) {
            is String -> edit.putString(key, v)
            is Int -> edit.putInt(key, v)
            is Long -> edit.putLong(key, v)
            is Boolean -> edit.putBoolean(key, v)
            is Float -> edit.putFloat(key, v)
            is Set<*> -> edit.putStringSet(key, v as Set<String>)
            else -> error("Invalid preference")
        }
        check(edit.commit()) { "Could not save settings" }
    }

    @Synchronized
    fun import(ctx: Context, text: String) = BackupFormat.restore(text) { snapshot ->
        for (bytes in snapshot.photos.values) {
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            require(options.outWidth in 1..320 && options.outHeight in 1..320) { "Damaged profile photo" }
            requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).recycle()
        }
        val before = snapshot.stores.keys.associateWith { read(ctx, it) }
        val originals = snapshot.photos.keys.associateWith { Profiles.photoFile(it).takeIf { f -> f.exists() }?.readBytes() }
        try {
            snapshot.photos.forEach { (id, bytes) -> Profiles.photoFile(id).writeBytes(bytes) }
            snapshot.stores.forEach { (name, values) -> replace(ctx, name, values) }
        } catch (failure: Exception) {
            before.forEach { (name, values) -> runCatching { replace(ctx, name, values) } }
            originals.forEach { (id, bytes) -> runCatching {
                val file = Profiles.photoFile(id)
                if (bytes == null) file.delete() else file.writeBytes(bytes)
            } }
            throw failure
        }
    }

    /** Restart the app so everything reloads from the restored settings. */
    fun restartApp(ctx: Context) {
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) ?: return
        val pi = PendingIntent.getActivity(ctx, 7, launch, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    // ---------------- Little web page on the home network ----------------

    private var server: ServerSocket? = null
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status
    var address: String? = null; private set

    fun localIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    } catch (e: Exception) { null }

    /** True when started from "Set up from phone": the address opens the setup page instead of backup. */
    @Volatile private var setupMode = false

    fun start(ctx: Context, setup: Boolean = false): String? {
        setupMode = setup
        stop()
        val ip = localIp() ?: run { _status.value = "The stick doesn't seem to be on a network."; return null }
        val pin = (1000..9999).random().toString()
        val ss = try { ServerSocket(if (app.sideline.tv.BuildConfig.EMPIRE_BETA) 8742 else 8642) } catch (e: Exception) { ServerSocket(0) }
        server = ss
        val app = ctx.applicationContext
        address = "http://$ip:${ss.localPort}/$pin/"
        _status.value = "Waiting for your phone…"
        thread(name = "backup-server", isDaemon = true) {
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) { try { handle(app, s, pin) } catch (_: Exception) { } finally { try { s.close() } catch (_: Exception) { } } }
            }
        }
        return address
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) { }
        server = null
        address = null
    }

    private fun handle(ctx: Context, s: Socket, pin: String) {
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
        val path = parts.getOrNull(1) ?: "/"
        val out = s.getOutputStream()
        if (!path.startsWith("/$pin/")) { respond(out, 404, "text/plain", "Not found".toByteArray()); return }
        val sub = path.removePrefix("/$pin/")
        fun body(): String? {
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            if (len <= 0 || len > 20 * 1024 * 1024) return null
            val b = ByteArray(len); var read = 0
            while (read < len) { val n = input.read(b, read, len - read); if (n < 0) break; read += n }
            return String(b, 0, read, Charsets.UTF_8)
        }
        when {
            method == "GET" && (sub == "" || sub == "index.html") ->
                if (setupMode) respond(out, 200, "text/html; charset=utf-8", ctx.assets.open("setup.html").use { it.readBytes() })
                else respond(out, 200, "text/html; charset=utf-8", PAGE.toByteArray())
            method == "GET" && sub == "backup" -> respond(out, 200, "text/html; charset=utf-8", PAGE.toByteArray())
            method == "GET" && sub == "api/state" -> {
                _status.value = "Phone connected."
                respond(out, 200, "application/json; charset=utf-8", PhoneSetup.state().toByteArray())
            }
            method == "POST" && sub == "api/save" -> {
                val text = body() ?: run { respond(out, 400, "text/plain", "Nothing received".toByteArray()); return }
                try {
                    val msg = PhoneSetup.save(text)
                    _status.value = "Saved from your phone: " + (Regex("\"section\"\\s*:\\s*\"(\\w+)\"").find(text)?.groupValues?.get(1) ?: "settings")
                    respond(out, 200, "text/plain; charset=utf-8", msg.toByteArray())
                } catch (e: Exception) {
                    respond(out, 400, "text/plain; charset=utf-8", (e.message ?: "Couldn't save").toByteArray())
                }
            }
            method == "GET" && sub.startsWith("empire-tv-backup") -> {
                _status.value = "Backup downloaded."
                val name = "empire-tv-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".json"
                respond(out, 200, "application/json", export(ctx).toByteArray(), "attachment; filename=\"$name\"")
            }
            method == "POST" && sub == "restore" -> {
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len <= 0 || len > 20 * 1024 * 1024) { respond(out, 400, "text/plain", "No file received".toByteArray()); return }
                val body = ByteArray(len); var read = 0
                while (read < len) { val n = input.read(body, read, len - read); if (n < 0) break; read += n }
                try {
                    require(read == len) { "Incomplete backup" }
                    import(ctx, String(body, 0, read, Charsets.UTF_8))
                    respond(out, 200, "text/plain", "Restored. Empire TV is restarting on the TV.".toByteArray())
                    _status.value = "Restored. Restarting…"
                    Thread.sleep(1200)
                    restartApp(ctx)
                } catch (e: Exception) {
                    respond(out, 400, "text/plain", (e.message ?: "Restore failed").toByteArray())
                }
            }
            else -> respond(out, 404, "text/plain", "Not found".toByteArray())
        }
    }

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

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray, disposition: String? = null) {
        val status = when (code) { 200 -> "OK"; 400 -> "Bad Request"; else -> "Not Found" }
        val h = StringBuilder("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\nCache-Control: no-store\r\n")
        if (disposition != null) h.append("Content-Disposition: $disposition\r\n")
        h.append("\r\n")
        out.write(h.toString().toByteArray()); out.write(body); out.flush()
    }

    private const val PAGE = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Empire TV backup</title>
<style>
body{margin:0;font-family:-apple-system,Segoe UI,Roboto,sans-serif;background:#0b0f14;color:#e8eef3;display:flex;justify-content:center}
main{max-width:520px;padding:32px 20px}
h1{font-size:26px;margin:0 0 4px}h1 span{color:#22d3ee;font-weight:300}
p{color:#8fa3b5;line-height:1.5}
.card{background:#131a22;border-radius:16px;padding:20px;margin:18px 0}
a.btn,button{display:inline-block;background:#2ee59d;color:#0b0f14;font-weight:700;border:0;border-radius:999px;padding:12px 22px;font-size:16px;text-decoration:none;cursor:pointer}
button.warn{background:#ff4d5e;color:#fff}
#msg{margin-top:12px;color:#ffc94d}
input{margin:10px 0;color:#e8eef3}
</style></head><body><main>
<h1>EMPIRE <span>TV</span></h1>
<p>Backup & restore for the Empire TV app on your Fire TV.</p>
<div class="card"><h3>Download a backup</h3>
<p>Saves your accounts, favourites, hidden and renamed channels, teams, reminders, progress and keys. Includes all profiles and photos. Keep this file private. It contains IPTV logins and account keys.</p>
<a class="btn" href="empire-tv-backup.json" download>Download backup</a></div>
<div class="card"><h3>Restore from a backup</h3>
<p>This replaces everything currently set up on the TV, then restarts the app.</p>
<input type="file" id="f" accept=".json,application/json"><br>
<button class="warn" onclick="up()">Restore this backup</button><div id="msg"></div></div>
<script>
async function up(){const f=document.getElementById('f').files[0];const m=document.getElementById('msg');
if(!f){m.textContent='Choose a backup file first.';return}
if(!confirm('Replace everything on the TV with this backup?'))return;
m.textContent='Sending…';
try{const r=await fetch('restore',{method:'POST',headers:{'Content-Type':'application/json'},body:await f.text()});m.textContent=await r.text()}
catch(e){m.textContent='Sent. If the TV restarted, the restore worked.'}}
</script></main></body></html>"""
}
