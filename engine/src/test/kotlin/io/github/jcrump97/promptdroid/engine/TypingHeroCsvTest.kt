package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** Typing Hero exports, using the files in `src/test/resources/typinghero`. */
class TypingHeroCsvTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/typinghero/$name")) { "missing fixture $name" }.readText()

    @Test fun manualStrategyAsksWhichVersion() {
        val s = CsvCodec.import(fixture("versions.csv")).snippets.single()
        assertEquals("snippet1", s.keyword)
        assertEquals(listOf("test prompt 1", "test prompt 2"), s.templates)
        assertEquals(SelectionMode.PICK, s.mode)
    }

    @Test fun noneStrategyAndFolderPathImport() {
        val varsnip = CsvCodec.import(fixture("date-and-folder.csv")).snippets.single { it.keyword == "varsnip" }
        assertEquals(SelectionMode.FIRST, varsnip.mode)
        assertEquals("Test folder", varsnip.folder)
    }

    @Test fun versionsFollowPosition() {
        val csv = "Keyword,Text,Replace after Typing Space,Position,Multiple Templates Selection Strategy,Folder Path\r\n" +
            "k,third,false,3,MANUAL,\r\nk,first,false,1,MANUAL,\r\nk,no position,false,,MANUAL,\r\nk,second,false,2,MANUAL,\r\n"
        assertEquals(listOf("first", "second", "third", "no position"), CsvCodec.import(csv).snippets.single().templates)
    }

    @Test fun fileOrderStaysWithoutPositions() {
        val s = CsvCodec.import("keyword,template\nk,b\nk,a\n").snippets.single()
        assertEquals(listOf("b", "a"), s.templates)
    }
}
