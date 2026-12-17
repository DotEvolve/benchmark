package net.dotevolve.benchmark.core

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import net.dotevolve.benchmark.BuildConfig
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Provides a privacy-preserving, stable UUID for grouping runs uploaded from
 * the same device installation on the web analytics dashboard.
 *
 * Derives a deterministic RFC-valid UUID from a salted SHA-256 hash of
 * [Settings.Secure.ANDROID_ID] so the raw device identifier never leaves the
 * device while the derived ID remains consistent across app updates and
 * reinstalls. Falls back to a persisted random UUID if ANDROID_ID is unavailable
 * or known to be a legacy/bogus placeholder.
 */
object DeviceIdentityProvider {
    private const val PREFS_NAME = "benchmark_prefs"
    private const val KEY_CLIENT_DEVICE_ID = "client_device_id"
    private const val DOMAIN_PREFIX = "net.dotevolve.benchmark:device-id:v1"
    private const val INVALID_LEGACY_ANDROID_ID = "9774d56d682e549c"

    @JvmStatic
    @Synchronized
    fun getOrCreateClientDeviceId(context: Context): String {
        val appContext = context.applicationContext ?: context
        return getOrCreateClientDeviceId(
            context = appContext,
            androidIdProvider = ::readAndroidId,
            salt = BuildConfig.DEVICE_ID_SALT
        )
    }

    @VisibleForTesting
    internal fun getOrCreateClientDeviceId(
        context: Context,
        androidIdProvider: (Context) -> String?,
        salt: String
    ): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return getOrCreateClientDeviceId(
            prefs = prefs,
            androidId = androidIdProvider(context),
            salt = salt
        )
    }

    @VisibleForTesting
    internal fun getOrCreateClientDeviceId(
        prefs: android.content.SharedPreferences,
        androidId: String?,
        salt: String
    ): String {
        val existing = prefs.getString(KEY_CLIENT_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) {
            return existing
        }

        val resolved = resolveClientDeviceId(androidId = androidId, salt = salt)
        prefs.edit { putString(KEY_CLIENT_DEVICE_ID, resolved) }
        return resolved
    }

    @VisibleForTesting
    internal fun resolveClientDeviceId(androidId: String?, salt: String): String {
        val normalizedAndroidId = normalizeValidAndroidId(androidId)
        return if (normalizedAndroidId != null) {
            deriveHashedDeviceId(normalizedAndroidId = normalizedAndroidId, salt = salt)
        } else {
            UUID.randomUUID().toString()
        }
    }

    @VisibleForTesting
    internal fun normalizeValidAndroidId(androidId: String?): String? {
        val trimmed = androidId?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (trimmed.isEmpty() || trimmed == INVALID_LEGACY_ANDROID_ID) {
            return null
        }
        return trimmed
    }

    @VisibleForTesting
    internal fun deriveHashedDeviceId(normalizedAndroidId: String, salt: String): String {
        val input = "$DOMAIN_PREFIX:${salt.trim()}:$normalizedAndroidId"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        val uuidBytes = digest.copyOf(16)
        // Set RFC 4122 version 5 (SHA-based name UUID) and IETF variant bits so strict UUID validators accept it.
        uuidBytes[6] = ((uuidBytes[6].toInt() and 0x0F) or 0x50).toByte()
        uuidBytes[8] = ((uuidBytes[8].toInt() and 0x3F) or 0x80).toByte()
        val buffer = ByteBuffer.wrap(uuidBytes)
        return UUID(buffer.long, buffer.long).toString()
    }

    @SuppressLint("HardwareIds")
    private fun readAndroidId(context: Context): String? {
        return try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Throwable) {
            null
        }
    }
}
