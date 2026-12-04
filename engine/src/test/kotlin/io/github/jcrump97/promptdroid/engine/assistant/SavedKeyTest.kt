package io.github.jcrump97.promptdroid.engine.assistant

import org.junit.Assert.assertFalse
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

    @Test fun aPassingKeystoreFailureKeepsTheKey() {
        listOf(KeyStoreException("busy"), ProviderException("keystore daemon"), IOException("io"), IllegalStateException("x"))
            .forEach { assertFalse(it.toString(), SavedKey.isLost(it)) }
    }
}
