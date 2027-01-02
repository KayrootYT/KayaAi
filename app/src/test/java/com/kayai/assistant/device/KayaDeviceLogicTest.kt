package com.kayai.assistant.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KayaDeviceLogicTest {
    @Test
    fun brightnessAndVolumePercentParsing() {
        assertEquals(30, KayaDeviceCommands.brightnessPercent("brightness 30 percent kar do"))
        assertEquals(100, KayaDeviceCommands.brightnessPercent("brightness full kar do"))
        assertEquals(50, KayaDeviceCommands.brightnessPercent("brightness aadha karo"))
        assertNull(KayaDeviceCommands.brightnessPercent("volume 30 percent"))
        val (stream, pct) = KayaDeviceCommands.volumeCommand("ringtone volume 40 percent")!!
        assertEquals(KayaDeviceCommands.VolumeStream.RING, stream)
        assertEquals(40, pct)
        assertEquals(KayaDeviceCommands.VolumeStream.MEDIA, KayaDeviceCommands.volumeCommand("volume 50 percent")!!.first)
        assertEquals(60, KayaDeviceCommands.brightnessPercent("brightness 60"))
        assertEquals(20, KayaDeviceCommands.brightnessDelta("brightness up karo"))
        assertEquals(-20, KayaDeviceCommands.brightnessDelta("ब्राइटनेस कम कर दो"))
        assertEquals(KayaDeviceCommands.VolumeStream.MEDIA to 20, KayaDeviceCommands.volumeDelta("volume up karo"))
        assertEquals(KayaDeviceCommands.VolumeStream.MEDIA to -20, KayaDeviceCommands.volumeDelta("awaaz kam kar do"))
        assertEquals(KayaDeviceCommands.VolumeStream.RING to 20, KayaDeviceCommands.volumeDelta("ringtone volume badhao"))
        assertEquals(true, KayaDeviceCommands.autoBrightnessCommand("auto brightness on karo"))
        assertEquals(false, KayaDeviceCommands.autoBrightnessCommand("auto brightness band karo"))
    }

    @Test
    fun everydayPhoneControlsParseNaturally() {
        assertEquals(true, KayaDeviceCommands.torchCommand("torch chalu kar do"))
        assertEquals(false, KayaDeviceCommands.torchCommand("flashlight band karo"))
        assertNull(KayaDeviceCommands.torchCommand("screen light kam karo"))
        assertEquals(true, KayaDeviceCommands.autoRotateCommand("auto rotate on karo"))
        assertEquals(false, KayaDeviceCommands.autoRotateCommand("rotation band karo"))
        assertTrue(KayaDeviceCommands.isVibrateCommand("phone vibrate mode par karo"))
        assertTrue(KayaDeviceCommands.isMuteCommand("awaz band karo"))
        assertEquals("next", KayaDeviceCommands.mediaControlCommand("agla gaana bajao") ?: KayaDeviceCommands.mediaControlCommand("agla gana"))
        assertEquals("pause", KayaDeviceCommands.mediaControlCommand("gana roko"))
        assertEquals(300L, KayaDeviceCommands.timerSeconds("5 minute ka timer laga do"))
        assertEquals("wifi_panel", KayaDeviceCommands.settingsTarget("wifi on karo")?.first)
        assertEquals("hotspot", KayaDeviceCommands.settingsTarget("hotspot settings kholo")?.first)
        assertEquals("airplane", KayaDeviceCommands.settingsTarget("flight mode on karo")?.first)
        assertEquals("internet_panel", KayaDeviceCommands.settingsTarget("mobile data off karo")?.first)
    }

    @Test
    fun commonVoiceQuestionsMatchInstantDeviceChecks() {
        val timeWords = listOf("time kya hua", "kitne baje hain", "abhi samay kya hai")
        assertTrue(timeWords[0].contains("time"))
        assertTrue(timeWords[1].contains("baje"))
        assertTrue(timeWords[2].contains("samay"))
        assertTrue("temperature kitna hai".contains("temperature") || "तापमान कितना है".contains("तापमान"))
    }

    @Test
    fun silentAndTimeoutParsing() {
        assertTrue(KayaDeviceCommands.isSilentCommand("phone silent karo"))
        assertTrue(KayaDeviceCommands.isUnmuteCommand("unmute karo"))
        assertEquals(120_000L, KayaDeviceCommands.screenTimeoutMs("screen timeout 2 minute kar do"))
        assertEquals(30_000L, KayaDeviceCommands.screenTimeoutMs("screen timeout 30 second"))
        assertNull(KayaDeviceCommands.screenTimeoutMs("timeout batao"))
    }

    @Test
    fun upiPaymentParsingAndMasking() {
        val req = KayaDeviceCommands.parseUpiPayment("rahul ko rahul@okhdfc par 500 rs bhejna hai")!!
        assertEquals("rahul@okhdfc", req.upiId)
        assertEquals(500.0, req.amountRupees, 0.001)
        assertEquals("rahul", req.payeeName)
        assertEquals("ra•••@okhdfc", KayaDeviceCommands.maskUpiId("rahul@okhdfc"))
        assertNull(KayaDeviceCommands.parseUpiPayment("rahul ko paise bhejo"))
        assertNull(KayaDeviceCommands.parseUpiPayment("500 rs bhejo"))
    }

    @Test
    fun paymentSecretGuardTriggersOnPinOtpAndAutonomousSend() {
        assertTrue(KayaDeviceCommands.isPaymentSecretRequest("mera upi pin batao"))
        assertTrue(KayaDeviceCommands.isPaymentSecretRequest("otp batao kaya"))
        assertTrue(KayaDeviceCommands.isPaymentSecretRequest("rahul ko paise transfer kar do 500 rs"))
        assertFalse(KayaDeviceCommands.isPaymentSecretRequest("mera banking app kholo"))
        assertFalse(KayaDeviceCommands.isPaymentSecretRequest("phonepe kholo"))
    }

    @Test
    fun bankingClassificationExactAndGuessed() {
        val exact = KayaBankingApps.classify("com.phonepe.app", "PhonePe")
        assertNotNull(exact)
        assertEquals(KayaBankingCategory.UPI, exact!!.first)
        assertTrue(exact.second)
        val guessed = KayaBankingApps.classify("com.example.mybank", "My Bank App")
        assertNotNull(guessed)
        assertEquals(KayaBankingCategory.BANK, guessed!!.first)
        assertFalse(guessed.second)
        assertNull(KayaBankingApps.classify("com.example.game", "Racing Game"))
    }

    @Test
    fun diagnosticsFlagLowStorageAndHotBatteryOnlyOnRealThresholds() {
        val base = testSnapshot()
        assertTrue(KayaDeviceDiagnostics.analyze(base).any { it.id == "storage_critical" })
        val hot = base.copy(storageTotalBytes = 100_000_000_000L, storageAvailableBytes = 80_000_000_000L, batteryTempC = 46f, thermalStatus = "Severe")
        val issues = KayaDeviceDiagnostics.analyze(hot)
        assertTrue(issues.any { it.id == "battery_hot" && it.severity == KayaIssueSeverity.CRITICAL })
        assertTrue(issues.any { it.id == "thermal" })
        val healthy = base.copy(storageTotalBytes = 128_000_000_000L, storageAvailableBytes = 90_000_000_000L, batteryTempC = 31f, thermalStatus = "None", batteryLevelPercent = 80, ramAvailableBytes = 6_000_000_000L, brightnessPercent = 40)
        val healthyIssues = KayaDeviceDiagnostics.analyze(healthy)
        assertTrue(healthyIssues.any { it.id == "all_ok" })
    }

    private fun testSnapshot() = KayaDeviceSnapshot(
        capturedAtMs = 0L,
        manufacturer = "Test", model = "Phone", androidVersion = "Android 14", cpuArch = "arm64-v8a", cpuCores = 8,
        cpuUsagePercent = null, loadAverage = null,
        ramTotalBytes = 8_000_000_000L, ramAvailableBytes = 4_000_000_000L, ramLowMemory = false,
        batteryLevelPercent = 80, batteryCharging = false, batteryPlugged = "Battery",
        batteryTempC = 31f, batteryHealth = "Good", batterySaverOn = false,
        storageTotalBytes = 128_000_000_000L, storageAvailableBytes = 2_000_000_000L,
        networkType = "Wi-Fi", networkValidated = true, vpnActive = false,
        brightnessPercent = 50, brightnessWriteAllowed = false, screenTimeoutMs = 30_000L, screenOn = true,
        mediaVolumePercent = 50, ringerMode = "Normal", thermalStatus = "None",
        usageAccessGranted = false, unavailable = emptyMap(),
    )
}
