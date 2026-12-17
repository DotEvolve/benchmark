package net.dotevolve.benchmark.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceEnvironmentTest {

    @Test
    fun isEmulator_detectsGoogleSdkGphoneArm64Avd() {
        assertTrue(
            DeviceEnvironment.isEmulator(
                fingerprint = "google/sdk_gphone64_arm64/emu64a:14/UE1A.230829.036/11228894:userdebug/dev-keys",
                model = "sdk_gphone64_arm64",
                manufacturer = "Google",
                brand = "google",
                device = "emu64a",
                hardware = "ranchu",
                product = "sdk_gphone64_arm64"
            )
        )
    }

    @Test
    fun isEmulator_detectsLegacyGoldfishX86Avd() {
        assertTrue(
            DeviceEnvironment.isEmulator(
                fingerprint = "generic_x86/sdk_google_phone_x86/generic_x86:11/RSR1.210210.001/7157438:userdebug/test-keys",
                model = "Android SDK built for x86",
                manufacturer = "Google",
                brand = "generic_x86",
                device = "generic_x86",
                hardware = "goldfish",
                product = "sdk_google_phone_x86"
            )
        )
    }

    @Test
    fun isEmulator_detectsGenymotion() {
        assertTrue(
            DeviceEnvironment.isEmulator(
                fingerprint = "Android/vbox86p/vbox86p:10/QP1A.190711.020/1:userdebug/test-keys",
                model = "Custom Phone",
                manufacturer = "Genymotion",
                brand = "Android",
                device = "vbox86p",
                hardware = "vbox86",
                product = "vbox86p"
            )
        )
    }

    @Test
    fun isEmulator_detectsCuttlefishAndWearEmulators() {
        assertTrue(
            DeviceEnvironment.isEmulator(
                fingerprint = "google/aosp_cf_x86_64_phone/vsoc_x86_64:14/AP1A/1:userdebug/test-keys",
                model = "Cuttlefish x86_64 phone",
                manufacturer = "Google",
                brand = "google",
                device = "vsoc_x86_64",
                hardware = "cutf_cvm",
                product = "aosp_cf_x86_64_phone"
            )
        )
        assertTrue(
            DeviceEnvironment.isEmulator(
                fingerprint = "google/sdk_gwear_x86_64/emu64x:13/TWD9/1:userdebug/dev-keys",
                model = "sdk_gwear_x86_64",
                manufacturer = "Google",
                brand = "google",
                device = "emu64x",
                hardware = "ranchu",
                product = "sdk_gwear_x86_64"
            )
        )
    }

    @Test
    fun isEmulator_allowsPhysicalDevicesAndCustomRoms() {
        // Pixel 8 Pro
        assertFalse(
            DeviceEnvironment.isEmulator(
                fingerprint = "google/husky/husky:15/AP3A.241005.015/123456:user/release-keys",
                model = "Pixel 8 Pro",
                manufacturer = "Google",
                brand = "google",
                device = "husky",
                hardware = "husky",
                product = "husky"
            )
        )
        // Samsung Galaxy S24 Ultra
        assertFalse(
            DeviceEnvironment.isEmulator(
                fingerprint = "samsung/e3qxxx/e3q:14/UP1A.231005.007/S928BXXU1AXB5:user/release-keys",
                model = "SM-S928B",
                manufacturer = "samsung",
                brand = "samsung",
                device = "e3q",
                hardware = "qcom",
                product = "e3qxxx"
            )
        )
        // Nothing Phone (2a)
        assertFalse(
            DeviceEnvironment.isEmulator(
                fingerprint = "Nothing/Pacman/Pacman:14/UP1A.231005.007/2403281800:user/release-keys",
                model = "A142",
                manufacturer = "Nothing",
                brand = "Nothing",
                device = "Pacman",
                hardware = "mt6886",
                product = "Pacman"
            )
        )
        // Custom ROM physical device with userdebug/test-keys must not false-positive
        assertFalse(
            DeviceEnvironment.isEmulator(
                fingerprint = "google/lineage_oriole/oriole:14/UQ1A.240205.002/100:userdebug/test-keys",
                model = "Pixel 6",
                manufacturer = "Google",
                brand = "google",
                device = "oriole",
                hardware = "oriole",
                product = "lineage_oriole"
            )
        )
    }

    @Test
    fun isEmulator_handlesNullFieldsSafely() {
        assertFalse(
            DeviceEnvironment.isEmulator(
                fingerprint = null,
                model = null,
                manufacturer = null,
                brand = null,
                device = null,
                hardware = null,
                product = null
            )
        )
    }

    @Test
    fun shouldAllowCloudUpload_blocksOnlyEmulatorInReleaseBuilds() {
        assertTrue(DeviceEnvironment.shouldAllowCloudUpload(isDebugBuild = true, isEmulatorDevice = true))
        assertTrue(DeviceEnvironment.shouldAllowCloudUpload(isDebugBuild = true, isEmulatorDevice = false))
        assertFalse(DeviceEnvironment.shouldAllowCloudUpload(isDebugBuild = false, isEmulatorDevice = true))
        assertTrue(DeviceEnvironment.shouldAllowCloudUpload(isDebugBuild = false, isEmulatorDevice = false))
    }
}
