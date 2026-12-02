package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InsertRangeTest {
    @Test fun recordedRangeIsUsedWhenTheKeywordIsStillThere() {
        assertEquals((6 to 10), InsertRange.locate("hello ,thx", start = 6, end = 10, typed = ",thx", cursor = 10))
        // Case is ignored, since a keyword may be typed in caps.
        assertEquals((0 to 4), InsertRange.locate(",THX more", start = 0, end = 4, typed = ",thx", cursor = 9))
    }

    @Test fun keywordRightBeforeTheCursorIsUsedWhenTheTextMoved() {
        // Two characters were added in front while the dialog was open.
        assertEquals((8 to 12), InsertRange.locate("! hello ,thx", start = 6, end = 10, typed = ",thx", cursor = 12))
    }

    @Test fun keywordElsewhereInTheFieldIsNotUsed() {
        // Focus moved to another field of the same app, which happens to contain the keyword earlier on.
        assertNull(InsertRange.locate("search ,thx results", start = 6, end = 10, typed = ",thx", cursor = 19))
        assertNull(InsertRange.locate("nothing here", start = 6, end = 10, typed = ",thx", cursor = 12))
    }

    @Test fun recordedRangePastTheEndIsNotUsed() {
        assertNull(InsertRange.locate(",th", start = 0, end = 4, typed = ",thx", cursor = 3))
    }

    @Test fun quickAccessInsertsAtTheCursor() {
        assertEquals((3 to 3), InsertRange.locate("abcdef", start = 0, end = 0, typed = "", cursor = 3))
        assertEquals((6 to 6), InsertRange.locate("abcdef", start = 0, end = 0, typed = "", cursor = 99))
    }
}
