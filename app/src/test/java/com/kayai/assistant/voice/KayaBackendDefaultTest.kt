package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaBackendDefaultTest {
    @Test
    fun freshInstallDefaultsToKayaOwnTts() {
        assertEquals(KayaOwnTtsEngine.VALUE_OWN, KayaOwnTtsEngine.migratedDefault(null, alreadyMigrated = false))
    }

    @Test
    fun oneTimeMigrationMovesOldCloudSelectionToKayaOwn() {
        assertEquals(
            KayaOwnTtsEngine.VALUE_OWN,
            KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_CLOUD, alreadyMigrated = false),
        )
    }

    @Test
    fun explicitBackendChoiceIsPreservedAfterOwnMigration() {
        assertEquals(
            KayaOwnTtsEngine.VALUE_CLOUD,
            KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_CLOUD, alreadyMigrated = true),
        )
        assertEquals(
            KayaOwnTtsEngine.VALUE_OWN,
            KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_OWN, alreadyMigrated = true),
        )
    }

    @Test
    fun missingPreferenceDefaultsToOwnAfterMigration() {
        assertEquals(KayaOwnTtsEngine.VALUE_OWN, KayaOwnTtsEngine.migratedDefault(null, alreadyMigrated = true))
    }

    @Test
    fun legacyCloudServerAndPhoneVoiceSelectionsAreForcedToKayaOwn() {
        listOf(
            KayaOwnTtsEngine.VALUE_CLOUD,
            KayaOwnTtsEngine.VALUE_SARVAM,
            KayaOwnTtsEngine.VALUE_BACKEND,
            KayaOwnTtsEngine.VALUE_DEVICE,
            null,
        ).forEach { previous ->
            assertEquals(KayaOwnTtsEngine.VALUE_OWN, KayaOwnTtsEngine.enforcedBackend(previous))
        }
    }

    @Test
    fun ownIsTheDefaultAndNotCloud() {
        assertTrue(KayaOwnTtsEngine.migratedDefault(null, alreadyMigrated = false) != KayaOwnTtsEngine.VALUE_CLOUD)
    }
}
