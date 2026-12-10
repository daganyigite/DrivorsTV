package com.rodrigue.drivorstv

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Un profil utilisateur : nom + ordre d'applis + raccourci Canal+ + filtre news. */
data class Profile(
    val id: String,
    val name: String,
    val appOrder: List<String> = emptyList(),
    val canalPkg: String = "",
    val newsFilter: String = ""
)

object Profiles {

    private const val KEY_LIST   = "profiles_list"
    private const val KEY_ACTIVE = "active_profile"
    private const val DEFAULT_ID = "default"

    fun list(prefs: SharedPreferences): List<Profile> {
        val raw = prefs.getString(KEY_LIST, null) ?: return listOf(defaultProfile())
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
                .ifEmpty { listOf(defaultProfile()) }
        } catch (_: Exception) { listOf(defaultProfile()) }
    }

    fun active(prefs: SharedPreferences): Profile {
        val id = prefs.getString(KEY_ACTIVE, DEFAULT_ID) ?: DEFAULT_ID
        return list(prefs).firstOrNull { it.id == id } ?: defaultProfile()
    }

    fun switch(prefs: SharedPreferences, id: String) {
        prefs.edit().putString(KEY_ACTIVE, id).apply()
    }

    fun save(prefs: SharedPreferences, profile: Profile) {
        val current = list(prefs).toMutableList()
        val idx = current.indexOfFirst { it.id == profile.id }
        if (idx >= 0) current[idx] = profile else current.add(profile)
        val a = JSONArray()
        for (p in current) a.put(toJson(p))
        prefs.edit().putString(KEY_LIST, a.toString()).apply()
    }

    fun delete(prefs: SharedPreferences, id: String) {
        if (id == DEFAULT_ID) return // on ne supprime pas le profil par défaut
        val current = list(prefs).filter { it.id != id }
        val a = JSONArray()
        for (p in current) a.put(toJson(p))
        prefs.edit().putString(KEY_LIST, a.toString()).apply()
        // Si c'était le profil actif, retourner au profil par défaut
        if (prefs.getString(KEY_ACTIVE, DEFAULT_ID) == id) switch(prefs, DEFAULT_ID)
    }

    fun newId(): String = "p_${System.currentTimeMillis()}"

    private fun defaultProfile() = Profile(id = DEFAULT_ID, name = "Principal")

    private fun toJson(p: Profile) = JSONObject()
        .put("id", p.id)
        .put("name", p.name)
        .put("appOrder", JSONArray(p.appOrder))
        .put("canalPkg", p.canalPkg)
        .put("newsFilter", p.newsFilter)

    private fun fromJson(o: JSONObject): Profile {
        val arr = o.optJSONArray("appOrder")
        return Profile(
            id         = o.optString("id", DEFAULT_ID),
            name       = o.optString("name", "Profil"),
            appOrder   = (0 until (arr?.length() ?: 0)).map { arr!!.optString(it) },
            canalPkg   = o.optString("canalPkg", ""),
            newsFilter = o.optString("newsFilter", "")
        )
    }
}
