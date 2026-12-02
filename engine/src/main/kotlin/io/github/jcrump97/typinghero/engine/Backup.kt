package io.github.jcrump97.typinghero.engine

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Full-library backup and restore as JSON. */
object BackupCodec {
    class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(library: Library): String = json.encodeToString(Library.serializer(), library)

    /**
     * Reads a backup. Rejects files from a newer app version and snippets with no keyword or no
     * template, so a damaged file never replaces a working library.
     */
    fun decode(text: String): Library {
        val lib = try {
            json.decodeFromString(Library.serializer(), text)
        } catch (e: SerializationException) {
            throw BackupException("Not a Typing Hero backup", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("Not a Typing Hero backup", e)
        }
        if (lib.version > Library.CURRENT_VERSION) {
            throw BackupException("This backup is from a newer version of Typing Hero")
        }
        val bad = lib.snippets.firstOrNull { it.keyword.isBlank() || it.templates.isEmpty() }
        if (bad != null) throw BackupException("Backup has a snippet with no keyword or no text")
        val folderIds = lib.folders.map { it.id }.toSet()
        // A snippet pointing at a missing folder is kept, in no folder.
        return lib.copy(snippets = lib.snippets.map { if (it.folderId != null && it.folderId !in folderIds) it.copy(folderId = null) else it })
    }
}
