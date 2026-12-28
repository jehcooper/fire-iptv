package app.sideline.tv.data

import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Everything the title pages, search and "More like this" need from TMDB:
 * full details (cast, trailers, recommendations, seasons), episode lists, people, genres and keywords.
 * Results are cached in memory for the session.
 */
object TmdbApi {
    data class Person(val id: String, val name: String, val role: String, val photo: String?)
    data class Video(val key: String, val name: String, val type: String, val official: Boolean)
    data class SeasonInfo(val number: Int, val name: String, val episodes: Int, val poster: String?, val year: String)
    data class Details(
        val id: String, val isTv: Boolean, val title: String, val year: String, val overview: String, val tagline: String,
        val genres: List<Pair<String, String>>, val runtime: Int?, val score: Double?, val poster: String?, val backdrop: String?,
        val certification: String, val cast: List<Person>, val crew: String, val trailers: List<Video>,
        val more: List<Discover.Title>, val seasons: List<SeasonInfo>, val status: String, val network: String,
        val logo: String? = null, val tags: List<Keyword> = emptyList(),
        val makers: List<Person> = emptyList(), val studios: String = "", val countries: String = "",
        val imdbId: String? = null,
        /** Film series this movie belongs to (TMDB collection id, name). */
        val collection: Pair<String, String>? = null,
    ) {
        fun asTitle() = Discover.Title(id, isTv, title, year, overview, poster, backdrop, score)
    }
    data class Ep(val season: Int, val number: Int, val name: String, val overview: String, val still: String?, val air: String,
                  val runtime: Int?, val score: Double?)
    data class Genre(val id: String, val name: String, val isTv: Boolean)
    data class PersonHit(val id: String, val name: String, val photo: String?, val knownFor: String, val dept: String)
    data class Keyword(val id: String, val name: String)

    private val details = java.util.concurrent.ConcurrentHashMap<String, Details>()
    private val seasons = java.util.concurrent.ConcurrentHashMap<String, List<Ep>>()
    private val ids = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var genreCache: List<Genre>? = null

    fun img(path: String?, size: String) = path?.takeIf { it.isNotBlank() }?.let { "https://image.tmdb.org/t/p/$size$it" }

    fun title(o: JsonObject, forceTv: Boolean? = null): Discover.Title? {
        val type = o.s("media_type")
        if (type == "person") return null
        val tv = forceTv ?: (type == "tv" || (o.s("name") != null && o.s("title") == null))
        return Discover.Title(
            tmdbId = o.s("id") ?: return null, isTv = tv,
            title = o.s("title") ?: o.s("name") ?: return null,
            year = (o.s("release_date") ?: o.s("first_air_date") ?: "").take(4),
            overview = o.s("overview") ?: "",
            poster = img(o.s("poster_path"), "w342"), backdrop = img(o.s("backdrop_path"), "w1280"),
            score = o.s("vote_average")?.toDoubleOrNull()?.takeIf { it > 0 },
            genreIds = o["genre_ids"].arr()?.mapNotNull { it.s() } ?: emptyList(),
            popularity = o.s("popularity")?.toDoubleOrNull() ?: 0.0,
        )
    }

    private fun pick(byCountry: Map<String, String>): String =
        byCountry["US"]?.takeIf { it.isNotBlank() }
            ?: byCountry["CA"]?.takeIf { it.isNotBlank() }
            ?: byCountry.values.firstOrNull { it.isNotBlank() } ?: ""

    private val featureLogos = java.util.concurrent.ConcurrentHashMap<String,String>()
    private fun englishLogo(images: JsonObject?) = images?.get("logos").arr()?.mapNotNull { it.obj() }
        ?.firstOrNull { it.s("iso_639_1") == "en" && it.s("file_path")?.endsWith(".png") == true }
        ?.let { img(it.s("file_path"), "w500") }

    suspend fun featureLogo(id: String): String? {
        details["movie:$id"]?.let { return it.logo }
        featureLogos[id]?.let { return it.ifBlank { null } }
        val images = Tmdb.get("movie/$id/images",mapOf("include_image_language" to "en")) ?: return null
        return englishLogo(images).also { featureLogos[id] = it.orEmpty() }
    }

