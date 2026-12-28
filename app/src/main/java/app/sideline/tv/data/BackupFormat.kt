package app.sideline.tv.data

import kotlinx.serialization.json.*
import kotlinx.serialization.encodeToString
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal typealias Store = Map<String, Any>
internal data class Snapshot(val stores: Map<String, Store>, val photos: Map<String, ByteArray>)

@OptIn(ExperimentalEncodingApi::class)
internal object BackupFormat {
    private val legacy = setOf("sideline", "progress", "resume", "reminders")
    private val personal = legacy + setOf("sports27", "viewing", "trakt_new_episodes")

    fun people(store: Store): List<Profiles.Profile> {
        val list = if ("list" in store) Json.decodeFromString<List<Profiles.Profile>>(store.getValue("list") as String)
            else listOf(Profiles.Profile("main", "Me"))
        val ids = list.map { it.id }
        require("main" in ids && ids.distinct().size == ids.size)
        require(ids.all { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) })
        require("current" !in store || (store["current"] as String) in ids)
        return list
    }

    fun names(profiles: List<Profiles.Profile>) = profiles.flatMap { p ->
        personal.map { Profiles.store(it, p.id) }
    }.toSet() + "profiles"

    private fun typed(value: Any) = buildJsonObject {
        when (value) {
            is String -> { put("t", "s"); put("v", value) }
            is Boolean -> { put("t", "b"); put("v", value) }
            is Int -> { put("t", "i"); put("v", value) }
            is Long -> { put("t", "l"); put("v", value) }
            is Float -> { require(value.isFinite()); put("t", "f"); put("v", value) }
            is Set<*> -> { put("t", "ss"); putJsonArray("v") { value.forEach { add(JsonPrimitive(it as String)) } } }
            else -> error("Invalid preference")
        }
    }

    private fun string(v: JsonElement) = v.jsonPrimitive.also { require(it.isString) }.content
    private fun read(el: JsonElement): Any {
        val obj = el.jsonObject
        require(obj.keys == setOf("t", "v"))
        val v = obj.getValue("v")
        val type = string(obj.getValue("t"))
        if (type == "s") return string(v)
        if (type == "ss") return v.jsonArray.map(::string).toSet()
        val p = v.jsonPrimitive
        require(!p.isString)
        return when (type) {
            "b" -> p.boolean
            "i" -> p.int
            "l" -> p.long
            "f" -> p.float.also { require(it.isFinite()) }
            else -> error("Unknown preference type")
        }
    }

    // Detect accidental damage, including a syntactically valid edit to a setting.
    private fun checksum(body: JsonObject) = java.util.zip.CRC32().apply {
        update(body.toString().toByteArray())
    }.value

    /** Only repair the exported copy. Existing backups still undergo strict validation. */
    fun export(snapshot: Snapshot): String {
        val store = snapshot.stores.getValue("profiles")
        val profiles = people(store)
        val repaired = profiles.mapIndexed { index, profile ->
            if (profile.avatar == "photo" && profile.id !in snapshot.photos)
                profile.copy(avatar = "a:" + (index % Profiles.BUILT_IN))
            else profile
        }
        if (repaired == profiles) return encode(snapshot)
        val updated = store + ("list" to Json.encodeToString(repaired))
        return encode(snapshot.copy(stores = snapshot.stores + ("profiles" to updated)))
    }

    fun encode(snapshot: Snapshot): String {
        val body = buildJsonObject {
            put("app", "Empire TV")
            put("format", 2)
            put("created", System.currentTimeMillis())
            put("prefs", JsonObject(snapshot.stores.mapValues { (_, store) -> JsonObject(store.mapValues { typed(it.value) }) }))
            put("avatars", JsonObject(snapshot.photos.mapValues { JsonPrimitive(Base64.encode(it.value)) }))
        }
        return JsonObject(body + ("checksum" to JsonPrimitive(checksum(body)))).toString()
    }

    fun decode(text: String): Snapshot {
        val root = Json.parseToJsonElement(text).jsonObject
        require(root["app"] == JsonPrimitive("Empire TV"))
        val old = root["format"] == JsonPrimitive(1)
        require(old || root["format"] == JsonPrimitive(2))
        if (!old) require(root["checksum"] == JsonPrimitive(checksum(JsonObject(root - "checksum"))))
        val stores = root.getValue("prefs").jsonObject.mapValues { (_, entries) ->
            entries.jsonObject.mapValues { read(it.value) }
        }
        if (old) {
            require(stores.keys == legacy && "avatars" !in root)
            return Snapshot(stores, emptyMap())
        }
        val profiles = people(stores.getValue("profiles"))
        require(stores.keys == names(profiles))
        val photos = root.getValue("avatars").jsonObject.mapValues { (_, data) ->
            Base64.decode(string(data)).also { require(it.isNotEmpty()) }
        }
        require(photos.keys.all { id -> profiles.any { it.id == id } })
        require(profiles.all { it.avatar != "photo" || it.id in photos })
        return Snapshot(stores, photos)
    }

    fun restore(text: String, write: (Snapshot) -> Unit) {
        val snapshot = try { decode(text) } catch (_: Exception) {
            throw IllegalArgumentException("This is not an Empire TV backup or the file is damaged.")
        }
        write(snapshot)
    }
}
