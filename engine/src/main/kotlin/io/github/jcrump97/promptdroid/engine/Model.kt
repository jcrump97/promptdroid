package io.github.jcrump97.promptdroid.engine

import kotlinx.serialization.Serializable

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
