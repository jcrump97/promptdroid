package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSettingsMenuTest {
    @Test
    fun readCreateChangeAndDeleteCanOnlyBeSetWhileVisible() {
        assertFalse(Folder("a", "A").accessEditable)
        assertTrue(Folder("a", "A", visibility = Visibility.VISIBLE).accessEditable)
    }

    @Test
    fun changingOneFolderLeavesTheOthersAndKeepsValuesThroughHidden() {
        val open = Folder("a", "A", Visibility.VISIBLE, ReadAccess.ALWAYS)
        val other = Folder("b", "B")
        val library = Library(folders = listOf(open, other))

        val hidden = LibraryOps.changeFolder(library, "a") { it.copy(visibility = Visibility.HIDDEN) }

        assertEquals(listOf(open.copy(visibility = Visibility.HIDDEN), other), hidden.folders)
        assertEquals(library, LibraryOps.changeFolder(library, "gone") { it.copy(name = "X") })
    }
}
