package io.github.jcrump97.promptdroid.engine

import io.github.jcrump97.promptdroid.engine.v120.BackupCodecV120
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BackupRoundTripTest {
    private val library = Library(
        folders = listOf(
            Folder("w", "Work", Visibility.VISIBLE, ReadAccess.ALWAYS, WriteAccess.ALLOWED, WriteAccess.ASK, DeleteAccess.ASK),
        ),
        snippets = listOf(Snippet(id = "1", keyword = ",a", folderId = "w", templates = listOf("x", "y"), useCount = 3)),
    )

    @Test
    fun aNewBackupDecodesOnTheV120DecoderWithThePermissionsDropped() {
        val old = BackupCodecV120.decode(BackupCodec.encode(library), strictKeywords = true)

        assertEquals("w" to "Work", old.folders.single().let { it.id to it.name })
        val snippet = old.snippets.single()
        assertEquals(listOf(",a", "w", "x", "y", "3"), listOf(snippet.keyword, snippet.folderId) + snippet.templates + "${snippet.useCount}")
        // What the old app writes back holds no setting, so reading that again is closed.
        val rewritten = BackupCodecV120.encode(old)
        for (field in listOf("visibility", "readAccess", "createAccess", "changeAccess", "deleteAccess")) {
            assertFalse(field, rewritten.contains(field))
        }
        assertEquals(listOf(Folder("w", "Work")), BackupCodec.decode(rewritten, strictKeywords = true).folders)
    }
}
