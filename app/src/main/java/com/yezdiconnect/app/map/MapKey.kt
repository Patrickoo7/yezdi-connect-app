package com.yezdiconnect.app.map

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The rider's own key for Google's map. It stays on this phone: never in the diagnostics, the log or a backup. */
class MapKey(context: Context) {
    private val prefs = context.getSharedPreferences("map", Context.MODE_PRIVATE)
    private val _value = MutableStateFlow(prefs.getString("key", null))
    val value: StateFlow<String?> = _value.asStateFlow()

    /** False when [text] can't be a key. The key goes into the map's page, so nothing but these characters may get through. */
    fun save(text: String): Boolean {
        val key = text.trim()
        if (!Regex("[0-9A-Za-z_-]{30,100}").matches(key)) return false
        store(key)
        return true
    }

    fun remove() = store(null)

    private fun store(key: String?) {
        prefs.edit().putString("key", key).apply()
        _value.value = key
    }
}
