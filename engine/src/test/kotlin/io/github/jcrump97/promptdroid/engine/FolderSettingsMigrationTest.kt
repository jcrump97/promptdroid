package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class FolderSettingsMigrationTest {
    private val v120 = """
        {"version":1,"folders":[{"id":"examples","name":"Examples"},{"id":"w","name":"Work"}],
         "snippets":[{"id":"1","keyword":",a","folderId":"examples","templates":["x"]}]}
    """

    private fun closed(id: String, name: String) =
        Folder(id, name, Visibility.HIDDEN, ReadAccess.ASK, WriteAccess.NOT_ALLOWED, WriteAccess.NOT_ALLOWED, DeleteAccess.NOT_ALLOWED)

    private val open =
        Folder("w", "Work", Visibility.VISIBLE, ReadAccess.ALWAYS, WriteAccess.ALLOWED, WriteAccess.ASK, DeleteAccess.ASK)

    @Test
    fun aV120FileReadsEveryFolderClosed_anOlderExamplesFolderIncluded() {
        for (strict in listOf(true, false)) {
            assertEquals(
                listOf(closed("examples", "Examples"), closed("w", "Work")),
                BackupCodec.decode(v120, strictKeywords = strict).folders,
            )
        }
        assertEquals(
            listOf(closed("examples", "Examples"), closed("w", "Work")),
            BackupCodec.salvage(v120).library.folders,
        )
    }

    @Test
    fun everyValueRoundTrips() {
        val folders = buildList {
            for (v in Visibility.entries) for (r in ReadAccess.entries) for (c in WriteAccess.entries) {
                for (ch in WriteAccess.entries) for (d in DeleteAccess.entries) {
                    add(Folder("f$size", "F$size", v, r, c, ch, d))
                }
            }
        }
        assertEquals(2 * 2 * 3 * 3 * 2, folders.size)
        val library = Library(folders = folders)
        assertEquals(folders, BackupCodec.decode(BackupCodec.encode(library), strictKeywords = true).folders)
        assertEquals(folders, BackupCodec.salvage(BackupCodec.encode(library)).library.folders)
    }

    @Test
    fun renamingAFolderKeepsItsSettings() {
        val renamed = LibraryOps.renameFolder(Library(folders = listOf(open)), "w", " Job ")
        assertEquals(listOf(open.copy(name = "Job")), renamed.folders)
    }

    @Test
    fun aNewFolderStartsClosed() {
        val (_, folder) = LibraryOps.addFolder(Library(folders = listOf(open)), "New")
        assertEquals(closed(folder.id, "New"), folder)
    }

    @Test
    fun aFolderCsvImportCreatesStartsClosed() {
        val imported = CsvCodec.import("keyword,template,folder\n\",b\",hi,Fresh").snippets
        val folder = LibraryOps.mergeImport(Library(folders = listOf(open)), imported).library.folders.last()
        assertEquals(closed(folder.id, "Fresh"), folder)
    }
}
