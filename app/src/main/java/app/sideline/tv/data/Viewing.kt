package app.sideline.tv.data

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

data class Viewing(val country: String = "CA", val ids: Set<String> = emptySet(),
                   val libraryFirst: Boolean = true, val onlyMine: Boolean = true,
                   val free: Boolean = true, val paid: Boolean = false) {
    fun save(sp: SharedPreferences) {
        sp.edit().putString("region", country).putStringSet("subscriptions.$country", ids)
            .putBoolean("first", libraryFirst).putBoolean("only", onlyMine)
            .putBoolean("free", free).putBoolean("paid", paid).apply()
    }
    companion object {
        fun read(sp: SharedPreferences, country: String = sp.getString("region","CA") ?: "CA") =
            Viewing(country, sp.getStringSet("subscriptions.$country", emptySet()).orEmpty().toSet(),
                sp.getBoolean("first", true), sp.getBoolean("only", true),
                sp.getBoolean("free", true), sp.getBoolean("paid", false))
    }
}

data class Service(val id: String, val name: String, val logo: String?)
data class Offer(val kind: String, val service: Service)
object Listings {
    private fun service(o: JsonObject): Service? {
        val id = o.s("provider_id") ?: return null
        return Service(id, o.s("provider_name") ?: return null, TmdbApi.img(o.s("logo_path"), "w92"))
    }

    private suspend fun request(path: String, params: Map<String,String> = emptyMap()): JsonObject? =
        try { if (Tmdb.configured) Tmdb.get(path,params) else null }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }

    suspend fun regions() = request("watch/providers/regions")?.get("results").arr()?.mapNotNull {
        val o = it.obj() ?: return@mapNotNull null
        val code = o.s("iso_3166_1") ?: return@mapNotNull null
        code to (o.s("english_name") ?: code)
    }.orEmpty().distinctBy { it.first }.sortedBy { it.second }

    suspend fun providers(country: String) = listOf("movie","tv").flatMap { type ->
        request("watch/providers/$type",mapOf("watch_region" to country))?.get("results").arr()
            ?.mapNotNull { it.obj()?.let(::service) }.orEmpty()
    }.distinctBy { it.id }

    internal fun parse(o: JsonObject, v: Viewing): List<Offer> {
        val region = o["results"].obj()?.get(v.country).obj() ?: return emptyList()
        val kinds = linkedMapOf("flatrate" to "Subscription", "free" to "Free", "ads" to "With ads",
            "rent" to "Rent", "buy" to "Buy")
        return kinds.flatMap { (key,label) ->
            region[key].arr()?.mapNotNull { it.obj()?.let(::service) }.orEmpty().filter {
                when(key) {
                    "flatrate" -> !v.onlyMine || it.id in v.ids
                    "free","ads" -> v.free
                    else -> v.paid
                }
            }.map { Offer(if (key == "flatrate" && it.id in v.ids) "My subscription" else label, it) }
        }.distinctBy { it.kind to it.service.id }.sortedBy { it.kind != "My subscription" }
    }

    suspend fun offers(id: String, tv: Boolean, v: Viewing) =
        request((if(tv) "tv/" else "movie/") + id + "/watch/providers")?.let { parse(it,v) }
}