    /** Full details for one movie or show. Null if TMDB cannot be reached. */
    suspend fun details(id: String, isTv: Boolean): Details? {
        val ck = (if (isTv) "tv:" else "movie:") + id
        details[ck]?.let { return it }
        return try {
            val extra = if (isTv) "credits,videos,recommendations,similar,content_ratings,aggregate_credits,external_ids"
                else "credits,videos,recommendations,similar,release_dates"
            val o = Tmdb.get((if (isTv) "tv/" else "movie/") + id, mapOf("append_to_response" to "$extra,keywords,images", "include_image_language" to "en,null", "include_video_language" to "en,null"))
                ?: return null
            val cert = if (isTv) pick(o["content_ratings"].obj()?.get("results").arr()?.mapNotNull { it.obj() }
                    ?.associate { (it.s("iso_3166_1") ?: "") to (it.s("rating") ?: "") } ?: emptyMap())
                else pick(o["release_dates"].obj()?.get("results").arr()?.mapNotNull { it.obj() }?.associate { c ->
                    (c.s("iso_3166_1") ?: "") to (c["release_dates"].arr()?.mapNotNull { it.obj()?.s("certification") }?.firstOrNull { it.isNotBlank() } ?: "")
                } ?: emptyMap())
            val castJson = (o["aggregate_credits"].obj() ?: o["credits"].obj())?.get("cast").arr()?.mapNotNull { it.obj() } ?: emptyList()
            val cast = castJson.take(20).mapNotNull { c ->
                Person(c.s("id") ?: return@mapNotNull null, c.s("name") ?: return@mapNotNull null,
                    c.s("character") ?: c["roles"].arr()?.firstOrNull()?.obj()?.s("character") ?: "", img(c.s("profile_path"), "w185"))
            }
            val crewJson = o["credits"].obj()?.get("crew").arr()?.mapNotNull { it.obj() } ?: emptyList()
            val crew = if (isTv) o["created_by"].arr()?.mapNotNull { it.obj()?.s("name") }?.takeIf { it.isNotEmpty() }?.let { "Created by " + it.joinToString(", ") } ?: ""
                else crewJson.filter { it.s("job") == "Director" }.mapNotNull { it.s("name") }.takeIf { it.isNotEmpty() }?.let { "Directed by " + it.joinToString(", ") } ?: ""
            val videos = o["videos"].obj()?.get("results").arr()?.mapNotNull { it.obj() }
                ?.filter { it.s("site") == "YouTube" }
                ?.mapNotNull { v -> v.s("key")?.let { Video(it, v.s("name") ?: "Trailer", v.s("type") ?: "", v.s("official") == "true") } }
                ?.sortedWith(compareBy({ it.type != "Trailer" }, { !it.official }, { it.type != "Teaser" })) ?: emptyList()
            val recs = o["recommendations"].obj()?.get("results").arr()?.mapNotNull { it.obj()?.let { j -> title(j, isTv) } } ?: emptyList()
            val sim = o["similar"].obj()?.get("results").arr()?.mapNotNull { it.obj()?.let { j -> title(j, isTv) } } ?: emptyList()
            val runtime = if (isTv) o["episode_run_time"].arr()?.firstOrNull()?.s()?.toIntOrNull() else o.s("runtime")?.toIntOrNull()
            Details(
                id = id, isTv = isTv,
                title = o.s("title") ?: o.s("name") ?: "",
                year = (o.s("release_date") ?: o.s("first_air_date") ?: "").take(4),
                overview = o.s("overview") ?: "", tagline = o.s("tagline") ?: "",
                genres = o["genres"].arr()?.mapNotNull { g -> g.obj()?.let { (it.s("id") ?: "") to (it.s("name") ?: "") } } ?: emptyList(),
                runtime = runtime?.takeIf { it > 0 },
                score = o.s("vote_average")?.toDoubleOrNull()?.takeIf { it > 0 },
                poster = img(o.s("poster_path"), "w500"), backdrop = img(o.s("backdrop_path"), "w1280"),
                logo = englishLogo(o["images"].obj()),
                tags = o["keywords"].obj()?.get(if (isTv) "results" else "keywords").arr()?.mapNotNull {
                    val k = it.obj() ?: return@mapNotNull null
                    Keyword(k.s("id") ?: return@mapNotNull null, k.s("name") ?: return@mapNotNull null)
                }.orEmpty().distinctBy { it.id },
                makers = (o["created_by"].arr()?.mapNotNull { it.obj() }.orEmpty() + crewJson.filter {
                    it.s("job") in listOf("Director","Screenplay","Writer","Original Music Composer")
                }.sortedBy { it.s("job") != "Director" }).mapNotNull {
                    Person(it.s("id") ?: return@mapNotNull null, it.s("name") ?: return@mapNotNull null,
                        it.s("job") ?: "Creator", img(it.s("profile_path"), "w185"))
                }.distinctBy { it.id to it.role },
                studios = o["production_companies"].arr()?.mapNotNull { it.obj()?.s("name") }.orEmpty().joinToString(", "),
                countries = o["production_countries"].arr()?.mapNotNull { it.obj()?.s("name") }.orEmpty().joinToString(", "),
                certification = cert, cast = cast, crew = crew, trailers = videos,
                more = (recs + sim).distinctBy { it.tmdbId }.filter { it.tmdbId != id }.take(30),
                seasons = o["seasons"].arr()?.mapNotNull { it.obj() }?.mapNotNull { s ->
                    SeasonInfo(s.s("season_number")?.toIntOrNull() ?: return@mapNotNull null, s.s("name") ?: "",
                        s.s("episode_count")?.toIntOrNull() ?: 0, img(s.s("poster_path"), "w342"), (s.s("air_date") ?: "").take(4))
                }?.filter { it.episodes > 0 } ?: emptyList(),
                status = o.s("status") ?: "",
                network = o["networks"].arr()?.firstOrNull()?.obj()?.s("name") ?: "",
                imdbId = (o.s("imdb_id") ?: o["external_ids"].obj()?.s("imdb_id"))?.takeIf { it.startsWith("tt") },
                collection = o["belongs_to_collection"].obj()?.let { c -> c.s("id")?.let { it to (c.s("name") ?: "Collection") } },
            ).also { details[ck] = it }
        } catch (e: Exception) { null }
    }

