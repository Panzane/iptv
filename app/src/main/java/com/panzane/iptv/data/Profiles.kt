package com.panzane.iptv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** [avatar] is a position in the list of avatars. The favorites and the progress are in the [UserData] of the same id. */
data class Profile(val id: Int, val name: String, val avatar: Int)

fun List<Profile>.toJson(): String = JSONArray(map { JSONObject().put("id", it.id).put("name", it.name).put("avatar", it.avatar) }).toString()

fun profilesFromJson(json: String): List<Profile> = JSONArray(json).let { all ->
    List(all.length()) { all.getJSONObject(it) }.map { Profile(it.getInt("id"), it.getString("name"), it.optInt("avatar")) }
}

/** The people using the app. There is always at least one, who has what was kept before profiles existed. */
class ProfileRepository(context: Context) {
    private val prefs = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    private val _all = MutableStateFlow(
        prefs.getString(KEY_ALL, null)?.let { runCatching { profilesFromJson(it) }.getOrNull() }?.ifEmpty { null }
            ?: listOf(Profile(FIRST_ID, "Moi", 0))
    )
    val all: StateFlow<List<Profile>> = _all.asStateFlow()

    private val _current = MutableStateFlow(_all.value.let { all -> all.find { it.id == prefs.getInt(KEY_CURRENT, FIRST_ID) } ?: all.first() })
    val current: StateFlow<Profile> = _current.asStateFlow()

    fun select(profile: Profile) {
        _current.value = profile
        prefs.edit().putInt(KEY_CURRENT, profile.id).apply()
    }

    /** Returns its id. */
    fun add(name: String, avatar: Int): Int {
        // Never the id of a deleted profile
        val id = maxOf(prefs.getInt(KEY_LAST_ID, FIRST_ID), _all.value.maxOf { it.id }) + 1
        prefs.edit().putInt(KEY_LAST_ID, id).apply()
        save(_all.value + Profile(id, name, avatar))
        return id
    }

    fun update(profile: Profile) {
        save(_all.value.map { if (it.id == profile.id) profile else it })
        if (_current.value.id == profile.id) _current.value = profile
    }

    /** False for the last one, which has to stay. */
    fun remove(profile: Profile): Boolean {
        val others = _all.value.filter { it.id != profile.id }
        if (others.isEmpty()) return false
        if (_current.value.id == profile.id) select(others.first())
        save(others)
        return true
    }

    private fun save(all: List<Profile>) {
        _all.value = all
        prefs.edit().putString(KEY_ALL, all.toJson()).apply()
    }

    companion object {
        const val FIRST_ID = 0
        private const val KEY_ALL = "all"
        private const val KEY_CURRENT = "current"
        private const val KEY_LAST_ID = "last_id"
    }
}
