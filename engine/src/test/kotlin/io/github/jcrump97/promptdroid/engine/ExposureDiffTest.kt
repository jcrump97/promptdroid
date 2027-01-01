package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExposureDiffTest {
    private val closed = Folder("c", "Closed")
    private val visible = Folder("v", "Shown", visibility = Visibility.VISIBLE)

    private fun prompt(id: String, folderId: String?) = Snippet(id = id, keyword = ",$id", folderId = folderId, templates = listOf("x"))

    private val library = Library(folders = listOf(closed, visible), snippets = listOf(prompt("1", "c"), prompt("2", null)))

    @Test
    fun anUnchangedLibraryWidensNothing() {
        assertTrue(ExposureDiff.between(library, library).isEmpty)
    }

    @Test
    fun everyRaisedSettingOfAVisibleFolderIsNamed() {
        val open = visible.copy(
            readAccess = ReadAccess.ALWAYS,
            createAccess = WriteAccess.ASK,
            changeAccess = WriteAccess.ALLOWED,
            deleteAccess = DeleteAccess.ASK,
        )
        val diff = ExposureDiff.between(library, library.copy(folders = listOf(closed, open)))

        assertEquals(
            listOf(FolderSetting.READ, FolderSetting.CREATE, FolderSetting.CHANGE, FolderSetting.DELETE),
            diff.folders.single().settings,
        )
    }

    @Test
    fun aStoredSettingOnAHiddenFolderIsNamed_thoughItsPromptsAreNotYetExposed() {
        val loaded = closed.copy(readAccess = ReadAccess.ALWAYS)
        val diff = ExposureDiff.between(library, library.copy(folders = listOf(loaded, visible)))

        assertEquals(listOf(FolderSetting.READ), diff.folders.single().settings)
        assertTrue(diff.prompts.isEmpty())
    }

    @Test
    fun theSummaryNamesEveryWidenedSettingAndPrompt() {
        val after = library.copy(
            folders = listOf(
                closed.copy(deleteAccess = DeleteAccess.ASK),
                visible.copy(readAccess = ReadAccess.ALWAYS),
            ),
            snippets = listOf(prompt("1", "v"), prompt("2", null)),
        )

        assertEquals(
            "This widens what the AI can see or do:\n\n" +
                "Closed (Hidden now; applies once Visible)\n• Delete: Not allowed → Ask each time\n\n" +
                "Shown\n• Read: Ask each time → Always\n\n" +
                "1 prompt gets more AI access:\n• ,1 in Shown",
            ExposureDiff.between(library, after).describe(after),
        )
        assertEquals("", ExposureDiff.between(library, library).describe(library))
    }

    @Test
    fun tighteningWidensNothing() {
        val diff = ExposureDiff.between(library, library.copy(folders = listOf(closed, visible.copy(visibility = Visibility.HIDDEN))))
        assertTrue(diff.isEmpty)
    }

    @Test
    fun aCsvImportThatMovesAPromptIntoAVisibleFolderByNameListsIt_andSetsNoPermission() {
        val imported = CsvCodec.import("keyword,template,folder\n\",1\",x,SHOWN\n\",3\",y,Shown\n\",4\",z,Fresh").snippets
        val after = LibraryOps.mergeImport(library, imported).library

        val diff = ExposureDiff.between(library, after)

        assertEquals(listOf(",1", ",3"), diff.prompts.map { it.keyword })
        assertTrue(diff.folders.isEmpty())
        assertEquals(library.folders, after.folders.take(2))
    }

    @Test
    fun deletingAFolderNeverWidens() {
        val open = library.copy(
            folders = listOf(closed, visible.copy(readAccess = ReadAccess.ALWAYS)),
            snippets = listOf(prompt("1", "c"), prompt("3", "v")),
        )
        for (folder in open.folders) {
            assertTrue(folder.name, ExposureDiff.between(open, LibraryOps.deleteFolder(open, folder.id)).isEmpty)
        }
    }
}
