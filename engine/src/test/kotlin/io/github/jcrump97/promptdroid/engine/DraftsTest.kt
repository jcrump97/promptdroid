package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftsTest {
    @Test fun `a recreated activity does not take the draft its root intent still carries`() {
        // Otherwise a dismissed draft comes back when the process dies and the task is restored.
        assertFalse(DraftRules.mayTake(restoredFromSavedState = true))
    }

    @Test fun `a new launch or a new intent takes the draft`() {
        assertTrue(DraftRules.mayTake(restoredFromSavedState = false))
    }
}
