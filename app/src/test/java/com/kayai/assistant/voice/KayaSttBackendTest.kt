package com.kayai.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class KayaSttBackendTest {
    @Test
    fun kayaSttSelectionIsPreservedAfterMigration() {
        assertEquals(KayaSttBackend.KAYA_STT, KayaSttBackend.normalizeBackend(KayaSttBackend.KAYA_STT))
        assertEquals(KayaSttBackend.KAYA_STT, KayaSttBackend.migratedDefault(KayaSttBackend.KAYA_STT, true))
    }

    @Test
    fun freshInstallDefaultRemainsCloud() {
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.migratedDefault(null, false))
    }

    @Test
    fun unknownLegacySelectionDoesNotAccidentallyEnableKayaStt() {
        assertEquals(KayaSttBackend.CLOUD, KayaSttBackend.normalizeBackend("unknown"))
    }
}
