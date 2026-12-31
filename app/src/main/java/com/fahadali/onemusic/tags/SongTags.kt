package com.fahadali.onemusic.tags

/**
 * What of a song file's tags can be edited, in the order the page shows it. [property] is the tag's name in TagLib, which is the same
 * for every kind of file.
 */
enum class TagField(val property: String) {
    TITLE("TITLE"),
    ARTIST("ARTIST"),
    ALBUM("ALBUM"),
    ALBUM_ARTIST("ALBUMARTIST"),
    GENRE("GENRE"),
    YEAR("DATE"),
    TRACK("TRACKNUMBER"),
}

/** Between the text a field shows and the tags as they are in the file. */
object SongTags {

    /** Each field's text, "" for a tag the file doesn't have. */
    fun read(properties: Map<String, List<String>>): Map<TagField, String> = TagField.entries.associateWith { field ->
        val values = properties[field.property].orEmpty().map(String::trim).filter(String::isNotEmpty)
        when (field) {
            // "2021-05-07" is 2021; anything else stays as it is.
            TagField.YEAR -> values.firstOrNull().orEmpty().let { date -> YEAR.find(date)?.value ?: date }
            // "3/12" is 3 of 12.
            TagField.TRACK -> values.firstOrNull().orEmpty().substringBefore('/').trim()
            // A song by several artists has a value for each.
            else -> values.joinToString(", ")
        }
    }

    /** The fields of [after] that differ from [before] ([same]). */
    fun changed(before: Map<TagField, String>, after: Map<TagField, String>): Map<TagField, String> =
        after.mapValues { it.value.trim() }.filter { (field, text) -> !same(field, text, before[field].orEmpty()) }

    /** Whether two texts say the same: spaces around them don't count, and track 07 is track 7 (M4A files keep it as a number). */
    fun same(field: TagField, a: String, b: String): Boolean {
        val x = a.trim()
        val y = b.trim()
        return x == y || (field == TagField.TRACK && x.toIntOrNull() != null && x.toIntOrNull() == y.toIntOrNull())
    }

    /**
     * [properties] with [changes] in them. Every other tag stays exactly as it was: a date with its month and day, several artists,
     * and whatever other apps have written.
     */
    fun edited(properties: Map<String, List<String>>, changes: Map<TagField, String>): Map<String, List<String>> {
        val out = LinkedHashMap(properties)
        for ((field, text) in changes) {
            when {
                text.isEmpty() -> out.remove(field.property)
                field == TagField.TRACK -> {
                    val total = properties[field.property]?.firstOrNull()?.substringAfter('/', "")?.trim().orEmpty()
                    out[field.property] = listOf(if (total.isEmpty()) text else "$text/$total")
                }
                else -> out[field.property] = listOf(text)
            }
        }
        return out
    }

    private val YEAR = Regex("^\\d{4}(?=\\D|$)")
}
