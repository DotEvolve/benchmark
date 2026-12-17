package net.dotevolve.benchmark.core

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class DeviceIdentityProviderTest {

    private val strictUuidV5Regex =
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-5[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    @Test
    fun deriveHashedDeviceId_isDeterministicAndValidRfcUuid() {
        val id1 = DeviceIdentityProvider.resolveClientDeviceId("a1b2c3d4e5f60708", "prod-salt-1")
        val id2 = DeviceIdentityProvider.resolveClientDeviceId("A1B2C3D4E5F60708 ", "prod-salt-1")

        assertEquals(id1, id2)
        assertTrue("Expected valid RFC UUID v5, got $id1", strictUuidV5Regex.matches(id1))
        val parsed = UUID.fromString(id1)
        assertEquals(5, parsed.version())
        assertEquals(2, parsed.variant())
        assertFalse(id1.replace("-", "").contains("a1b2c3d4e5f60708"))
    }

    @Test
    fun deriveHashedDeviceId_variesBySaltAndAndroidId() {
        val base = DeviceIdentityProvider.resolveClientDeviceId("1122334455667788", "salt-a")
        val diffSalt = DeviceIdentityProvider.resolveClientDeviceId("1122334455667788", "salt-b")
        val diffDevice = DeviceIdentityProvider.resolveClientDeviceId("8877665544332211", "salt-a")

        assertNotEquals(base, diffSalt)
        assertNotEquals(base, diffDevice)
    }

    @Test
    fun normalizeValidAndroidId_rejectsNullBlankAndLegacyPlaceholder() {
        assertNull(DeviceIdentityProvider.normalizeValidAndroidId(null))
        assertNull(DeviceIdentityProvider.normalizeValidAndroidId(""))
        assertNull(DeviceIdentityProvider.normalizeValidAndroidId("   "))
        assertNull(DeviceIdentityProvider.normalizeValidAndroidId("9774d56d682e549c"))
        assertNull(DeviceIdentityProvider.normalizeValidAndroidId("9774D56D682E549C"))
        assertEquals("deadbeef12345678", DeviceIdentityProvider.normalizeValidAndroidId(" DEADBEEF12345678 "))
    }

    @Test
    fun resolveClientDeviceId_fallsBackToRandomUuidWhenAndroidIdInvalid() {
        val first = DeviceIdentityProvider.resolveClientDeviceId("9774d56d682e549c", "prod-salt")
        val second = DeviceIdentityProvider.resolveClientDeviceId(null, "prod-salt")

        assertNotEquals(first, second)
        assertEquals(4, UUID.fromString(first).version())
        assertEquals(4, UUID.fromString(second).version())
    }

    @Test
    fun getOrCreateClientDeviceId_preservesIdAcrossSimulatedReinstall() {
        val firstInstallPrefs = InMemorySharedPreferences()

        val idBeforeUninstall = DeviceIdentityProvider.getOrCreateClientDeviceId(
            prefs = firstInstallPrefs,
            androidId = "cafe0123456789ab",
            salt = "release-salt"
        )

        // Simulate app uninstall + reinstall (fresh SharedPreferences, same ANDROID_ID + salt)
        val reinstallPrefs = InMemorySharedPreferences()

        val idAfterReinstall = DeviceIdentityProvider.getOrCreateClientDeviceId(
            prefs = reinstallPrefs,
            androidId = "cafe0123456789ab",
            salt = "release-salt"
        )

        assertEquals(idBeforeUninstall, idAfterReinstall)
        assertEquals(idBeforeUninstall, reinstallPrefs.getString("client_device_id", null))
    }

    @Test
    fun getOrCreateClientDeviceId_preservesPreExistingLegacyUuidOnAppUpdate() {
        val legacyUuid = "11111111-2222-4333-8444-555555555555"
        val prefs = InMemorySharedPreferences().apply {
            edit().putString("client_device_id", legacyUuid).apply()
        }

        val resolved = DeviceIdentityProvider.getOrCreateClientDeviceId(
            prefs = prefs,
            androidId = "cafe0123456789ab",
            salt = "release-salt"
        )

        assertEquals(legacyUuid, resolved)
    }

    @Test
    fun getOrCreateClientDeviceId_persistsRandomFallbackAcrossCalls() {
        val prefs = InMemorySharedPreferences()

        val first = DeviceIdentityProvider.getOrCreateClientDeviceId(
            prefs = prefs,
            androidId = null,
            salt = "release-salt"
        )
        val second = DeviceIdentityProvider.getOrCreateClientDeviceId(
            prefs = prefs,
            androidId = null,
            salt = "release-salt"
        )

        assertEquals(first, second)
        assertEquals(4, UUID.fromString(first).version())
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}
