package io.github.jcrump97.promptdroid.engine

/** A folder's five AI settings, each with what the screen calls it. [level] is higher the more a value allows. */
enum class FolderSetting(val label: String, val level: (Folder) -> Int, val value: (Folder) -> String) {
    VISIBILITY("Visibility", { it.visibility.ordinal }, { if (it.visibility == Visibility.VISIBLE) "Visible" else "Hidden" }),
    READ("Read", { it.readAccess.ordinal }, { if (it.readAccess == ReadAccess.ALWAYS) "Always" else "Ask each time" }),
    CREATE("Create", { it.createAccess.ordinal }, { writeLabel(it.createAccess) }),
    CHANGE("Change", { it.changeAccess.ordinal }, { writeLabel(it.changeAccess) }),
    DELETE("Delete", { it.deleteAccess.ordinal }, { if (it.deleteAccess == DeleteAccess.ASK) "Ask each time" else "Not allowed" }),
}

private fun writeLabel(access: WriteAccess) = when (access) {
    WriteAccess.NOT_ALLOWED -> "Not allowed"
    WriteAccess.ASK -> "Ask each time"
    WriteAccess.ALLOWED -> "Allowed"
}

/** A folder whose [settings] would allow more, with the folder as it was and as it would be. */
data class WidenedFolder(val before: Folder, val after: Folder, val settings: List<FolderSetting>)

/** What replacing one library with another would newly show the AI, or newly let it do. */
data class ExposureDiff(val folders: List<WidenedFolder>, val prompts: List<Snippet>) {
    val isEmpty: Boolean get() = folders.isEmpty() && prompts.isEmpty()

    /**
     * What restore, damaged-file recovery and CSV import show before they go ahead: every widened
     * setting, then every prompt that gets more, with its folder's name in [after]. Empty if [isEmpty].
     */
    fun describe(after: Library): String {
        if (isEmpty) return ""
        val blocks = folders.map { widened ->
            val waits = if (widened.after.visibility == Visibility.HIDDEN) " (Hidden now; applies once Visible)" else ""
            widened.after.name + waits + widened.settings.joinToString("") {
                "\n• ${it.label}: ${it.value(widened.before)} → ${it.value(widened.after)}"
            }
        }.toMutableList()
        if (prompts.isNotEmpty()) {
            val names = after.folders.associate { it.id to it.name }
            val count = if (prompts.size == 1) "1 prompt gets" else "${prompts.size} prompts get"
            blocks += "$count more AI access:" +
                prompts.joinToString("") { "\n• ${Keywords.visible(it.keyword)} in ${names[it.folderId]}" }
        }
        return "This widens what the AI can see or do:\n\n" + blocks.joinToString("\n\n")
    }

    companion object {
        /**
         * Compares by id. A folder or prompt that [before] doesn't have counts as having been closed.
         * A prompt is listed when what its folder gives the AI grows, whether the folder changed or the
         * prompt moved; a Hidden folder and no folder give it nothing.
         */
        fun between(before: Library, after: Library): ExposureDiff {
            val oldFolders = before.folders.associateBy { it.id }
            val folders = after.folders.mapNotNull { folder ->
                val old = oldFolders[folder.id] ?: Folder(folder.id, folder.name)
                widenedSettings(old, folder).takeIf { it.isNotEmpty() }?.let { WidenedFolder(old, folder, it) }
            }
            val oldPrompts = before.snippets.associateBy { it.id }
            val prompts = after.snippets.filter { prompt ->
                val old = effective(before, oldPrompts[prompt.id]?.folderId)
                val new = effective(after, prompt.folderId)
                FolderSetting.entries.any { it.level(new) > it.level(old) }
            }
            return ExposureDiff(folders, prompts)
        }

        /**
         * What importing [imported] into [library] would open to the AI, as [describe] says it, or empty
         * if nothing. It previews the merge and saves nothing.
         */
        fun ofImport(library: Library, imported: List<ImportedSnippet>): String {
            val merged = LibraryOps.mergeImport(library, imported).library
            return between(library, merged).describe(merged)
        }

        /** What the AI actually gets from folder [folderId]: everything closed unless it is Visible. */
        private fun effective(library: Library, folderId: String?): Folder {
            val folder = library.folders.firstOrNull { it.id == folderId }
            return if (folder != null && folder.visibility == Visibility.VISIBLE) folder else Folder("", "")
        }
    }
}

/**
 * The settings of [after] to name as widened from [before], the same folder (all closed if it is new).
 * Restore, damaged-file recovery and CSV import ask the user whenever this is not empty.
 * Stored values count, on a Hidden folder too: they would take effect as soon as it is made Visible.
 */
internal fun widenedSettings(before: Folder, after: Folder): List<FolderSetting> =
    FolderSetting.entries.filter { it.level(after) > it.level(before) }
