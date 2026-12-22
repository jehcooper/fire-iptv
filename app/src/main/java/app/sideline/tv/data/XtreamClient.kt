package app.sideline.tv.data

import android.util.Base64
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

/** Talks to one Xtream Codes panel via player_api.php. */
class XtreamClient(val account: Account) {
    companion object {
        /** Big lists (channels, movies, series) are read one at a time. */
        private val bigListLock = kotlinx.coroutines.sync.Mutex()
        /** A release year in a title or date (made once: making it for every movie was slow). */
        private val YEAR = Regex("\\b(19[2-9]\\d|20[0-4]\\d)\\b")
    }

    val base: String = account.server.trim().trimEnd('/').let {
        if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
    }

    private fun apiUrl(action: String?, extra: Map<String, String> = emptyMap()): String {
        val b = "$base/player_api.php".toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("That server address doesn't look right")
        b.addQueryParameter("username", account.username)
        b.addQueryParameter("password", account.password)
        if (action != null) b.addQueryParameter("action", action)
        extra.forEach { (k, v) -> b.addQueryParameter(k, v) }
        return b.build().toString()
    }

    private suspend fun call(action: String?, extra: Map<String, String> = emptyMap()): JsonElement =
        ProviderTraffic.run(base, action ?: "login") { Net.getJson(apiUrl(action, extra)) }

    class NoCache : Exception("no saved copy")

    /**
     * Big lists (channels, movies, series): saved to the stick after each download so the next launch can
     * show them instantly from [fromCache], then refresh from the provider in the background.
     */
    private suspend fun <T : Any> listCall(
        action: String, fromCache: Boolean,
        fastRead: ((java.io.File) -> List<T>?)? = null,
        saveIndex: ((java.io.File, List<T>) -> Unit)? = null,
        read: (JsonObject) -> T?,
    ): List<T> = withContext(Dispatchers.IO) {
        val f = Net.cacheDir?.let { java.io.File(it, "${account.id}_$action.json") }
        if (fromCache) {
            if (f == null || !f.exists()) throw NoCache()
            return@withContext bigListLock.withLock {
                fastRead?.invoke(f) ?: readCatalogue(Net.json, f.inputStream(), read).also { saveIndex?.invoke(f, it) }
            }
        }
        if (f == null) {
            val text = ProviderTraffic.run(base, action) { Net.getText(apiUrl(action)) }
            return@withContext bigListLock.withLock { readCatalogue(Net.json, text.byteInputStream(), read) }
        }
        // Downloaded straight to the stick (several lists can download at once), then read one at a time:
        // reading a big list takes a lot of memory, and several at once could run the stick out of memory.
        f.parentFile?.mkdirs()
        // Each download gets its own temporary file (two reloads can overlap); leftovers from an app that
        // was closed mid-download are cleared after an hour.
        val now = System.currentTimeMillis()
        f.parentFile?.listFiles { x -> x.name.startsWith(f.name) && x.name.endsWith(".tmp") && now - x.lastModified() > 3_600_000 }
            ?.forEach { try { it.delete() } catch (_: Exception) {} }
        val tmp = java.io.File(f.path + "." + System.nanoTime() + ".tmp")
        try {
            ProviderTraffic.run(base, action) { Net.download(apiUrl(action), tmp) }
            bigListLock.withLock {
                val out = readCatalogue(Net.json, tmp.inputStream(), read)
                if (out.isEmpty() && f.length() > 0) throw java.io.IOException("Empty catalogue")
                if (tmp.renameTo(f)) saveIndex?.invoke(f, out)
                out
            }
        } finally { tmp.delete() }
    }

