package com.fahadali.onemusic.engine.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import java.io.File

/**
 * The one store of secrets (the signed-in accounts and their cookies): a [JsonFileStore] whose bytes go through an encrypting
 * [JsonFileStore.Codec] ([KeystoreCodec] on the phone), in `noBackupFilesDir` so it never leaves the phone in a backup.
 *
 * Everything [JsonFileStore] promises holds: read once on [io], written aside and renamed, a newer schema left alone. Bytes the codec
 * cannot decode (the key is gone after a restore to another phone) are moved aside and the store reads as empty, which is signed out.
 * A keystore that is not ready yet ([JsonFileStore.Codec.Unavailable]) moves nothing: signed out for this run, the file kept for the next.
 * [clear] writes the empty value and then removes the file, so a sign-out leaves nothing behind.
 */
class SecretStore<T>(
    val file: File,
    serializer: KSerializer<T>,
    private val empty: () -> T,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    codec: JsonFileStore.Codec,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val store = JsonFileStore(file, serializer, SCHEMA_VERSION, empty, scope, io, clock = clock, codec = codec)

    /** The stored value, read from the file (and decoded) on [io] the first time. */
    suspend fun load(): T = store.load()

    /** As [JsonFileStore.update]. Null while the file is from a newer version. */
    suspend fun update(transform: (T) -> T): T? = store.update(transform)

    /** Waits until every change so far is on disk. */
    suspend fun flush(): Boolean = store.flush()

    /**
     * Forgets everything: the empty value, written, then the file removed, with every copy an unreadable file was once moved aside to
     * (`<name>.bad-<millis>`, encrypted cookies too). False when the file could not be removed.
     */
    suspend fun clear(): Boolean {
        store.replace(empty())
        return withContext(io) {
            file.parentFile?.listFiles { _, name -> name.startsWith(file.name + JsonFileStore.BAD_SUFFIX) }?.forEach { it.delete() }
            !file.exists() || file.delete()
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1

        /** The file's name, under `noBackupFilesDir`. Also the codec's associated data, so the bytes only decode under this name. */
        const val FILE_NAME = "onemusic_secrets.bin"

        /** Where the store lives: [FILE_NAME] in [noBackupDir] (the app's `noBackupFilesDir`). */
        fun fileIn(noBackupDir: File): File = File(noBackupDir, FILE_NAME)
    }
}
