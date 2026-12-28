package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class KayaBackendDefaultTest {
    @Test
    fun freshInstallDefaultsToPreviouslyInstalledDeviceVoice() {
        assertEquals(KayaOwnTtsEngine.VALUE_DEVICE, KayaOwnTtsEngine.migratedDefault(null, alreadyMigrated = false))
    }

    @Test
    fun forcedKayaOwnRolloutIsRevertedToPreviouslyInstalledDeviceVoice() {
        assertEquals(KayaOwnTtsEngine.VALUE_DEVICE, KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_OWN, alreadyMigrated = false))
    }

    @Test
    fun explicitPreviousCloudSelectionIsPreserved() {
        assertEquals(KayaOwnTtsEngine.VALUE_CLOUD, KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_CLOUD, alreadyMigrated = false))
    }

    @Test
    fun explicitPreviousSarvamAndBackendSelectionsArePreserved() {
        assertEquals(KayaOwnTtsEngine.VALUE_SARVAM, KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_SARVAM, alreadyMigrated = false))
        assertEquals(KayaOwnTtsEngine.VALUE_BACKEND, KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_BACKEND, alreadyMigrated = false))
    }

    @Test
    fun savedSelectionIsNotChangedAfterRestoreMigration() {
        assertEquals(KayaOwnTtsEngine.VALUE_OWN, KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_OWN, alreadyMigrated = true))
        assertEquals(KayaOwnTtsEngine.VALUE_DEVICE, KayaOwnTtsEngine.migratedDefault(null, alreadyMigrated = true))
    }
}