    suspend fun login(): AccountStatus = try {
        val root = call(null).obj()
        val ui = root?.get("user_info").obj()
        if (ui == null || ui.i("auth") == 0) {
            AccountStatus(false, "Login refused. Check the username, password and server address.")
        } else {
            val exp = ui.l("exp_date")?.let {
                java.text.DateFormat.getDateInstance().format(java.util.Date(it * 1000))
            }
            val formats = ui["allowed_output_formats"].arr()?.mapNotNull {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.content
            } ?: emptyList()
            AccountStatus(
                ok = ui.s("status")?.equals("Active", ignoreCase = true) ?: true,
                message = "Status: ${ui.s("status") ?: "unknown"}",
                expires = exp,
                maxConnections = ui.i("max_connections"),
                formats = formats,
                expiresAt = ui.l("exp_date")?.takeIf { it > 0 }?.times(1000),
                activeConnections = ui.i("active_cons"),
            )
        }
    } catch (e: Exception) {
        AccountStatus(false, "Couldn't reach the server: ${e.message}")
    }

    private fun categories(o: JsonObject): Category? {
        val id = o.s("category_id") ?: return null
        return Category(account.id, id, o.s("category_name") ?: "Other")
    }

    suspend fun liveCategories(fromCache: Boolean = false) = listCall("get_live_categories", fromCache) { categories(it) }
    suspend fun vodCategories(fromCache: Boolean = false) = listCall("get_vod_categories", fromCache) { categories(it) }
    suspend fun seriesCategories(fromCache: Boolean = false) = listCall("get_series_categories", fromCache) { categories(it) }

    suspend fun liveStreams(fromCache: Boolean = false): List<Channel> = listCall<Channel>(
        "get_live_streams", fromCache,
        fastRead = { file -> LiveSnapshot.read(file, account.id).also { Diagnostics.cacheRead(it != null) } },
        saveIndex = LiveSnapshot::save,
    ) { o ->
        val id = o.i("stream_id") ?: return@listCall null
        Channel(
            accountId = account.id,
            streamId = id,
            name = o.s("name") ?: "Channel $id",
            logo = o.s("stream_icon"),
            categoryId = o.s("category_id") ?: "",
            epgId = o.s("epg_channel_id"),
            hasArchive = o.b("tv_archive"),
            archiveDays = o.i("tv_archive_duration") ?: 0,
        )
    }

    suspend fun vodStreams(fromCache: Boolean = false): List<Movie> = listCall("get_vod_streams", fromCache) { o ->
        val id = o.i("stream_id") ?: return@listCall null
        val name = o.s("name") ?: "Movie $id"
        val year = listOfNotNull(o.s("year"), o.s("release_date"), o.s("releaseDate"), name)
            .firstNotNullOfOrNull { YEAR.find(it)?.value?.toIntOrNull() }
        Movie(account.id, id, name, o.s("stream_icon"), o.s("category_id") ?: "",
            o.s("container_extension") ?: "mp4", o.s("rating"), year, o.l("added") ?: 0)
    }

    suspend fun series(fromCache: Boolean = false): List<Series> = listCall("get_series", fromCache) { o ->
        val id = o.i("series_id") ?: return@listCall null
        Series(account.id, id, o.s("name") ?: "Series $id", o.s("cover"), o.s("category_id") ?: "", o.s("plot"), o.s("rating"),
            year = (o.s("year") ?: o.s("releaseDate") ?: o.s("release_date"))?.take(4)?.toIntOrNull(),
            added = o.s("last_modified")?.toLongOrNull() ?: 0)
    }

    /** Audience rating from the provider's series info, if it has one. */
    var lastSeriesRating: String? = null
        private set

    suspend fun episodes(seriesId: Int): List<Episode> {
        val root = call("get_series_info", mapOf("series_id" to seriesId.toString())).obj() ?: return emptyList()
        lastSeriesRating = Tmdb.providerRating(root["info"].obj())
        val eps = root["episodes"]
        val out = mutableListOf<Episode>()
        // Usually {"1":[...],"2":[...]}, but some panels send a plain array of season arrays.
        val seasonLists: List<List<JsonElement>> = when (eps) {
            is JsonObject -> eps.values.mapNotNull { it.arr()?.toList() }
            else -> eps.arr()?.mapNotNull { it.arr()?.toList() } ?: emptyList()
        }
        seasonLists.flatten().mapNotNull { it.obj() }.forEach { e ->
            val info = e["info"].obj()
            out += Episode(
                accountId = account.id,
                id = e.s("id") ?: return@forEach,
                title = e.s("title") ?: "Episode",
                season = e.i("season") ?: 1,
                number = e.i("episode_num") ?: 0,
                ext = e.s("container_extension") ?: "mp4",
                image = info?.s("movie_image"),
                plot = info?.s("plot"),
            )
        }
        return out.sortedWith(compareBy({ it.season }, { it.number }))
    }

