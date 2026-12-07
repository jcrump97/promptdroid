package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

    @Test fun `an editor whose activity Android destroys in the background still counts as open`() {
        // It comes back from saved state, so a ,ns typed meanwhile must be refused, not dropped.
        assertTrue(DraftRules.editorOpenAfterDestroy(wasOpen = true, finishing = false))
        assertFalse(DraftRules.editorOpenAfterDestroy(wasOpen = true, finishing = true))
        assertFalse(DraftRules.editorOpenAfterDestroy(wasOpen = false, finishing = false))
    }
}

class DraftStoreTest {
    @Test fun `a draft is taken once, by its own id`() {
        val store = DraftStore()
        val id = store.put("pick up milk")
        assertNull(store.take("someone else's guess"))
        assertEquals("pick up milk", store.take(id))
        assertNull(store.take(id))
        assertNull(store.take(null))
    }

    @Test fun `a newer draft replaces one not yet taken`() {
        val store = DraftStore()
        val first = store.put("one")
        val second = store.put("two")
        assertNotEquals(first, second)
        assertNull(store.take(first))
        assertEquals("two", store.take(second))
    }
}

class DraftTest {
    @Test fun `two arrivals of the same text are different drafts`() {
        // The editor reacts to a change of draft, so equal drafts would make the second arrival vanish.
        val first = Draft("pick up milk")
        assertNotEquals(first, Draft("pick up milk"))
        assertEquals(first, first)
    }
}
