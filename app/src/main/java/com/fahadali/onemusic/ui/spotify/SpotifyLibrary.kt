package com.fahadali.onemusic.ui.spotify

import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File

/** One device-local list for Settings and the tab. No sign-in data, track searches or account changes. */
class SpotifyLibrary(directory: File, private val scope: CoroutineScope) {
    private val file = AtomicFile(File(directory, "spotify-playlists.json"))
    private val current = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val playlists = current.asStateFlow()
    private val lock = Mutex()
    private var edited = false

    init {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                if (!edited) current.value = runCatching {
                    val array = JSONArray(file.readFully().decodeToString())
                    List(array.length()) {
                        val item = array.getJSONArray(it)
                        item.getString(0) to item.getString(1)
                    }
                }.getOrDefault(emptyList())
            }
        }
    }

    fun replace(rows: List<Pair<String, String>>) {
        val next = rows.filter { it.first.matches(ID) && it.second.isNotBlank() }.distinctBy { it.first }
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                edited = true
                current.value = next
                if (next.isEmpty()) return@withLock file.delete()
                val array = JSONArray()
                next.forEach { (id, title) -> array.put(JSONArray().put(id).put(title)) }
                val out = runCatching { file.startWrite() }.getOrNull() ?: return@withLock
                try {
                    out.write(array.toString().encodeToByteArray())
                    file.finishWrite(out)
                } catch (_: java.io.IOException) {
                    file.failWrite(out)
                }
            }
        }
    }

    private companion object {
        val ID = Regex("[A-Za-z0-9]{22}")
    }
}
