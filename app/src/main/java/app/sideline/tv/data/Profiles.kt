package app.sideline.tv.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * People who use Empire TV. Each profile has its own Trakt account, watchlist, Continue watching, resume points,
 * favourite series and recommendations. Channels, accounts, sports and look are shared by everyone.
 * The first profile ("main") keeps the data the app had before profiles existed.
 */
object Profiles {
    @Serializable
    data class Profile(val id: String, val name: String, val avatar: String = "a:0")

    const val MAIN = "main"
    /** Number of built-in avatars ("a:0" … "a:11"). */
    const val BUILT_IN = 12

    /** Keys in the "sideline" store that belong to each person. */
    val PERSONAL_KEYS = setOf(
        "favTeams","favLeagues","leagueOpts","favConfs","followed","pinned",
        "favSeries", "watchedSeries", "watchlist",
        "traktToken", "traktRefresh", "traktExpires", "traktUser", "traktSync", "traktSyncAll", "traktExclude",
        "wlLastTrakt", "wlLastLocal", "wlSyncedOnce", "traktAuthHost",
    )

    private lateinit var sp: SharedPreferences
    private lateinit var dir: File
    private val json = Json { ignoreUnknownKeys = true }
    private val ser = ListSerializer(Profile.serializer())

    private val _all = MutableStateFlow<List<Profile>>(emptyList())
    val all: StateFlow<List<Profile>> = _all
    var currentId: String = MAIN
        private set
    val current: Profile get() = _all.value.firstOrNull { it.id == currentId } ?: _all.value.first()
    /** Bumped when a picture changes, so images reload. */
    val photoVersion = MutableStateFlow(0)

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("profiles", Context.MODE_PRIVATE)
        dir = File(ctx.filesDir, "avatars").apply { mkdirs() }
        val list = try { sp.getString("list", null)?.let { json.decodeFromString(ser, it) } } catch (e: Exception) { null }
        _all.value = list?.takeIf { it.isNotEmpty() } ?: listOf(Profile(MAIN, "Me", "a:0"))
        currentId = sp.getString("current", MAIN)?.takeIf { id -> _all.value.any { it.id == id } } ?: _all.value.first().id
    }

    private fun save(list: List<Profile>) {
        _all.value = list
        sp.edit().putString("list", json.encodeToString(ser, list)).apply()
    }

    /** SharedPreferences file name for something kept per person ("progress", "resume", …). */
    fun store(base: String, id: String = currentId) = if (id == MAIN) base else "${base}_p_$id"

    fun photoFile(id: String) = File(dir, "$id.jpg")

    fun add(name: String): Profile {
        val p = Profile("p" + System.currentTimeMillis().toString(36), name.trim().ifBlank { "Guest" }, "a:${_all.value.size % BUILT_IN}")
        save(_all.value + p)
        return p
    }

    fun rename(id: String, name: String) = save(_all.value.map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it })

    fun setAvatar(id: String, avatar: String) {
        save(_all.value.map { if (it.id == id) it.copy(avatar = avatar) else it })
        photoVersion.value++
    }

    /** Saves an uploaded picture (JPEG/PNG bytes), shrunk to 320 px. */
    fun setPhoto(id: String, bytes: ByteArray): Boolean = try {
        val src = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalArgumentException()
        val side = minOf(src.width, src.height)
        val square = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val small = android.graphics.Bitmap.createScaledBitmap(square, 320, 320, true)
        photoFile(id).outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
        setAvatar(id, "photo")
        true
    } catch (e: Exception) { false }

    /** Removes a profile and everything kept for it (not "main"). */
    fun delete(ctx: Context, id: String) {
        if (id == MAIN || _all.value.size <= 1) return
        save(_all.value.filter { it.id != id })
        photoFile(id).delete()
        for (base in listOf("sideline", "progress", "resume", "trakt_new_episodes", "trakt_outbox", "sports27", "viewing", "reminders")) {
            ctx.getSharedPreferences(store(base, id), Context.MODE_PRIVATE).edit().clear().apply()
        }
        if (currentId == id) sp.edit().putString("current", MAIN).commit()
    }

    /** Switches person: the app restarts in a moment so everything loads for them. */
    fun switchTo(ctx: Context, id: String) {
        if (id == currentId) return
        sp.edit().putString("current", id).commit()
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ctx.startActivity(launch)
        Runtime.getRuntime().exit(0)
    }
}

/**
 * The app's main settings store, with the personal keys ([Profiles.PERSONAL_KEYS]) kept in the current
 * person's own store. Everything else is shared.
 */
class RoutedPrefs(private val shared: SharedPreferences, private val personal: SharedPreferences) : SharedPreferences {
    private fun pick(key: String?) = if (key != null && key in Profiles.PERSONAL_KEYS && personal !== shared) personal else shared

    override fun getAll(): MutableMap<String, *> = HashMap<String, Any?>(shared.all).apply {
        if (personal !== shared) { keys.removeAll(Profiles.PERSONAL_KEYS); putAll(personal.all) }
    }
    override fun getString(key: String?, defValue: String?): String? = pick(key).getString(key, defValue)
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = pick(key).getStringSet(key, defValues)
    override fun getInt(key: String?, defValue: Int): Int = pick(key).getInt(key, defValue)
    override fun getLong(key: String?, defValue: Long): Long = pick(key).getLong(key, defValue)
    override fun getFloat(key: String?, defValue: Float): Float = pick(key).getFloat(key, defValue)
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = pick(key).getBoolean(key, defValue)
    override fun contains(key: String?): Boolean = pick(key).contains(key)
    override fun edit(): SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {
        shared.registerOnSharedPreferenceChangeListener(l); if (personal !== shared) personal.registerOnSharedPreferenceChangeListener(l)
    }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {
        shared.unregisterOnSharedPreferenceChangeListener(l); if (personal !== shared) personal.unregisterOnSharedPreferenceChangeListener(l)
    }

    private inner class Editor : SharedPreferences.Editor {
        private val a = shared.edit()
        private val b = if (personal !== shared) personal.edit() else a
        private fun e(key: String?) = if (key != null && key in Profiles.PERSONAL_KEYS) b else a
        override fun putString(key: String?, value: String?) = apply { e(key).putString(key, value) }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { e(key).putStringSet(key, values) }
        override fun putInt(key: String?, value: Int) = apply { e(key).putInt(key, value) }
        override fun putLong(key: String?, value: Long) = apply { e(key).putLong(key, value) }
        override fun putFloat(key: String?, value: Float) = apply { e(key).putFloat(key, value) }
        override fun putBoolean(key: String?, value: Boolean) = apply { e(key).putBoolean(key, value) }
        override fun remove(key: String?) = apply { e(key).remove(key) }
        override fun clear() = apply { a.clear(); if (b !== a) b.clear() }
        override fun commit(): Boolean { val r = a.commit(); return if (b !== a) b.commit() && r else r }
        override fun apply() { a.apply(); if (b !== a) b.apply() }
    }
}
