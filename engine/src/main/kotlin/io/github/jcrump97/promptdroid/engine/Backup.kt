package io.github.jcrump97.promptdroid.engine

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

/** Full-library backup and restore as JSON. */
object BackupCodec {
    /** [newerVersion] is true when the file is from a newer app version, which may read it fine. */
    class BackupException(message: String, cause: Throwable? = null, val newerVersion: Boolean = false) :
        Exception(message, cause)

    /** What [salvage] could read, and how many snippets it left out. */
    data class Salvaged(val library: Library, val droppedSnippets: Int)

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
            throw newer()
        }
        val bad = lib.snippets.firstOrNull { it.keyword.isBlank() || it.templates.isEmpty() }
        if (bad != null) throw BackupException("Backup has a snippet with no keyword or no text")
        return withKnownFolders(lib)
    }

    /**
     * Reads what it can of a library that [decode] refuses: each folder and snippet on its own, leaving out
     * the ones that can't be read or have no keyword or no text, and default settings if those can't be
     * read. Still throws for a file that isn't JSON at all (cut off part way, say) or is from a newer
     * version, since that one may be readable by the newer app.
     */
    fun salvage(text: String): Salvaged {
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw BackupException("Not a Typing Hero backup", e)
        } as? JsonObject ?: throw BackupException("Not a Typing Hero backup")
        val version = try {
            root["version"]?.jsonPrimitive?.int ?: Library.CURRENT_VERSION
        } catch (e: IllegalArgumentException) {
            throw BackupException("Not a Typing Hero backup", e)
        }
        if (version > Library.CURRENT_VERSION) throw newer()

        val folders = items(root["folders"]).mapNotNull { readOrNull(Folder.serializer(), it) }
        val snippetItems = items(root["snippets"])
        val snippets = snippetItems.mapNotNull { readOrNull(Snippet.serializer(), it) }
            .filter { it.keyword.isNotBlank() && it.templates.isNotEmpty() }
        val settings = root["settings"]?.let { readOrNull(Settings.serializer(), it) } ?: Settings()
        val library = withKnownFolders(Library(version = version, folders = folders, snippets = snippets, settings = settings))
        return Salvaged(library, droppedSnippets = snippetItems.size - snippets.size)
    }

    private fun items(element: JsonElement?): List<JsonElement> = (element as? JsonArray).orEmpty()

    private fun <T> readOrNull(serializer: KSerializer<T>, element: JsonElement): T? = try {
        json.decodeFromJsonElement(serializer, element)
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun newer() = BackupException("This backup is from a newer version of Typing Hero", newerVersion = true)

    /** A snippet pointing at a missing folder is kept, in no folder. */
    private fun withKnownFolders(lib: Library): Library {
        val folderIds = lib.folders.map { it.id }.toSet()
        return lib.copy(snippets = lib.snippets.map { if (it.folderId != null && it.folderId !in folderIds) it.copy(folderId = null) else it })
    }
}