    private val collections = java.util.concurrent.ConcurrentHashMap<String, List<Discover.Title>>()

    /** Every film in a series (TMDB collection), in release order. */
    suspend fun collection(id: String): List<Discover.Title> {
        collections[id]?.let { return it }
        return try {
            val parts = Tmdb.get("collection/$id")?.get("parts").arr()?.mapNotNull { it.obj() }.orEmpty()
                .sortedBy { (it.s("release_date") ?: "9999").ifBlank { "9999" } }
                .mapNotNull { title(it, false) }
            parts.also { if (it.isNotEmpty()) collections[id] = it }
        } catch (e: Exception) { emptyList() }
    }

    /** Episode list of one season (names, descriptions, stills, air dates). */
    suspend fun season(tvId: String, n: Int): List<Ep>? {
        val ck = "$tvId:$n"
        seasons[ck]?.let { return it }
        return try {
            val o = Tmdb.get("tv/$tvId/season/$n") ?: return null
            o["episodes"].arr()?.mapNotNull { it.obj() }?.mapNotNull { e ->
                Ep(n, e.s("episode_number")?.toIntOrNull() ?: return@mapNotNull null, e.s("name") ?: "", e.s("overview") ?: "",
                    img(e.s("still_path"), "w300"), e.s("air_date") ?: "", e.s("runtime")?.toIntOrNull(), e.s("vote_average")?.toDoubleOrNull()?.takeIf { it > 0 })
            }?.also { seasons[ck] = it }
        } catch (e: Exception) { null }
    }

