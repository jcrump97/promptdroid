// A copy of the v1.2.0 model and backup decoder (tag v1.2.0: Model.kt and Backup.kt's decode), so a test can
// show what the released app makes of a newer backup. Don't update it to match the current code.
// Changed only as needed to stand alone: its own package, and exceptions thrown as IllegalStateException.
package io.github.jcrump97.promptdroid.engine.v120

import io.github.jcrump97.promptdroid.engine.Keywords
import io.github.jcrump97.promptdroid.engine.OverlayPlacement
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** How a snippet with more than one template picks the one to expand. */
@Serializable
enum class SelectionMode {
    /** Always the first template. */
    FIRST,

    /** Ask the user which template to use. */
    PICK,

    /** A random template each time. */
    RANDOM,

    /** The next template in turn, wrapping around. */
    ROUND_ROBIN,
}

/** Which side of the field the suggestion row goes (see [OverlayPlacement]). */
@Serializable
enum class SuggestionPosition {
    /** Above the field, or below it when there is no room above. */
    AUTO,

    /** Always above the field. */
    ABOVE,

    /** Always below the field. */
    BELOW,
}

@Serializable
data class Folder(
    val id: String,
    val name: String,
)

@Serializable
data class Snippet(
    val id: String,
    /** What the user types to trigger the expansion, e.g. ",thx". */
    val keyword: String,
    /** A human label shown in lists. Optional. */
    val name: String = "",
    val folderId: String? = null,
    /** One or more templates. Never empty for a valid snippet. */
    val templates: List<String> = listOf(""),
    val mode: SelectionMode = SelectionMode.FIRST,
    /** When false, ",THX" and ",Thx" also trigger ",thx" and the output follows the typed case. */
    val caseSensitive: Boolean = false,
    /** When true, a keyword that starts with a letter or digit only triggers at the start of a word. */
    val wordBoundary: Boolean = true,
    /** Transforms applied to the whole expansion, in order (see [Transforms]). */
    val transforms: List<String> = emptyList(),
    val enabled: Boolean = true,
    /** Position for [SelectionMode.ROUND_ROBIN]. */
    val nextIndex: Int = 0,
    val useCount: Int = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class Settings(
    val expansionEnabled: Boolean = true,
    val suggestionsEnabled: Boolean = true,
    /** Characters typed before suggestions appear. */
    val suggestionMinChars: Int = 2,
    /** Which side of the field suggestions appear on. */
    val suggestionPosition: SuggestionPosition = SuggestionPosition.AUTO,
    /** Space between the field and the suggestion row, in dp ([OverlayPlacement.MIN_GAP_DP] to [OverlayPlacement.MAX_GAP_DP]). */
    val suggestionGapDp: Int = OverlayPlacement.DEFAULT_GAP_DP,
)

@Serializable
data class Library(
    val version: Int = CURRENT_VERSION,
    val folders: List<Folder> = emptyList(),
    val snippets: List<Snippet> = emptyList(),
    val settings: Settings = Settings(),
) {
    fun folderName(folderId: String?): String? = folders.firstOrNull { it.id == folderId }?.name

    /** Exact keyword lookup, used by `{snippet:keyword}` includes. */
    fun findByKeyword(keyword: String): Snippet? = snippets.firstOrNull { it.keyword == keyword }

    companion object {
        const val CURRENT_VERSION = 1
    }
}

object BackupCodecV120 {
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
            throw IllegalStateException("Not a PromptDroid backup", e)
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("Not a PromptDroid backup", e)
        }
        if (lib.version > Library.CURRENT_VERSION) {
            error("newer version")
        }
        val bad = lib.snippets.firstOrNull { it.keyword.isBlank() || it.templates.isEmpty() }
        if (bad != null) throw IllegalStateException("Backup has a snippet with no keyword or no text")
        // A keyword the editor and CSV import refuse (issue #93) is refused here too, except in the library file
        // loaded at startup, so an update never takes away a snippet someone already has.
        val read = withKnownFolders(lib)
        val spaced = read.snippets.map { it.keyword }.filter { !Keywords.isValid(it) }.distinct()
        if (strictKeywords && spaced.isNotEmpty()) error("spaced keywords")
        return read
    }

    /** A snippet pointing at a missing folder is kept, in no folder. */
    private fun withKnownFolders(lib: Library): Library {
        val folderIds = lib.folders.map { it.id }.toSet()
        return lib.copy(snippets = lib.snippets.map { if (it.folderId != null && it.folderId !in folderIds) it.copy(folderId = null) else it })
    }
}
