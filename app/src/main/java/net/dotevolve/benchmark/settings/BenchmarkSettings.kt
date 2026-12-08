package net.dotevolve.benchmark.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.core.content.edit

object BenchmarkSettings {

    private const val PREFS_NAME = "settings"

    const val KEY_THEME_MODE = "theme_mode"
    const val KEY_LEGACY_DARK_MODE = "dark_mode"

    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"

    const val KEY_SCHEDULE_ENABLED = "schedule_enabled"
    const val KEY_SCHEDULE_INTERVAL_HOURS = "schedule_interval_hours"
    const val KEY_SCHEDULE_FLEX_HOURS = "schedule_flex_hours"
    const val KEY_SCHEDULE_REQUIRE_CHARGING = "schedule_require_charging"
    const val KEY_SCHEDULE_REQUIRE_DEVICE_IDLE = "schedule_require_device_idle"
    const val KEY_SCHEDULE_UPLOAD_ENABLED = "schedule_upload_enabled"
    const val KEY_SCHEDULE_CONFIG_VERSION = "schedule_config_version"
    const val KEY_LAST_SCHEDULED_RUN_MS = "last_scheduled_run_ms"
    const val KEY_LAST_SCHEDULED_STATUS = "last_scheduled_status"

    const val CURRENT_SCHEDULE_CONFIG_VERSION = 2

    const val DEFAULT_INTERVAL_HOURS = 6
    const val DEFAULT_FLEX_HOURS = 6

    val SUPPORTED_INTERVAL_HOURS = listOf(6, 8, 12, 24)
    val SUPPORTED_FLEX_HOURS = listOf(2, 4, 6)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @JvmStatic
    fun getThemeMode(context: Context): String {
        val sp = prefs(context)
        val stored = sp.getString(KEY_THEME_MODE, null)
        if (stored == THEME_SYSTEM || stored == THEME_LIGHT || stored == THEME_DARK) {
            return stored
        }
        if (sp.contains(KEY_LEGACY_DARK_MODE)) {
            return if (sp.getBoolean(KEY_LEGACY_DARK_MODE, false)) THEME_DARK else THEME_LIGHT
        }
        return THEME_SYSTEM
    }

    @JvmStatic
    fun setThemeMode(context: Context, mode: String) {
        val normalized = when (mode) {
            THEME_LIGHT, THEME_DARK -> mode
            else -> THEME_SYSTEM
        }
        prefs(context).edit {
            putString(KEY_THEME_MODE, normalized)
            when (normalized) {
                THEME_DARK -> putBoolean(KEY_LEGACY_DARK_MODE, true)
                THEME_LIGHT -> putBoolean(KEY_LEGACY_DARK_MODE, false)
                else -> remove(KEY_LEGACY_DARK_MODE)
            }
        }
    }

    @JvmStatic
    fun isDarkThemeEffective(context: Context): Boolean {
        return when (getThemeMode(context)) {
            THEME_DARK -> true
            THEME_LIGHT -> false
            else -> {
                val nightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                nightMode == Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    @JvmStatic
    fun isScheduleEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCHEDULE_ENABLED, true)

    @JvmStatic
    fun setScheduleEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_SCHEDULE_ENABLED, enabled) }
    }

    @JvmStatic
    fun getScheduleIntervalHours(context: Context): Int {
        val raw = prefs(context).getInt(KEY_SCHEDULE_INTERVAL_HOURS, DEFAULT_INTERVAL_HOURS)
        return if (raw in SUPPORTED_INTERVAL_HOURS) raw else DEFAULT_INTERVAL_HOURS
    }

    @JvmStatic
    fun setScheduleIntervalHours(context: Context, hours: Int) {
        val sanitized = if (hours in SUPPORTED_INTERVAL_HOURS) hours else DEFAULT_INTERVAL_HOURS
        prefs(context).edit { putInt(KEY_SCHEDULE_INTERVAL_HOURS, sanitized) }
    }

    @JvmStatic
    fun getScheduleFlexHours(context: Context): Int {
        val interval = getScheduleIntervalHours(context)
        val raw = prefs(context).getInt(KEY_SCHEDULE_FLEX_HOURS, DEFAULT_FLEX_HOURS)
        val sanitized = if (raw in SUPPORTED_FLEX_HOURS) raw else DEFAULT_FLEX_HOURS
        return sanitized.coerceAtMost(interval)
    }

    @JvmStatic
    fun setScheduleFlexHours(context: Context, hours: Int) {
        val sanitized = if (hours in SUPPORTED_FLEX_HOURS) hours else DEFAULT_FLEX_HOURS
        prefs(context).edit { putInt(KEY_SCHEDULE_FLEX_HOURS, sanitized) }
    }

    @JvmStatic
    fun isScheduleRequireCharging(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCHEDULE_REQUIRE_CHARGING, true)

    @JvmStatic
    fun setScheduleRequireCharging(context: Context, requireCharging: Boolean) {
        prefs(context).edit { putBoolean(KEY_SCHEDULE_REQUIRE_CHARGING, requireCharging) }
    }

    @JvmStatic
    fun isScheduleRequireDeviceIdle(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCHEDULE_REQUIRE_DEVICE_IDLE, true)

    @JvmStatic
    fun setScheduleRequireDeviceIdle(context: Context, requireIdle: Boolean) {
        prefs(context).edit { putBoolean(KEY_SCHEDULE_REQUIRE_DEVICE_IDLE, requireIdle) }
    }

    @JvmStatic
    fun isScheduleUploadEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCHEDULE_UPLOAD_ENABLED, true)

    @JvmStatic
    fun setScheduleUploadEnabled(context: Context, uploadEnabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_SCHEDULE_UPLOAD_ENABLED, uploadEnabled) }
    }

    @JvmStatic
    fun getAppliedScheduleConfigVersion(context: Context): Int =
        prefs(context).getInt(KEY_SCHEDULE_CONFIG_VERSION, 0)

    @JvmStatic
    fun setAppliedScheduleConfigVersion(context: Context, version: Int) {
        prefs(context).edit { putInt(KEY_SCHEDULE_CONFIG_VERSION, version) }
    }

    @JvmStatic
    fun getLastScheduledRunMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SCHEDULED_RUN_MS, 0L)

    @JvmStatic
    fun getLastScheduledStatus(context: Context): String =
        prefs(context).getString(KEY_LAST_SCHEDULED_STATUS, "") ?: ""

    @JvmStatic
    fun recordScheduledRunOutcome(context: Context, timestampMs: Long, status: String) {
        prefs(context).edit {
            putLong(KEY_LAST_SCHEDULED_RUN_MS, timestampMs)
            putString(KEY_LAST_SCHEDULED_STATUS, status)
        }
    }
}
