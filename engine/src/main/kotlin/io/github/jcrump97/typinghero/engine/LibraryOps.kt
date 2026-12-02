package io.github.jcrump97.typinghero.engine

import java.util.UUID

data class MergeResult(val library: Library, val added: Int, val updated: Int)

/** Pure edits to a [Library]. Every function returns a new library and changes nothing in place. */
object LibraryOps {
    fun newId(): String = UUID.randomUUID().toString()

    /** Inserts or replaces [snippet] by id. */
    fun upsert(library: Library, snippet: Snippet): Library {
        val i = library.snippets.indexOfFirst { it.id == snippet.id }
        val list = library.snippets.toMutableList()
        if (i >= 0) list[i] = snippet else list += snippet
        return library.copy(snippets = list)
    }

    /**
     * Saves an edit made in the editor. The editor owns everything but the usage fields, which the
     * service may have moved while the editor was open, so [Snippet.useCount] and [Snippet.nextIndex]
     * are kept from the library's current copy. A snippet not in the library is added as given.
     */
    fun applyEdit(library: Library, edited: Snippet): Library {
        val current = library.snippets.firstOrNull { it.id == edited.id } ?: return upsert(library, edited)
        return upsert(library, edited.copy(useCount = current.useCount, nextIndex = current.nextIndex))
    }

    fun delete(library: Library, snippetId: String): Library =
        library.copy(snippets = library.snippets.filterNot { it.id == snippetId })

    /** Adds a folder, or returns the library unchanged when one with that name (any case) exists. */
    fun addFolder(library: Library, name: String): Pair<Library, Folder> {
        val trimmed = name.trim()
        library.folders.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }?.let { return library to it }
        val folder = Folder(newId(), trimmed)
        return library.copy(folders = library.folders + folder) to folder
    }

    fun renameFolder(library: Library, folderId: String, name: String): Library =
        library.copy(folders = library.folders.map { if (it.id == folderId) it.copy(name = name.trim()) else it })

    /** Removes a folder; its snippets move to no folder and are kept. */
    fun deleteFolder(library: Library, folderId: String): Library = library.copy(
        folders = library.folders.filterNot { it.id == folderId },
        snippets = library.snippets.map { if (it.folderId == folderId) it.copy(folderId = null) else it },
    )

    /** Keywords used by more than one snippet. */
    fun duplicateKeywords(library: Library): Set<String> =
        library.snippets.groupBy { it.keyword }.filter { it.value.size > 1 }.keys

    /**
     * Enabled keywords, other than snippet [excludeId]'s, that start with [keyword] or that [keyword] starts
     * with. Expansion fires as soon as a keyword is typed, so the shorter of the two makes the longer one
     * impossible to type. Case is ignored unless both keywords are case-sensitive, as in matching.
     */
    fun prefixConflicts(library: Library, keyword: String, caseSensitive: Boolean, excludeId: String?): List<String> {
        if (keyword.isEmpty()) return emptyList()
        return library.snippets.filter { other ->
            if (other.id == excludeId || !other.enabled || other.keyword.length == keyword.length) return@filter false
            val ignoreCase = !(other.caseSensitive && caseSensitive)
            other.keyword.startsWith(keyword, ignoreCase) || keyword.startsWith(other.keyword, ignoreCase)
        }.map { it.keyword }
    }

    /**
     * Merges CSV rows: a snippet with the same keyword gets the imported templates, name, folder, mode and
     * any of enabled, word boundary and transforms the file has; anything else is added. Usage counts and
     * ids of existing snippets are kept.
     */
    fun mergeImport(library: Library, imported: List<ImportedSnippet>, now: Long = System.currentTimeMillis()): MergeResult {
        var lib = library
        var added = 0
        var updated = 0
        for (item in imported) {
            val folderId = if (item.folder.isBlank()) null else addFolder(lib, item.folder).also { lib = it.first }.second.id
            val existing = lib.snippets.firstOrNull { it.keyword == item.keyword }
            if (existing != null) {
                lib = upsert(
                    lib,
                    existing.copy(
                        name = item.name.ifBlank { existing.name },
                        folderId = folderId ?: existing.folderId,
                        templates = item.templates,
                        mode = item.mode,
                        caseSensitive = item.caseSensitive,
                        enabled = item.enabled ?: existing.enabled,
                        wordBoundary = item.wordBoundary ?: existing.wordBoundary,
                        transforms = item.transforms ?: existing.transforms,
                        nextIndex = 0,
                        updatedAt = now,
                    ),
                )
                updated++
            } else {
                lib = upsert(
                    lib,
                    Snippet(
                        id = newId(),
                        keyword = item.keyword,
                        name = item.name,
                        folderId = folderId,
                        templates = item.templates,
                        mode = item.mode,
                        caseSensitive = item.caseSensitive,
                        enabled = item.enabled ?: true,
                        wordBoundary = item.wordBoundary ?: true,
                        transforms = item.transforms.orEmpty(),
                        updatedAt = now,
                    ),
                )
                added++
            }
        }
        return MergeResult(lib, added, updated)
    }

    /** Records one use of a snippet, and its moved round-robin position when there is one. */
    fun recordUse(library: Library, snippetId: String, roundRobin: Snippet?): Library = library.copy(
        snippets = library.snippets.map {
            if (it.id != snippetId) it
            else it.copy(useCount = it.useCount + 1, nextIndex = roundRobin?.nextIndex ?: it.nextIndex)
        },
    )
}
