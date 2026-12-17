package net.dotevolve.benchmark.core

import android.os.Build
import androidx.annotation.VisibleForTesting
import net.dotevolve.benchmark.BuildConfig
import java.util.Locale

/**
 * Runtime environment helpers used to detect Android emulators and gate cloud benchmark uploads
 * so virtual test environments do not pollute production leaderboards.
 */
object DeviceEnvironment {

    @JvmStatic
    fun isEmulator(): Boolean {
        return isEmulator(
            fingerprint = Build.FINGERPRINT,
            model = Build.MODEL,
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            device = Build.DEVICE,
            hardware = Build.HARDWARE,
            product = Build.PRODUCT
        )
    }

    @JvmStatic
    @VisibleForTesting
    internal fun isEmulator(
        fingerprint: String?,
        model: String?,
        manufacturer: String?,
        brand: String?,
        device: String?,
        hardware: String?,
        product: String?
    ): Boolean {
        val fp = fingerprint?.lowercase(Locale.ROOT).orEmpty()
        val mdl = model?.lowercase(Locale.ROOT).orEmpty()
        val mfg = manufacturer?.lowercase(Locale.ROOT).orEmpty()
        val brd = brand?.lowercase(Locale.ROOT).orEmpty()
        val dev = device?.lowercase(Locale.ROOT).orEmpty()
        val hw = hardware?.lowercase(Locale.ROOT).orEmpty()
        val prod = product?.lowercase(Locale.ROOT).orEmpty()

        return fp.startsWith("generic")
            || fp.contains("emulator")
            || fp.contains("sdk_gphone")
            || fp.contains("sdk_phone")
            || fp.contains("sdk_gwear")
            || fp.contains("vbox86")
            || mdl.contains("google_sdk")
            || mdl.contains("sdk_gphone")
            || mdl.contains("sdk_gwear")
            || mdl.contains("sdk_google_atv")
            || mdl.contains("emulator")
            || mdl.contains("android sdk built for")
            || mdl.contains("simulator")
            || mfg.contains("genymotion")
            || (brd.startsWith("generic") && dev.startsWith("generic"))
            || dev.startsWith("emu64")
            || dev.startsWith("generic_x86")
            || dev == "generic"
            || dev == "generic_arm64"
            || dev == "vbox86p"
            || dev.startsWith("vsoc_")
            || hw == "goldfish"
            || hw == "ranchu"
            || hw.startsWith("vbox86")
            || hw == "nox"
            || hw == "ttvm_x86"
            || hw == "andy"
            || hw == "cuttlefish"
            || hw.contains("cutf_cvm")
            || prod == "sdk"
            || prod == "google_sdk"
            || prod == "sdk_x86"
            || prod == "sdk_x86_64"
            || prod == "sdk_arm64"
            || prod.startsWith("sdk_gphone")
            || prod.startsWith("sdk_phone")
            || prod.startsWith("sdk_gwear")
            || prod.startsWith("sdk_gtv")
            || prod.startsWith("sdk_car")
            || prod.startsWith("sdk_google_atv")
            || prod == "vbox86p"
            || prod == "emulator"
            || prod == "simulator"
            || prod.startsWith("aosp_cf_")
            || prod.startsWith("cf_x86")
            || prod.startsWith("cf_arm64")
    }

    /**
     * Allows cloud benchmark uploads in debug builds (for local/dev testing against
     * benchmark-dev.dotevolve.net) and on physical devices in release builds.
     * Release builds running on emulators save benchmarks locally only.
     */
    @JvmStatic
    fun shouldAllowCloudUpload(): Boolean {
        return shouldAllowCloudUpload(BuildConfig.DEBUG, isEmulator())
    }

    @JvmStatic
    @VisibleForTesting
    internal fun shouldAllowCloudUpload(isDebugBuild: Boolean, isEmulatorDevice: Boolean): Boolean {
        return isDebugBuild || !isEmulatorDevice
    }
}
