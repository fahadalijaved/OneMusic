package com.fahadali.onemusic.tags

import com.kyant.taglib.TagLib

/** Reads and writes the tags of a song file, whatever its format ([TagLibFiles]; a stand-in in tests). */
interface TagFiles {

    class Picture(val data: ByteArray, val description: String, val type: String, val mimeType: String)

    /** A file's tags. [lengthMs]: how long its sound is, 0 when it can't be told. */
    class Contents(val properties: Map<String, List<String>>, val pictures: List<Picture>, val lengthMs: Int)

    /** The tags of the file [open] gives a descriptor of (a new one each time; it is closed here); null for a file that has none to read. */
    fun read(open: () -> Int): Contents?

    /** Writes [properties] and [pictures] (null: left as they are) into the file [open] gives a descriptor of. */
    fun write(open: () -> Int, properties: Map<String, List<String>>?, pictures: List<Picture>?): Boolean
}

/** [TagFiles] by TagLib: MP3, M4A, FLAC, Ogg, Opus, DSD and more. */
object TagLibFiles : TagFiles {

    override fun read(open: () -> Int): TagFiles.Contents? {
        val tags = TagLib.getMetadata(open(), readPictures = true) ?: return null
        val sound = TagLib.getAudioProperties(open())
        return TagFiles.Contents(
            properties = tags.propertyMap.mapValues { it.value.toList() },
            // TagLib leaves the end of the array empty when a picture in the file has no bytes.
            pictures = (tags.pictures as Array<out com.kyant.taglib.Picture?>).filterNotNull()
                .map { TagFiles.Picture(it.data, it.description, it.pictureType, it.mimeType) },
            lengthMs = sound?.length ?: 0,
        )
    }

    override fun write(open: () -> Int, properties: Map<String, List<String>>?, pictures: List<TagFiles.Picture>?): Boolean {
        if (properties != null) {
            val map = properties.mapValuesTo(HashMap()) { it.value.toTypedArray() }
            if (!TagLib.savePropertyMap(open(), map)) return false
        }
        if (pictures != null) {
            val list = pictures.map { com.kyant.taglib.Picture(it.data, it.description, it.type, it.mimeType) }
            if (!TagLib.savePictures(open(), list.toTypedArray())) return false
        }
        return true
    }
}
