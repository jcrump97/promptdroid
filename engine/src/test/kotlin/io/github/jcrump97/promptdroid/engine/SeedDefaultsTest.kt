package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class SeedDefaultsTest {
    @Test
    fun theStarterFolderIsVisibleWithTitlesOnly() {
        assertEquals(
            listOf(
                Folder(
                    "examples", "Examples",
                    visibility = Visibility.VISIBLE,
                    readAccess = ReadAccess.ASK,
                    createAccess = WriteAccess.NOT_ALLOWED,
                    changeAccess = WriteAccess.NOT_ALLOWED,
                    deleteAccess = DeleteAccess.NOT_ALLOWED,
                ),
            ),
            Seed.library().folders,
        )
    }

    @Test
    fun aNewFolderBesideItStartsHiddenAndClosed() {
        val (_, folder) = LibraryOps.addFolder(Seed.library(), "Work")
        assertEquals(Visibility.HIDDEN, folder.visibility)
        assertEquals(Folder(folder.id, "Work"), folder)
    }
}
