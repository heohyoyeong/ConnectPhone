package com.connectphone.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("connectphone_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _profile = MutableStateFlow(load())
    val profile: StateFlow<PcProfile?> = _profile.asStateFlow()

    private fun load(): PcProfile? {
        val raw = prefs.getString(KEY_PROFILE, null) ?: return null
        return runCatching { json.decodeFromString<PcProfile>(raw) }.getOrNull()
    }

    fun save(profile: PcProfile) {
        prefs.edit().putString(KEY_PROFILE, json.encodeToString(profile)).apply()
        _profile.value = profile
    }

    fun clear() {
        prefs.edit().remove(KEY_PROFILE).apply()
        _profile.value = null
    }

    companion object {
        private const val KEY_PROFILE = "pc_profile_v1"
    }
}
