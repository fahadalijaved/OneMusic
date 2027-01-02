package com.fahadali.onemusic.engine.settings

import android.content.SharedPreferences
import kotlinx.serialization.Serializable

/**
 * A typed setting: its name in the prefs file, its default, and how a value is kept in range ([clamp]). Every key is declared once,
 * in [Keys]; the default lives only there.
 *
 * A stored value that does not parse (another type under the same name, a value outside the choices) reads as the default.
 */
sealed class Key<T : Any>(val name: String, val default: T) {

    /** The value [value] is stored as: the same value when it is valid, else the nearest valid one (or the default). */
    open fun clamp(value: T): T = value

    internal abstract fun readStored(prefs: SharedPreferences): T

    internal abstract fun write(editor: SharedPreferences.Editor, value: T)

    /** [value] as a backup keeps it. */
    abstract fun toPref(value: T): PrefValue

    /** A backup's value read back; null when it is not one of this key's (another type, unreadable). Not yet clamped. */
    abstract fun fromPref(pref: PrefValue): T?

    /** The stored value, the default when there is none or it cannot be read. */
    internal fun read(prefs: SharedPreferences): T =
        if (!prefs.contains(name)) default
        else runCatching { clamp(readStored(prefs)) }.getOrDefault(default)

    override fun toString() = "Key($name)"
}

class BooleanKey(name: String, default: Boolean) : Key<Boolean>(name, default) {
    override fun readStored(prefs: SharedPreferences) = prefs.getBoolean(name, default)
    override fun write(editor: SharedPreferences.Editor, value: Boolean) {
        editor.putBoolean(name, value)
    }
    override fun toPref(value: Boolean) = PrefValue(PrefValue.BOOLEAN, value.toString())
    override fun fromPref(pref: PrefValue) = pref.value.takeIf { pref.type == PrefValue.BOOLEAN }?.toBooleanStrictOrNull()
}

/** A whole number kept inside [range]. */
class IntKey(name: String, default: Int, val range: IntRange) : Key<Int>(name, default) {
    init {
        require(default in range) { "default $default of $name is outside $range" }
    }

    override fun clamp(value: Int) = value.coerceIn(range)
    override fun readStored(prefs: SharedPreferences) = prefs.getInt(name, default)
    override fun write(editor: SharedPreferences.Editor, value: Int) {
        editor.putInt(name, value)
    }
    override fun toPref(value: Int) = PrefValue(PrefValue.INT, value.toString())
    override fun fromPref(pref: PrefValue) = pref.value.takeIf { pref.type == PrefValue.INT }?.toIntOrNull()
}

/** A whole number too big for an [IntKey] (a time in epoch ms), never negative. */
class LongKey(name: String, default: Long) : Key<Long>(name, default) {
    override fun clamp(value: Long) = value.coerceAtLeast(0L)
    override fun readStored(prefs: SharedPreferences) = prefs.getLong(name, default)
    override fun write(editor: SharedPreferences.Editor, value: Long) {
        editor.putLong(name, value)
    }
    override fun toPref(value: Long) = PrefValue(PrefValue.LONG, value.toString())
    override fun fromPref(pref: PrefValue) = pref.value.takeIf { pref.type == PrefValue.LONG }?.toLongOrNull()
}

/** A decimal number kept inside [range]; not-a-number reads as the default. */
class FloatKey(name: String, default: Float, val range: ClosedFloatingPointRange<Float>) : Key<Float>(name, default) {
    init {
        require(default in range) { "default $default of $name is outside $range" }
    }

    override fun clamp(value: Float) = if (value.isNaN()) default else value.coerceIn(range)
    override fun readStored(prefs: SharedPreferences) = prefs.getFloat(name, default)
    override fun write(editor: SharedPreferences.Editor, value: Float) {
        editor.putFloat(name, value)
    }
    override fun toPref(value: Float) = PrefValue(PrefValue.FLOAT, value.toString())
    override fun fromPref(pref: PrefValue) = pref.value.takeIf { pref.type == PrefValue.FLOAT }?.toFloatOrNull()
}

