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
    open class BackupException(message: String, cause: Throwable? = null, val newerVersion: Boolean = false) :
        Exception(message, cause)

    /**
     * A backup that reads fine but has [keywords] holding whitespace, which a keyword can't have (issue #93).
     * [library] is all of it, read; restore offers it with [Keywords.withHyphens] and cancels if that is declined.
     */
    class SpacedKeywordsException(val library: Library, val keywords: List<String>) : BackupException(
        "Backup has ${keywords.size} ${if (keywords.size == 1) "keyword" else "keywords"} with a space, tab or line " +
            "break, which a keyword can't have: " + keywords.take(3).joinToString(", ") { "\"${Keywords.visible(it)}\"" } +
            if (keywords.size > 3) " and ${keywords.size - 3} more" else "",
    )

    /** A damaged file that reads as JSON but holds no prompt that can be read. */
    class NothingReadableException : BackupException("No prompt in that file can be read")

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
     * template, so a damaged file never replaces a working library, and (unless [strictKeywords] is
     * false, as for the library file loaded at startup) a keyword that [Keywords] refuses, with a
     * [SpacedKeywordsException] that holds the library read and those keywords. [strictKeywords] has
     * no default, so every caller says which it is (`app-wiring.test.mjs` checks the app's callers).
     */
    fun decode(text: String, strictKeywords: Boolean): Library {
        val lib = try {
            json.decodeFromString(Library.serializer(), text)
        } catch (e: SerializationException) {
            throw BackupException("Not a PromptDroid backup", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException("Not a PromptDroid backup", e)
        }
        if (lib.version > Library.CURRENT_VERSION) {
            throw newer()
        }
        val bad = lib.snippets.firstOrNull { it.keyword.isBlank() || it.templates.isEmpty() }
        if (bad != null) throw BackupException("Backup has a prompt with no keyword or no text")
        // A keyword the editor and CSV import refuse (issue #93) is refused here too, except in the library file
        // loaded at startup, so an update never takes away a snippet someone already has.
        val read = withKnownFolders(lib)
        val spaced = read.snippets.map { it.keyword }.filter { !Keywords.isValid(it) }.distinct()
        if (strictKeywords && spaced.isNotEmpty()) throw SpacedKeywordsException(read, spaced)
        return read
    }

    /**
     * Reads what it can of a library that [decode] refuses: each folder and snippet on its own, leaving out
     * the ones that can't be read or have no keyword or no text, and default settings if those can't be
     * read. A keyword with whitespace is kept, as the startup load keeps it (issue #93), since this is that file. Still throws for a file that isn't JSON at all (cut off part way, say) or is from a newer
     * version, since that one may be readable by the newer app.
     */
    fun salvage(text: String): Salvaged {
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw BackupException("Not a PromptDroid backup", e)
        } as? JsonObject ?: throw BackupException("Not a PromptDroid backup")
        val version = try {
            root["version"]?.jsonPrimitive?.int ?: Library.CURRENT_VERSION
        } catch (e: IllegalArgumentException) {
            throw BackupException("Not a PromptDroid backup", e)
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

    /**
     * Reads the library file that was moved aside: all of it if it decodes now, else what [salvage] can.
     * Lenient about keywords, as the startup load is (issue #93). It only reads, so the app can show what
     * the result would open to the AI before replacing anything.
     */
    fun recover(text: String): Salvaged = try {
        Salvaged(decode(text, strictKeywords = false), droppedSnippets = 0)
    } catch (e: BackupException) {
        if (e.newerVersion) throw e
        salvage(text).also { if (it.library.snippets.isEmpty()) throw NothingReadableException() }
    }

    private fun items(element: JsonElement?): List<JsonElement> = (element as? JsonArray).orEmpty()

    private fun <T> readOrNull(serializer: KSerializer<T>, element: JsonElement): T? = try {
        json.decodeFromJsonElement(serializer, element)
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun newer() = BackupException("This backup is from a newer version of PromptDroid", newerVersion = true)

    /** A snippet pointing at a missing folder is kept, in no folder. */
    private fun withKnownFolders(lib: Library): Library {
        val folderIds = lib.folders.map { it.id }.toSet()
        return lib.copy(snippets = lib.snippets.map { if (it.folderId != null && it.folderId !in folderIds) it.copy(folderId = null) else it })
    }
}