    /** Provider's own movie details (many panels copy these from TMDB). */
    suspend fun movieInfo(m: Movie): MovieInfo? = try {
        val info = call("get_vod_info", mapOf("vod_id" to m.streamId.toString())).obj()?.get("info").obj()
        if (info == null) null else {
            val backdrop = info["backdrop_path"].arr()?.firstOrNull()?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                ?: info.s("backdrop_path")
            val date = info.s("releasedate") ?: info.s("releaseDate") ?: info.s("release_date") ?: info.s("year") ?: ""
            val runtime = info.s("duration")?.let { d ->
                val p = d.split(":").mapNotNull { it.toIntOrNull() }
                if (p.size >= 2 && (p[0] > 0 || p[1] > 0)) (if (p[0] > 0) "${p[0]}h ${p[1]}m" else "${p[1]}m") else null
            } ?: info.s("episode_run_time")?.let { "$it min" } ?: ""
            MovieInfo(
                title = info.s("name") ?: info.s("o_name") ?: m.name,
                plot = info.s("plot") ?: info.s("description") ?: "",
                year = Regex("(19|20)\\d{2}").find(date)?.value ?: "",
                genre = info.s("genre") ?: "",
                runtime = runtime,
                rating = info.s("rating")?.takeIf { it != "0" && it != "0.0" } ?: "",
                director = info.s("director") ?: "",
                cast = info.s("cast") ?: info.s("actors") ?: "",
                backdrop = backdrop?.takeIf { it.startsWith("http") },
                poster = info.s("movie_image") ?: info.s("cover_big") ?: m.poster,
                certification = Tmdb.providerRating(info) ?: "",
            )
        }
    } catch (e: Exception) { null }

    suspend fun shortEpg(streamId: Int, limit: Int = 4): List<EpgItem> = try {
        call("get_short_epg", mapOf("stream_id" to streamId.toString(), "limit" to limit.toString()))
            .obj()?.get("epg_listings").arr()?.mapNotNull { it.obj() }?.mapNotNull { o ->
                EpgItem(
                    title = decode(o.s("title")),
                    description = decode(o.s("description")),
                    startRaw = o.s("start") ?: "",
                    start = o.l("start_timestamp") ?: 0,
                    end = o.l("stop_timestamp") ?: 0,
                )
            } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    private fun decode(v: String?): String {
        if (v.isNullOrBlank()) return ""
        return try { String(Base64.decode(v, Base64.DEFAULT), Charsets.UTF_8).trim() } catch (e: Exception) { v }
    }

    // ---- Playback URLs ----
    fun liveUrl(c: Channel) = "$base/live/${account.username}/${account.password}/${c.streamId}.${account.liveFormat}"
    fun movieUrl(m: Movie) = "$base/movie/${account.username}/${account.password}/${m.streamId}.${m.ext}"
    fun episodeUrl(e: Episode) = "$base/series/${account.username}/${account.password}/${e.id}.${e.ext}"

    /** Catch-up: start is the EPG's server-local "yyyy-MM-dd HH:mm:ss". */
    fun timeshiftUrl(c: Channel, startRaw: String, durationMin: Int): String? {
        val m = Regex("(\\d{4}-\\d{2}-\\d{2})[ T](\\d{2}):(\\d{2})").find(startRaw) ?: return null
        val (d, h, mi) = m.destructured
        return "$base/timeshift/${account.username}/${account.password}/$durationMin/$d:$h-$mi/${c.streamId}.ts"
    }
}
