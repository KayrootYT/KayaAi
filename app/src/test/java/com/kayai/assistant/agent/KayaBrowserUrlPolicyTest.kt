package com.kayai.assistant.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KayaBrowserUrlPolicyTest {
    @Test fun acceptsHttpAndHttpsUrls() {
        assertEquals("https://example.com/path", KayaBrowserUrlPolicy.resolve("https://example.com/path"))
        assertEquals("http://example.com", KayaBrowserUrlPolicy.resolve("http://example.com"))
    }

    @Test fun addsHttpsToBareDomains() {
        assertEquals("https://example.com", KayaBrowserUrlPolicy.resolve("example.com"))
    }

    @Test fun turnsPlainTextIntoEncodedSearch() {
        assertEquals(
            "https://www.google.com/search?q=weather+in+Delhi",
            KayaBrowserUrlPolicy.resolve("weather in Delhi")
        )
    }

    @Test fun rejectsDangerousSchemesAndCredentialUrls() {
        assertNull(KayaBrowserUrlPolicy.resolve("javascript:alert(1)"))
        assertNull(KayaBrowserUrlPolicy.resolve("file:///etc/passwd"))
        assertNull(KayaBrowserUrlPolicy.resolve("content://private/data"))
        assertNull(KayaBrowserUrlPolicy.resolve("https://user:pass@example.com"))
    }

    @Test fun rejectsBlankAndMalformedInput() {
        assertNull(KayaBrowserUrlPolicy.resolve("   "))
        assertNull(KayaBrowserUrlPolicy.resolve("https://"))
    }
}