    /** TMDB id for a title in your library (by cleaned name and year). Null if not found. */
    suspend fun findId(name: String, year: String?, isTv: Boolean): String? {
        val ck = "${if (isTv) "tv" else "m"}|$name|$year"
        ids[ck]?.let { return it.ifBlank { null } }
        return try {
            fun q(withYear: Boolean): Map<String, String> = buildMap {
                put("query", name)
                if (withYear && !year.isNullOrBlank()) put(if (isTv) "first_air_date_year" else "year", year)
            }
            val path = if (isTv) "search/tv" else "search/movie"
            val hits = Tmdb.get(path, q(true))?.get("results").arr()?.mapNotNull { it.obj() }.orEmpty()
                .ifEmpty { if (!year.isNullOrBlank()) Tmdb.get(path, q(false))?.get("results").arr()?.mapNotNull { it.obj() }.orEmpty() else emptyList() }
            val want = Discover.norm(name)
            val best = hits.firstOrNull { Discover.norm(it.s("title") ?: it.s("name") ?: "") == want } ?: hits.firstOrNull()
            if (isTv) img(best?.s("backdrop_path"), "w780")?.let {
                loadPosters()
                if (stills.put(ck, it) == null) try { posterFile().appendText("@still\t$ck\t$it\n") } catch (_: Exception) {}
            }
            img(best?.s("poster_path"), "w500")?.let {
                savePoster("${if (isTv) "tv" else "m"}|$name|$year", it, best?.get("genre_ids").arr()?.mapNotNull { g -> g.s() }?.joinToString(",") ?: "")
            }
            (best?.s("id") ?: "").also { ids[ck] = it }.ifBlank { null }
        } catch (e: Exception) { null }
    }

    // ---- Sharper posters for your library (kept on disk so each title is looked up once) ----
    private val posters = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val stills = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun still(name: String, year: String?): String? {
        loadPosters()
        return stills["tv|$name|$year"]
    }
    private val posterGenres = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var postersLoaded = false
    private fun posterFile() = java.io.File(Net.cacheDir ?: java.io.File("/tmp"), "tmdb_posters.txt")
    private fun loadPosters() {
        if (postersLoaded) return
        postersLoaded = true
        try {
            posterFile().takeIf { it.exists() }?.forEachLine { l ->
                val f = l.split('\t')
                if (f.size == 3 && f[0] == "@still") stills[f[1]] = f[2]
                else if (f.size >= 2) { posters[f[0]] = f[1]; if (f.size >= 3 && f[2].isNotBlank()) posterGenres[f[0]] = f[2] }
            }
        } catch (_: Exception) {}
    }
    private fun savePoster(key: String, url: String, genres: String = "") {
        loadPosters()
        if (genres.isNotBlank()) posterGenres[key] = genres
        if (posters.put(key, url) == null) try { posterFile().appendText("$key\t$url\t$genres\n") } catch (_: Exception) {}
    }
    /** Genre names (e.g. "Sci-Fi") for a library title once it has been matched; empty until then. */
    fun cachedGenres(name: String, year: String?, isTv: Boolean): List<String> {
        loadPosters()
        val ids = posterGenres["${if (isTv) "tv" else "m"}|$name|$year"]?.split(',') ?: return emptyList()
        val g = genreCache ?: return emptyList()
        return ids.mapNotNull { id -> g.firstOrNull { it.id == id && it.isTv == isTv }?.name ?: g.firstOrNull { it.id == id }?.name }
    }
    /** TMDB poster already known for a library title (no network). */
    fun cachedPoster(name: String, year: String?, isTv: Boolean): String? { loadPosters(); return posters["${if (isTv) "tv" else "m"}|$name|$year"] }
    /** TMDB poster for a library title (one search, then remembered). */
    suspend fun poster(name: String, year: String?, isTv: Boolean): String? {
        cachedPoster(name, year, isTv)?.let { return it }
        findId(name, year, isTv)
        return cachedPoster(name, year, isTv)
    }

