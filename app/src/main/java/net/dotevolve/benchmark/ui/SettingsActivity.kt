package net.dotevolve.benchmark.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dotevolve.benchmark.BuildConfig
import net.dotevolve.benchmark.core.BenchmarkEngine
import net.dotevolve.benchmark.core.DeviceIdentityProvider
import net.dotevolve.benchmark.settings.BenchmarkSettings
import net.dotevolve.benchmark.work.ScheduledBenchmarkWorker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            var themeMode by remember { mutableStateOf(BenchmarkSettings.getThemeMode(this)) }
            val isDark = when (themeMode) {
                BenchmarkSettings.THEME_DARK -> true
                BenchmarkSettings.THEME_LIGHT -> false
                else -> BenchmarkSettings.isDarkThemeEffective(this)
            }

            BenchmarkTheme(darkTheme = isDark) {
                SettingsScreen(
                    themeMode = themeMode,
                    onThemeModeChange = { selected ->
                        themeMode = selected
                        BenchmarkSettings.setThemeMode(this, selected)
                    },
                    onBackClick = { finish() }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    themeMode: String,
    onThemeModeChange: (String) -> Unit,
    onBackClick: () -> Unit
) {
    val context = LocalContext.current

    var scheduleEnabled by remember { mutableStateOf(BenchmarkSettings.isScheduleEnabled(context)) }
    var intervalHours by remember { mutableIntStateOf(BenchmarkSettings.getScheduleIntervalHours(context)) }
    var flexHours by remember { mutableIntStateOf(BenchmarkSettings.getScheduleFlexHours(context)) }
    var requireCharging by remember { mutableStateOf(BenchmarkSettings.isScheduleRequireCharging(context)) }
    var requireDeviceIdle by remember { mutableStateOf(BenchmarkSettings.isScheduleRequireDeviceIdle(context)) }
    var uploadEnabled by remember { mutableStateOf(BenchmarkSettings.isScheduleUploadEnabled(context)) }

    val lastRunMs = remember { BenchmarkSettings.getLastScheduledRunMs(context) }
    val lastRunStatus = remember { BenchmarkSettings.getLastScheduledStatus(context) }
    val clientDeviceId = remember { DeviceIdentityProvider.getOrCreateClientDeviceId(context) }

    fun applyScheduleChange() {
        ScheduledBenchmarkWorker.updateScheduleFromSettings(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 16.dp + padding.calculateStartPadding(layoutDirection),
                    end = 16.dp + padding.calculateEndPadding(layoutDirection),
                    top = 16.dp,
                    bottom = 16.dp + padding.calculateBottomPadding()
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Appearance
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Appearance", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Choose how the app theme looks on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val themeOptions = listOf(
                            BenchmarkSettings.THEME_SYSTEM to "System",
                            BenchmarkSettings.THEME_LIGHT to "Light",
                            BenchmarkSettings.THEME_DARK to "Dark"
                        )
                        themeOptions.forEach { (value, label) ->
                            FilterChip(
                                selected = themeMode == value,
                                onClick = { onThemeModeChange(value) },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            // Scheduled Benchmarks
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Scheduled Benchmarks", fontSize = 18.sp, fontWeight = FontWeight.Bold)

                    SettingsSwitchRow(
                        title = "Enable Scheduled Runs",
                        subtitle = "Runs the full 9-test benchmark opportunistically in flexible windows while respecting battery and idle constraints.",
                        checked = scheduleEnabled,
                        onCheckedChange = { enabled ->
                            scheduleEnabled = enabled
                            BenchmarkSettings.setScheduleEnabled(context, enabled)
                            applyScheduleChange()
                            Toast.makeText(
                                context,
                                if (enabled) "Scheduled benchmarks enabled" else "Scheduled benchmarks disabled",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )

                    HorizontalDivider()

                    Text(
                        text = "Run Frequency",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val intervalOptions = listOf(
                            6 to "Every 6h (4×/day)",
                            8 to "Every 8h (3×/day)",
                            12 to "Every 12h (2×/day)",
                            24 to "Daily (24h)"
                        )
                        intervalOptions.forEach { (hours, label) ->
                            FilterChip(
                                selected = intervalHours == hours,
                                enabled = scheduleEnabled,
                                onClick = {
                                    intervalHours = hours
                                    BenchmarkSettings.setScheduleIntervalHours(context, hours)
                                    flexHours = BenchmarkSettings.getScheduleFlexHours(context)
                                    applyScheduleChange()
                                },
                                label = { Text(label) }
                            )
                        }
                    }

                    Text(
                        text = "Flexible Execution Window",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Android chooses the best moment within each ${flexHours}h window instead of a fixed clock time.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BenchmarkSettings.SUPPORTED_FLEX_HOURS.forEach { hours ->
                            val effectiveEnabled = scheduleEnabled && hours <= intervalHours
                            FilterChip(
                                selected = flexHours == hours,
                                enabled = effectiveEnabled,
                                onClick = {
                                    flexHours = hours
                                    BenchmarkSettings.setScheduleFlexHours(context, hours)
                                    applyScheduleChange()
                                },
                                label = { Text("${hours}h window") }
                            )
                        }
                    }

                    HorizontalDivider()

                    SettingsSwitchRow(
                        title = "Require Device Idle",
                        subtitle = "Avoids background CPU contention and UI lag during active use.",
                        checked = requireDeviceIdle,
                        enabled = scheduleEnabled,
                        onCheckedChange = { checked ->
                            requireDeviceIdle = checked
                            BenchmarkSettings.setScheduleRequireDeviceIdle(context, checked)
                            applyScheduleChange()
                        }
                    )

                    SettingsSwitchRow(
                        title = "Only While Charging",
                        subtitle = "Prevents battery drain and reduces thermal throttling during scheduled runs.",
                        checked = requireCharging,
                        enabled = scheduleEnabled,
                        onCheckedChange = { checked ->
                            requireCharging = checked
                            BenchmarkSettings.setScheduleRequireCharging(context, checked)
                            applyScheduleChange()
                        }
                    )

                    SettingsSwitchRow(
                        title = "Auto-Upload Scheduled Runs",
                        subtitle = "Uploads completed scheduled runs to ${BuildConfig.BENCHMARK_API_BASE_URL.removePrefix("https://")} when online.",
                        checked = uploadEnabled,
                        enabled = scheduleEnabled,
                        onCheckedChange = { checked ->
                            uploadEnabled = checked
                            BenchmarkSettings.setScheduleUploadEnabled(context, checked)
                        }
                    )

                    HorizontalDivider()

                    val formattedLastRun = remember(lastRunMs) {
                        if (lastRunMs > 0L) {
                            SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()).format(Date(lastRunMs))
                        } else {
                            "Not yet run"
                        }
                    }
                    Text(
                        text = "Last Scheduled Run: $formattedLastRun",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    if (lastRunStatus.isNotBlank()) {
                        Text(
                            text = "Status: $lastRunStatus",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // About & Device
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Device & App Info", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Device ID: $clientDeviceId",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Engine Version: v${BenchmarkEngine.ENGINE_VERSION}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Device ID", clientDeviceId))
                                Toast.makeText(context, "Device ID copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Copy Device ID")
                        }
                        OutlinedButton(
                            onClick = { WebLinks.openUrl(context, WebLinks.buildMyRunsUrl(clientDeviceId)) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("My Runs Online")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}
