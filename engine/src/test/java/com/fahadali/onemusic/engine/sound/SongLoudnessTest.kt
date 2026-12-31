package com.fahadali.onemusic.engine.sound

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SongLoudnessTest {

    private val store = SongLoudness(MemoryPrefs())

    @Test
    fun aLoudSongComesDownAndAQuietOneUpWithinLimits() {
        store.keep("loud", 5f)
        store.keep("quiet", -4f)
        store.keep("silent", -30f)
        store.heard("heard", -10.0)
        assertEquals(-5f, store.gainDb("loud"))
        assertEquals(4f, store.gainDb("quiet"))
        assertEquals(SongLoudness.MOST_UP_DB, store.gainDb("silent"))
        assertEquals(-4f, store.gainDb("heard"), 0.01f)
        assertEquals("nothing known", 0f, store.gainDb("other"))
    }

    @Test
    fun tagsAreReadAgainstTheirOwnReference() {
        // ReplayGain -6 dB: the file is at -12 LUFS, 2 dB over the common loudness.
        assertEquals(2f, SongLoudness.fromTag("replaygain_track_gain", "-6.00 dB")!!, 0.01f)
        // R128: 256ths of a dB from -23 LUFS.
        assertEquals(-14f + 14f - 9f + 5f, SongLoudness.fromTag("R128_TRACK_GAIN", "-1280")!!, 0.01f)
        assertNull(SongLoudness.fromTag("REPLAYGAIN_TRACK_PEAK", "0.98"))
        assertNull(SongLoudness.fromTag("REPLAYGAIN_TRACK_GAIN", "loud"))
    }
}

/** Preferences in memory, as far as [SongLoudness] uses them. */
private class MemoryPrefs : SharedPreferences {
    private val values = HashMap<String, Any?>()

    override fun getAll(): Map<String, *> = values
    override fun contains(key: String) = key in values
    override fun getFloat(key: String, defValue: Float) = values[key] as? Float ?: defValue
    override fun getInt(key: String, defValue: Int) = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long) = values[key] as? Long ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = values[key] as? Boolean ?: defValue
    override fun getString(key: String, defValue: String?) = values[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = defValues
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit() = object : SharedPreferences.Editor {
        private fun put(key: String, value: Any?) = apply { values[key] = value }
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, value: Set<String>?) = put(key, value)
        override fun remove(key: String) = apply { values.remove(key) }
        override fun clear() = apply { values.clear() }
        override fun commit() = true
        override fun apply() = Unit
    }
}