    /** Titles and people matching what you typed. */
    suspend fun search(query: String): Pair<List<Discover.Title>, List<PersonHit>> {
        val results = coroutineScope {
            (1..2).map { page -> async {
                try {
                    val response = Tmdb.get("search/multi", mapOf("query" to query, "page" to page.toString(), "include_adult" to "false"))
                    requireNotNull(response?.get("results").arr()) { "Missing TMDB results" }.mapNotNull { it.obj() }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                  catch (e: Exception) { if (page == 1) throw e else emptyList() }
            } }.awaitAll().flatten()
        }
        val titles = results.mapNotNull { title(it) }.distinctBy { (if (it.isTv) "t" else "m") + it.tmdbId }
        val people = results.filter { it.s("media_type") == "person" }.mapNotNull { p ->
            PersonHit(p.s("id") ?: return@mapNotNull null, p.s("name") ?: return@mapNotNull null, img(p.s("profile_path"), "w185"),
                p["known_for"].arr()?.mapNotNull { it.obj()?.let { k -> k.s("title") ?: k.s("name") } }?.take(3)?.joinToString(", ") ?: "",
                p.s("known_for_department") ?: "")
        }
        return titles to people
    }

    suspend fun keywords(query: String): List<Keyword> = try {
        Tmdb.get("search/keyword", mapOf("query" to query))?.get("results").arr()?.mapNotNull { it.obj() }
            ?.mapNotNull { Keyword(it.s("id") ?: return@mapNotNull null, it.s("name") ?: return@mapNotNull null) }?.take(8) ?: emptyList()
    } catch (e: Exception) { emptyList() }

    data class Profile(val biography: String = "", val facts: String = "", val portrait: String? = null)

    internal fun profileFrom(o: JsonObject): Profile {
        val facts = listOfNotNull(o.s("known_for_department"),
            o.s("birthday")?.let { "Born $it" }, o.s("place_of_birth"),
            o.s("deathday")?.let { "Died $it" }).joinToString("  ·  ")
        return Profile(o.s("biography")?.trim().orEmpty(), facts, img(o.s("profile_path"), "h632"))
    }

    suspend fun personProfile(id: String): Profile = try {
        Tmdb.get("person/$id")?.let { profileFrom(it) } ?: Profile()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) { Profile() }

    /** Everything a person acted in or made, most popular first. */
    suspend fun personCredits(personId: String) = filmography(personId)["All"].orEmpty()
    suspend fun filmography(personId: String): Map<String,List<Discover.Title>> = try {
        val o = Tmdb.get("person/$personId/combined_credits")
        val all = listOf("cast","crew").flatMap { group ->
            o?.get(group).arr()?.mapNotNull {
                val j = it.obj() ?: return@mapNotNull null
                (if (group == "cast") "Acting" else j.s("department") ?: "Crew") to
                    (title(j) ?: return@mapNotNull null)
            }.orEmpty()
        }.sortedByDescending { it.second.popularity }
        (mapOf("All" to all.map { it.second }) + all.groupBy({ it.first }, { it.second }))
            .mapValues { entry -> entry.value.distinctBy { it.isTv to it.tmdbId } }
    } catch (_: Exception) { emptyMap() }

    /** Movie and TV genres (names from TMDB). */
    suspend fun genres(): List<Genre> {
        genreCache?.let { return it }
        return try {
            val m = Tmdb.get("genre/movie/list")?.get("genres").arr()?.mapNotNull { it.obj() }
                ?.mapNotNull { Genre(it.s("id") ?: return@mapNotNull null, it.s("name") ?: "", false) }.orEmpty()
            val t = Tmdb.get("genre/tv/list")?.get("genres").arr()?.mapNotNull { it.obj() }
                ?.mapNotNull { Genre(it.s("id") ?: return@mapNotNull null, it.s("name") ?: "", true) }.orEmpty()
            (m + t).also { if (it.isNotEmpty()) genreCache = it }
        } catch (e: Exception) { emptyList() }
    }

    /** Genre names for a title's genre ids (empty until the genre list has loaded). */
    fun genreNames(t: Discover.Title): List<String> {
        val g = genreCache ?: return emptyList()
        return t.genreIds.mapNotNull { id -> g.firstOrNull { it.id == id && it.isTv == t.isTv }?.name ?: g.firstOrNull { it.id == id }?.name }
    }

    /** Popular titles in a genre or with a keyword (several pages). */
    suspend fun discover(isTv: Boolean, genreId: String? = null, keywordId: String? = null, pages: Int = 3, filters: Map<String,String> = emptyMap()): List<Discover.Title> =
        (1..pages).flatMap { p ->
            try {
                val params = buildMap {
                    put("sort_by", "popularity.desc"); put("page", "$p"); put("vote_count.gte", "20")
                    putAll(filters)
                    genreId?.let { put("with_genres", it) }
                    keywordId?.let { put("with_keywords", it) }
                }
                Tmdb.get(if (isTv) "discover/tv" else "discover/movie", params)?.get("results").arr()?.mapNotNull { it.obj()?.let { j -> title(j, isTv) } }.orEmpty()
            } catch (e: Exception) { emptyList() }
        }.distinctBy { it.tmdbId }
}
