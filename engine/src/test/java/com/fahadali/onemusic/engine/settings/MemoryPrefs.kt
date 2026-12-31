package com.fahadali.onemusic.engine.settings

import android.content.SharedPreferences

/** SharedPreferences held in a map, for plain JVM tests. Edits apply on apply() / commit(), as the real ones do. */
class MemoryPrefs(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {

    val values = LinkedHashMap<String, Any?>(initial)

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)
    override fun getString(key: String, defValue: String?) = if (key in values) values[key] as String? else defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?) =
        if (key in values) values[key] as MutableSet<String>? else defValues
    override fun getInt(key: String, defValue: Int) = if (key in values) values[key] as Int else defValue
    override fun getLong(key: String, defValue: Long) = if (key in values) values[key] as Long else defValue
    override fun getFloat(key: String, defValue: Float) = if (key in values) values[key] as Float else defValue
    override fun getBoolean(key: String, defValue: Boolean) = if (key in values) values[key] as Boolean else defValue
    override fun contains(key: String) = key in values
    override fun edit(): SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private val removes = HashSet<String>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { puts[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { puts[key] = values }
        override fun putInt(key: String, value: Int) = apply { puts[key] = value }
        override fun putLong(key: String, value: Long) = apply { puts[key] = value }
        override fun putFloat(key: String, value: Float) = apply { puts[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }
        override fun remove(key: String) = apply { removes += key }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clear) values.clear()
            removes.forEach { values.remove(it) }
            values.putAll(puts)
        }
    }
}
