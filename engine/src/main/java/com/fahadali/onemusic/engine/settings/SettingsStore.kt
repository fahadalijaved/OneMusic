package com.fahadali.onemusic.engine.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * OneMusic's settings, kept in a prefs file that only this class writes: [FILE] for the user's settings ([Keys]), [DEVICE_FILE] for
 * the phone's own state ([DeviceKeys]), each through its own instance. A second writer to the same file would overwrite
 * values it does not know about, so every setting goes through here.
 *
 * Each value is read through its typed [Key] and observed as a read-only [StateFlow]. [set] keeps the value in range first ([Key.clamp]),
 * then stores and publishes it. The file carries a [schemaVersion]; [migrate] brings an older file up to [SCHEMA_VERSION] when the store
 * opens.
 */
class SettingsStore(private val prefs: SharedPreferences) {

    private val lock = Any()
    private val flows = HashMap<String, MutableStateFlow<*>>()

    init {
        migrate()
    }

    /** The schema the file is written in: [SCHEMA_VERSION] once the store has opened it. */
    val schemaVersion: Int get() = prefs.getInt(SCHEMA_KEY, 0)

    /** [key]'s current value, observed. */
    fun <T : Any> flow(key: Key<T>): StateFlow<T> = state(key).asStateFlow()

    /** [key]'s current value. */
    operator fun <T : Any> get(key: Key<T>): T = state(key).value

    /** Stores [value] (clamped by [key]) and publishes it. */
    operator fun <T : Any> set(key: Key<T>, value: T) {
        val clamped = key.clamp(value)
        synchronized(lock) {
            prefs.edit().also { key.write(it, clamped) }.apply()
            state(key).value = clamped
        }
    }

    /** Forgets the stored value: [key] reads its default again. */
    fun <T : Any> reset(key: Key<T>) {
        synchronized(lock) {
            prefs.edit().remove(key.name).apply()
            state(key).value = key.default
        }
    }

    /** The stored values of [keys] (by default every user setting), for a backup. Values never set are left out: they are defaults. */
    fun export(keys: List<Key<*>> = Keys.all): Map<String, PrefValue> = synchronized(lock) {
        keys.filter { prefs.contains(it.name) }.associate { it.name to exported(it) }
    }

    /**
     * Replaces [keys] (by default every user setting) with [values] (a restore): a key the backup holds takes its value (kept in
     * range), any other key goes back to its default. Names that are not one of [keys] are passed over. Written at once, then
     * published. How many values were taken.
     */
    fun import(values: Map<String, PrefValue>, keys: List<Key<*>> = Keys.all): Int = synchronized(lock) {
        val editor = prefs.edit()
        val publish = ArrayList<() -> Unit>(keys.size)
        var taken = 0
        for (key in keys) {
            if (imported(key, values[key.name], editor, publish)) taken++
        }
        editor.commit()
        publish.forEach { it() }
        taken
    }

    private fun <T : Any> exported(key: Key<T>): PrefValue = key.toPref(key.read(prefs))

    private fun <T : Any> imported(
        key: Key<T>,
        pref: PrefValue?,
        editor: SharedPreferences.Editor,
        publish: MutableList<() -> Unit>,
    ): Boolean {
        val value = pref?.let(key::fromPref)?.let(key::clamp)
        if (value == null) {
            editor.remove(key.name)
            publish += { state(key).value = key.default }
            return false
        }
        key.write(editor, value)
        publish += { state(key).value = value }
        return true
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> state(key: Key<T>): MutableStateFlow<T> = synchronized(lock) {
        flows.getOrPut(key.name) { MutableStateFlow(key.read(prefs)) } as MutableStateFlow<T>
    }

    /**
     * Brings the file to [SCHEMA_VERSION]. Version 0 is a new, empty file: there is nothing to convert yet. Each later version adds a
     * step here that rewrites what changed. A file from a newer version of the app (after a downgrade) is left as it is; values that no
     * longer parse read as their defaults.
     */
    private fun migrate() {
        val stored = prefs.getInt(SCHEMA_KEY, 0)
        if (stored >= SCHEMA_VERSION) return
        prefs.edit().putInt(SCHEMA_KEY, SCHEMA_VERSION).apply()
    }

    companion object {
        /** The prefs file of the user's settings ([Keys]). Backed up. */
        const val FILE = "onemusic_settings"

        /** The prefs file of this phone's own state ([DeviceKeys]). Never backed up: the app's backup rules name it. */
        const val DEVICE_FILE = "onemusic_device"

        /** The schema this version of the app writes. */
        const val SCHEMA_VERSION = 1

        /** Where the file's schema version is kept; no [Key] may use this name. */
        const val SCHEMA_KEY = "schema_version"

        fun open(context: Context, file: String = FILE) = SettingsStore(context.getSharedPreferences(file, Context.MODE_PRIVATE))
    }
}
