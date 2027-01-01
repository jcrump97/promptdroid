package io.github.jcrump97.promptdroid.engine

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

    /** Replaces folder [folderId] with [change] of it: the folder settings screen's one write. */
    fun changeFolder(library: Library, folderId: String, change: (Folder) -> Folder): Library =
        library.copy(folders = library.folders.map { if (it.id == folderId) change(it) else it })

    /** Removes a folder; its snippets move to no folder and are kept. */
    fun deleteFolder(library: Library, folderId: String): Library = library.copy(
        folders = library.folders.filterNot { it.id == folderId },
        snippets = library.snippets.map { if (it.folderId == folderId) it.copy(folderId = null) else it },
    )

    /** Keywords used by more than one snippet. */
    fun duplicateKeywords(library: Library): Set<String> =
        library.snippets.groupBy { it.keyword }.filter { it.value.size > 1 }.keys

    /**
     * Enabled keywords, other than snippet [excludeId]'s, that clash with [edited]'s: a shorter keyword that
     * expands while the longer one is being typed, so the longer one can't be typed. Expansion fires for any
     * keyword that ends at the cursor, so a keyword inside another one clashes too, not only one at its
     * start. Typing is checked with the matcher itself, so case and "only after a space" work as when
     * typing: each keyword is typed as stored, after a space (and a short one holding whitespace after that whitespace too).
     */
    fun keywordClashes(library: Library, edited: Snippet, excludeId: String?): List<String> {
        if (edited.keyword.isEmpty()) return emptyList()
        return library.snippets
            .filter { it.id != excludeId && it.enabled && it.keyword.isNotEmpty() }
            .filter { cutsOff(it, edited) || cutsOff(edited, it) }
            .map { it.keyword }
    }

    /**
     * The ids of snippets that clash with a built-in action ([clashesWithAction]).
     */
    fun shadowedByActions(library: Library): Set<String> =
        library.snippets.filter { clashesWithAction(it) }.mapTo(mutableSetOf()) { it.id }

    /**
     * True when [snippet] keeps a built-in action from running: it is keyed like the action (`,ns`),
     * which [KeywordIndex] leaves out so it never expands and can't be made new, though a library
     * saved before the action existed or restored from a backup can hold one, or a kept keyword with the action
     * keyword after whitespace in it ([holdsActionAfterWhitespace]); or it expands while the
     * action's keyword is typed, before it is complete. That is checked with the matcher itself, as
     * [keywordClashes] does, by typing each action keyword after a space (and after a kept keyword's own whitespace) in every case that runs it
     * ([Actions.caseForms]): so `,n` and `,` clash, and so does `n`, since the comma before it counts
     * as a word boundary, and a case-sensitive `,N` or `N`, which expands as `,NS` is typed; while
     * `ns` and `s` wait for the action (see [KeywordIndex.match]).
     */
    fun clashesWithAction(snippet: Snippet): Boolean {
        if (Actions.isReservedKeyword(snippet.keyword)) return true
        if (snippet.keyword.isEmpty()) return false
        if (holdsActionAfterWhitespace(snippet.keyword)) return true
        val index = KeywordIndex(listOf(snippet))
        return Actions.all.any { action ->
            Actions.caseForms(action).any { form -> firesBeforeDone(index, typedBefore(snippet), form) }
        }
    }

    /**
     * True when [keyword], one with whitespace kept by the startup load (issue #93), holds an action keyword right
     * after whitespace, in any case (`go ,ns`, `x ,ns y`): typing it reaches the action keyword after whitespace,
     * where [KeywordIndex] lets no snippet end, and whitespace after it runs the action, so it never expands.
     */
    private fun holdsActionAfterWhitespace(keyword: String): Boolean = Actions.all.any { action ->
        var at = keyword.indexOf(action.keyword, ignoreCase = true)
        while (at >= 0) {
            if (at > 0 && keyword[at - 1].isWhitespace()) return@any true
            at = keyword.indexOf(action.keyword, at + 1, ignoreCase = true)
        }
        false
    }

    /** True when [short] expands somewhere while [long]'s keyword is typed, before it is complete. */
    private fun cutsOff(short: Snippet, long: Snippet): Boolean =
        firesBeforeDone(KeywordIndex(listOf(short)), typedBefore(short), long.keyword)

    /**
     * What the clash checks type before a keyword: a space, and for a keyword holding whitespace, which only
     * the library file loaded at startup can still have (issue #93), also everything in it up to and including
     * its last whitespace, since it expands once what is typed ends with it, so after that whitespace.
     */
    private fun typedBefore(snippet: Snippet): List<String> {
        val last = snippet.keyword.indexOfLast { it.isWhitespace() }
        return if (last < 0) listOf(" ") else listOf(" ", " " + snippet.keyword.substring(0, last + 1))
    }

    /** True when [index] expands somewhere while [word] is typed after one of [before], before it is complete. */
    private fun firesBeforeDone(index: KeywordIndex, before: List<String>, word: String): Boolean = before.any { lead ->
        val typed = lead + word
        (lead.length + 1 until typed.length).any { cursor -> index.match(typed, cursor) != null }
    }

    /**
     * Merges CSV rows: a snippet with the same keyword gets the imported templates, name, folder, mode and
     * any of enabled, word boundary and transforms the file has; anything else, and any keyword hyphenated on
     * import ([ImportedSnippet.hyphenated]), is added, unless a snippet already has that keyword and those
     * templates, so importing the same file twice gives the same library. Usage counts and
     * ids of existing snippets are kept.
     */
    fun mergeImport(library: Library, imported: List<ImportedSnippet>, now: Long = System.currentTimeMillis()): MergeResult {
        var lib = library
        var added = 0
        var updated = 0
        for (item in imported) {
            // Importing the same file again changes nothing (PR 107 review round 2, Jonathan's decision): a hyphenated
            // keyword that a snippet already has, with the same versions, is skipped rather than added again.
            if (item.hyphenated && lib.snippets.any { it.keyword == item.keyword && it.templates == item.templates }) continue
            val folderId = if (item.folder.isBlank()) null else addFolder(lib, item.folder).also { lib = it.first }.second.id
            // A keyword given hyphens on import never replaces a snippet; a duplicate is flagged in the list instead.
            val existing = if (item.hyphenated) null else lib.snippets.firstOrNull { it.keyword == item.keyword }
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
