package io.github.jcrump97.promptdroid.engine

/** Where an expansion goes in a field's text. */
object InsertRange {
    /**
     * The range to replace, as start (inclusive) to end (exclusive), with the expansion, or null when the keyword can't be found where it was
     * typed. The field may have changed while a dialog was open, so the recorded [start]..[end] range is
     * only trusted when it still holds [typed]; otherwise only the keyword right before [cursor] counts.
     * A keyword elsewhere in the text is never replaced, since it may be in a different field. An empty
     * [typed] (Quick Access) inserts at the cursor.
     */
    fun locate(text: String, start: Int, end: Int, typed: String, cursor: Int): Pair<Int, Int>? {
        val at = cursor.coerceIn(0, text.length)
        if (typed.isEmpty()) return at to at
        if (start >= 0 && end - start == typed.length && end <= text.length &&
            text.regionMatches(start, typed, 0, typed.length, ignoreCase = true)
        ) {
            return start to end
        }
        if (at >= typed.length && text.regionMatches(at - typed.length, typed, 0, typed.length, ignoreCase = true)) {
            return (at - typed.length) to at
        }
        return null
    }
}
