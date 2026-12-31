package com.fahadali.onemusic.engine.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/** YouTube responses saved for tests (src/test/resources/youtube), with nothing personal left in them (FixturesScrubbedTest). */
object Fixtures {
    fun text(name: String): String =
        requireNotNull(Fixtures::class.java.getResource("/youtube/$name")) { "no fixture $name" }.readText()

    fun json(name: String): JsonObject = Json.parseToJsonElement(text(name)).jsonObject

    /** Every fixture file. */
    fun all(): List<File> {
        val dir = File(requireNotNull(Fixtures::class.java.getResource("/youtube")) { "no fixtures" }.toURI())
        return dir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
    }
}
