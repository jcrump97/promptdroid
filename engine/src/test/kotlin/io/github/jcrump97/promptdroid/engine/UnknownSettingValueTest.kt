package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class UnknownSettingValueTest {
    private fun file(value: String) = """
        {"version":1,"folders":[{"id":"w","name":"Work","visibility":$value,"readAccess":$value,
         "createAccess":$value,"changeAccess":$value,"deleteAccess":$value}],
         "snippets":[{"id":"1","keyword":",a","folderId":"w","templates":["x"]}]}
    """

    /** A newer version's name, the wrong case, and the wrong JSON types. */
    private val unknown = listOf("\"SOMETIMES\"", "\"visible\"", "\"\"", "null", "1", "true", "[\"ASK\"]", "{}")

    @Test
    fun anUnknownValueReadsAsClosedAndTheRestOfTheLibraryLoads() {
        for (value in unknown) {
            for (strict in listOf(true, false)) {
                val library = BackupCodec.decode(file(value), strictKeywords = strict)
                assertEquals(value, listOf(Folder("w", "Work")), library.folders)
                assertEquals(value, "w", library.snippets.single().folderId)
            }
        }
    }

    @Test
    fun oneUnknownValueLeavesTheOtherSettingsAlone() {
        val text = """{"folders":[{"id":"w","name":"Work","visibility":"VISIBLE","readAccess":"NEVER","deleteAccess":"ALLOWED"}]}"""
        assertEquals(
            Folder("w", "Work", visibility = Visibility.VISIBLE),
            BackupCodec.decode(text, strictKeywords = true).folders.single(),
        )
    }
}
