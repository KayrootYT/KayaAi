package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaBackendDefaultTest {
    @Test
    fun freshInstallDefaultsToGoogleCloudNotOwn() {
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.migratedDefault(null, alreadyMigrated = false))
        assertEquals(
            KayaOwnTtsEngine.VALUE_CLOUD,
            KayaOwnTtsEngine.migratedDefault(null, alreadyMigrated = false),
        )
    }

    @Test
    fun oneTimeMigrationSwitchesExistingOwnSelectionToGoogleCloud() {
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.migratedDefault(KayaSttBackend.OWN, alreadyMigrated = false))
        assertEquals(
            KayaOwnTtsEngine.VALUE_CLOUD,
            KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_OWN, alreadyMigrated = false),
        )
    }

    @Test
    fun afterMigrationExplicitUnderTrainingChoiceIsRespected() {
        assertEquals(KayaSttBackend.OWN, KayaSttBackend.migratedDefault(KayaSttBackend.OWN, alreadyMigrated = true))
        assertEquals(KayaSttBackend.KAYA_API, KayaSttBackend.migratedDefault(KayaSttBackend.KAYA_API, alreadyMigrated = true))
        assertEquals(
            KayaOwnTtsEngine.VALUE_OWN,
            KayaOwnTtsEngine.migratedDefault(KayaOwnTtsEngine.VALUE_OWN, alreadyMigrated = true),
        )
    }

    @Test
    fun ownIsNeverThePreMigrationDefault() {
        assertTrue(KayaSttBackend.migratedDefault(null, alreadyMigrated = false) != KayaSttBackend.OWN)
        assertTrue(KayaSttBackend.migratedDefault(null, alreadyMigrated = true) != KayaSttBackend.OWN)
        assertTrue(
            KayaOwnTtsEngine.migratedDefault(null, alreadyMigrated = false) != KayaOwnTtsEngine.VALUE_OWN,
        )
    }
}