/** One of a fixed set of words ([choices]); anything else becomes the default. */
class ChoiceKey(name: String, default: String, val choices: List<String>) : Key<String>(name, default) {
    init {
        require(default in choices) { "default $default of $name is not one of $choices" }
    }

    override fun clamp(value: String) = if (value in choices) value else default
    override fun readStored(prefs: SharedPreferences) = prefs.getString(name, null) ?: default
    override fun write(editor: SharedPreferences.Editor, value: String) {
        editor.putString(name, value)
    }
    override fun toPref(value: String) = PrefValue(PrefValue.STRING, value)
    override fun fromPref(pref: PrefValue) = pref.value.takeIf { pref.type == PrefValue.STRING }
}

/** A line somebody typed, at most [most] characters of it; blank is none. */
class TextKey(name: String, private val most: Int) : Key<String>(name, "") {
    override fun clamp(value: String) = value.trim().take(most)
    override fun readStored(prefs: SharedPreferences) = prefs.getString(name, null) ?: default
    override fun write(editor: SharedPreferences.Editor, value: String) {
        editor.putString(name, value)
    }
    override fun toPref(value: String) = PrefValue(PrefValue.STRING, value)
    override fun fromPref(pref: PrefValue) = pref.value.takeIf { pref.type == PrefValue.STRING }
}

/**
 * An ordered list of strings (a string set would lose the order). Kept in one string through [ListCodec]; duplicates are dropped,
 * the first one stays, unless the list [repeats].
 */
class StringListKey(
    name: String,
    default: List<String>,
    /** Every item counts by its place, the same one twice too (the equalizer's bands); otherwise an item is in the list once. */
    private val repeats: Boolean = false,
) : Key<List<String>>(name, default) {
    override fun clamp(value: List<String>) = if (repeats) value else value.distinct()
    override fun readStored(prefs: SharedPreferences) = prefs.getString(name, null)?.let(ListCodec::decode) ?: default
    override fun write(editor: SharedPreferences.Editor, value: List<String>) {
        editor.putString(name, ListCodec.encode(value))
    }
    override fun toPref(value: List<String>) = PrefValue(PrefValue.LIST, values = value)
    override fun fromPref(pref: PrefValue) = pref.values.takeIf { pref.type == PrefValue.LIST }
}

/**
 * A list of strings in one string: every item ends with a comma, and a comma or backslash inside an item is escaped with a backslash.
 * The empty list is "", a list holding one empty item is ",".
 */
object ListCodec {
    private const val END = ','
    private const val ESCAPE = '\\'

    fun encode(items: List<String>): String = buildString {
        for (item in items) {
            for (c in item) {
                if (c == END || c == ESCAPE) append(ESCAPE)
                append(c)
            }
            append(END)
        }
    }

    fun decode(text: String): List<String> {
        val out = ArrayList<String>()
        val item = StringBuilder()
        var escaped = false
        for (c in text) {
            when {
                escaped -> { item.append(c); escaped = false }
                c == ESCAPE -> escaped = true
                c == END -> { out += item.toString(); item.clear() }
                else -> item.append(c)
            }
        }
        // A value cut short (no closing comma): what is there is still an item.
        if (item.isNotEmpty() || escaped) out += item.toString()
        return out
    }
}

/**
 * One setting as a backup keeps it, with its type, so it is read back as exactly that type. Numbers go out as text: JSON has one
 * number type, and reading 0.5 back as a Double into a Float setting is the kind of mix-up this exists to rule out.
 */
@Serializable
data class PrefValue(
    val type: String,
    val value: String? = null,
    val values: List<String> = emptyList(),
) {
    companion object {
        const val BOOLEAN = "bool"
        const val INT = "int"
        const val LONG = "long"
        const val FLOAT = "float"
        const val STRING = "string"
        const val LIST = "list"
    }
}
