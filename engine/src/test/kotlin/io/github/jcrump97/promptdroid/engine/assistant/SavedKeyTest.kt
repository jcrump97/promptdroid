package io.github.jcrump97.promptdroid.engine.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

class SavedKeyTest {
    @Test fun aKeyThatCanNeverBeReadIsDropped() {
        listOf(
            AEADBadTagException("tag mismatch"),
            object : InvalidKeyException("invalidated") {}, // how KeyPermanentlyInvalidatedException looks here
            UnrecoverableKeyException("gone"),
            IllegalArgumentException("bad base-64"),
        ).forEach { assertTrue(it.toString(), SavedKey.isLost(it)) }
    }

    @Test fun aPassingFailureStopsTheRequestInsteadOfSendingWithoutTheKey() {
        assertNull(SavedKey.readFailure(AEADBadTagException("tag mismatch")))
        val e = SavedKey.readFailure(KeyStoreException("busy sk-secret"))!!
        assertEquals(AssistantException.Kind.BAD_KEY, e.kind)
        assertEquals(SavedKey.UNREADABLE, e.message)
    }

    @Test fun readDropsOnlyALostKeyAndStopsOnAPassingFailure() {
        var dropped = 0
        assertEquals("sk", SavedKey.read({ dropped++ }) { "sk" })
        assertNull(SavedKey.read({ dropped++ }) { throw UnrecoverableKeyException("gone") })
        assertEquals(1, dropped)
        try {
            SavedKey.read({ dropped++ }) { throw KeyStoreException("busy") }
            fail("expected BAD_KEY")
        } catch (e: AssistantException) {
            assertEquals(AssistantException.Kind.BAD_KEY, e.kind)
        }
        assertEquals(1, dropped)
    }

    @Test fun aPassingKeystoreFailureKeepsTheKey() {
        listOf(KeyStoreException("busy"), ProviderException("keystore daemon"), IOException("io"), IllegalStateException("x"))
            .forEach { assertFalse(it.toString(), SavedKey.isLost(it)) }
    }
}
