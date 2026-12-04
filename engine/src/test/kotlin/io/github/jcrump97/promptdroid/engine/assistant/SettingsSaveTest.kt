package io.github.jcrump97.promptdroid.engine.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSaveTest {
    private val on = AssistantSettings().agreed()
    private val default = AssistantPrompt.DEFAULT_SYSTEM_PROMPT

    private fun saved(o: SettingsSave.Outcome) = o as SettingsSave.Outcome.Saved

    @Test fun thePromptAndModelSaveBeforeThereIsAServer() {
        val s = saved(SettingsSave.apply(on, "  ", " google/gemma-4-e4b ", "Be brief.", removeKey = false))
        assertEquals(on.copy(model = "google/gemma-4-e4b", systemPrompt = "Be brief."), s.settings)
        assertEquals(Readiness.NEEDS_ENDPOINT, AssistantGate.readiness(s.settings))
    }

    @Test fun aTypedKeyNeedsAnAddress() {
        val o = SettingsSave.apply(on, " ", "m", default, removeKey = false, typedKey = "sk-test")
        assertEquals(SettingsSave.KEY_NEEDS_ADDRESS, (o as SettingsSave.Outcome.Refused).reason)
        assertTrue(SettingsSave.apply(on, "192.168.1.50:1234", "m", default, false, "sk-test") is SettingsSave.Outcome.Saved)
    }

    @Test fun anAddressIsStoredNormalised() {
        val s = saved(SettingsSave.apply(on, "192.168.1.50:1234", "m", default, removeKey = false))
        assertEquals("http://192.168.1.50:1234/v1", s.settings.baseUrl)
        assertNull(s.settings.systemPrompt)
    }

    @Test fun anUnusableAddressIsRefusedWithTheReason() {
        val o = SettingsSave.apply(on, "http://api.example.com", "m", default, removeKey = false)
        assertTrue((o as SettingsSave.Outcome.Refused).reason.contains("https://"))
    }

    @Test fun theDefaultPromptOrABlankOneSavesAsNone() {
        assertNull(saved(SettingsSave.apply(on, "", "m", "  $default \n", removeKey = false)).settings.systemPrompt)
        assertNull(saved(SettingsSave.apply(on, "", "m", " ", removeKey = false)).settings.systemPrompt)
    }

    @Test fun theSavedKeyStaysOnlyWithItsAddress() {
        val at = on.copy(baseUrl = "http://192.168.1.50:1234/v1")
        assertFalse(saved(SettingsSave.apply(at, "192.168.1.50:1234/v1/", "m", default, removeKey = false)).dropKey)
        assertTrue(saved(SettingsSave.apply(at, "192.168.1.51:1234", "m", default, removeKey = false)).dropKey)
        assertTrue(saved(SettingsSave.apply(at, "", "m", default, removeKey = false)).dropKey)
        assertTrue(saved(SettingsSave.apply(at, at.baseUrl, "m", default, removeKey = true)).dropKey)
    }
}
