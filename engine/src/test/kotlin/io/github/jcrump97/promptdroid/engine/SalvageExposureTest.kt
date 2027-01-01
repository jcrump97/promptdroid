package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SalvageExposureTest {
    private fun prompt(id: String, folderId: String) =
        """{"id":"$id","keyword":",$id","folderId":"$folderId","templates":["x"]}"""

    // The first folder has no name, so it can't be read; one broken prompt sends the file to salvage.
    private val damaged = """{"version":1,"folders":[
        {"id":"lost","visibility":"VISIBLE","readAccess":"ALWAYS"},
        {"id":"kept","name":"Kept","visibility":"VISIBLE","readAccess":"ALWAYS"}],
        "snippets":[${prompt("1", "lost")},${prompt("2", "kept")},{"id":"3"}]}"""

    private val current = Library(folders = listOf(Folder("kept", "Kept")))

    @Test
    fun promptsFromAFolderThatCantBeReadTakeClosedSettings() {
        val recovered = BackupCodec.recover(damaged)
        val diff = ExposureDiff.between(current, recovered.library)

        assertNull(recovered.library.snippets.first { it.id == "1" }.folderId)
        assertEquals(listOf("2"), diff.prompts.map { it.id })
        assertEquals(1, recovered.droppedSnippets)
    }

    @Test
    fun everyWidenedSettingOfAReadableFolderIsNamed() {
        val diff = ExposureDiff.between(current, BackupCodec.recover(damaged).library)

        assertEquals(listOf(FolderSetting.VISIBILITY, FolderSetting.READ), diff.folders.single().settings)
    }

    @Test
    fun aFileWithNothingReadableOrFromANewerVersionIsRefused() {
        assertThrows(BackupCodec.NothingReadableException::class.java) {
            BackupCodec.recover("""{"version":1,"snippets":[{"id":"3"}]}""")
        }
        val newer = assertThrows(BackupCodec.BackupException::class.java) {
            BackupCodec.recover("""{"version":2,"snippets":[]}""")
        }
        assertEquals(true, newer.newerVersion)
    }
}
