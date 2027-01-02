package com.kayai.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneActionCommandRouterTest {
    private val apps = listOf(
        InstalledAppTarget("WhatsApp", "com.whatsapp"),
        InstalledAppTarget("YouTube", "com.google.android.youtube"),
        InstalledAppTarget("Settings", "com.android.settings")
    )

    @Test fun resolvesEnglishLaunchCommand() {
        val result = PhoneActionCommandRouter.resolve("Open WhatsApp", apps)
        assertEquals("com.whatsapp", result.targets.single().packageName)
        assertTrue(result.recognized)
    }

    @Test fun resolvesHindiSuffixCommands() {
        assertEquals("com.whatsapp", PhoneActionCommandRouter.resolve("WhatsApp kholo", apps).targets.single().packageName)
        assertEquals("com.whatsapp", PhoneActionCommandRouter.resolve("WhatsApp khol do", apps).targets.single().packageName)
        assertEquals("com.google.android.youtube", PhoneActionCommandRouter.resolve("YouTube chala do", apps).targets.single().packageName)
    }

    @Test fun resolvesHindiScriptAppCommands() {
        assertEquals("com.whatsapp", PhoneActionCommandRouter.resolve("व्हाट्सएप खोलो", apps).targets.single().packageName)
        assertEquals("com.google.android.youtube", PhoneActionCommandRouter.resolve("यूट्यूब चलाओ", apps).targets.single().packageName)
    }

    @Test fun resolvesPoliteNaturalPhrases() {
        assertEquals("com.whatsapp", PhoneActionCommandRouter.resolve("Please open WhatsApp", apps).targets.single().packageName)
        assertEquals("com.whatsapp", PhoneActionCommandRouter.resolve("Mujhe WhatsApp kholo", apps).targets.single().packageName)
        assertEquals("com.whatsapp", PhoneActionCommandRouter.resolve("Mere liye WhatsApp khol do", apps).targets.single().packageName)
    }

    @Test fun distinguishesOrdinaryPromptsFromPhoneCommands() {
        val ordinary = PhoneActionCommandRouter.resolve("What is the weather today?", apps)
        assertFalse(ordinary.recognized)
        assertTrue(ordinary.targets.isEmpty())
    }

    @Test fun recognizedButMissingAppsDoNotBecomeAiPrompts() {
        val missing = PhoneActionCommandRouter.resolve("Open Instagram", apps)
        assertTrue(missing.recognized)
        assertTrue(missing.targets.isEmpty())
        assertTrue(missing.message.contains("instagram", ignoreCase = true))
    }

    @Test fun rejectsBareAppNameAndResolvesCasualHindiPrefixes() {
        assertFalse(PhoneActionCommandRouter.resolve("WhatsApp", apps).recognized)
        assertFalse(PhoneActionCommandRouter.resolve("YouTube", apps).recognized)
        assertEquals("com.google.android.youtube", PhoneActionCommandRouter.resolve("Hey Kaya zara YouTube chala do yaar", apps).targets.single().packageName)
    }

    @Test fun resolvesVendorPrefixedAndAliasedApps() {
        val richApps = apps + listOf(
            InstalledAppTarget("Google Chrome", "com.android.chrome"),
            InstalledAppTarget("Google Photos", "com.google.android.apps.photos"),
            InstalledAppTarget("Google Pay", "com.google.android.apps.nbu.paisa.user"),
            InstalledAppTarget("Google Play Store", "com.android.vending")
        )
        assertEquals("com.android.chrome", PhoneActionCommandRouter.resolve("open chrome", richApps).targets.single().packageName)
        assertEquals("com.google.android.apps.photos", PhoneActionCommandRouter.resolve("gallery khol do", richApps).targets.single().packageName)
        assertEquals("com.google.android.apps.nbu.paisa.user", PhoneActionCommandRouter.resolve("gpay open karo", richApps).targets.single().packageName)
        assertEquals("com.android.vending", PhoneActionCommandRouter.resolve("प्ले स्टोर खोलो", richApps).targets.single().packageName)
    }
}
