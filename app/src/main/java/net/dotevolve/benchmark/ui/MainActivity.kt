package net.dotevolve.benchmark.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import net.dotevolve.benchmark.BuildConfig
import net.dotevolve.benchmark.R
import net.dotevolve.benchmark.ads.GoogleMobileAdsConsentManager
import net.dotevolve.benchmark.core.BenchmarkEngine
import net.dotevolve.benchmark.core.DeviceEnvironment
import net.dotevolve.benchmark.core.PerformanceMetrics
import net.dotevolve.benchmark.settings.BenchmarkSettings
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ln
import kotlin.math.pow

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
    }

    private lateinit var testDeviceHashedId: String

    private val backgroundExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val isMobileAdsInitializeCalled = AtomicBoolean(false)
    private var mInterstitialAd: InterstitialAd? = null

    private lateinit var googleMobileAdsConsentManager: GoogleMobileAdsConsentManager
    private lateinit var benchmarkEngine: BenchmarkEngine
    private var currentMetrics by mutableStateOf<PerformanceMetrics?>(null)
    private var isBenchmarkRunning by mutableStateOf(false)
    private var benchmarkProgressText by mutableStateOf("Ready to benchmark")
    private var benchmarkScoreText by mutableStateOf("-")
    private var showDialog by mutableStateOf(false)
    private var lastRunWebId by mutableStateOf<String?>(null)
    private var isUploadingRun by mutableStateOf(false)
    private var showWebResultsPrompt by mutableStateOf(false)
    private var isDarkMode by mutableStateOf(false)
    private val completedTestsLog = mutableListOf<String>()

    private var bannerAdUnitId: String = ""
    private var interstitialAdUnitId: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        testDeviceHashedId = resources.getString(R.string.test_device_hashed_id)
        bannerAdUnitId = getString(R.string.admob_banner_ad_unit_id)
        interstitialAdUnitId = getString(R.string.admob_interstitial_ad_unit_id)

        isDarkMode = BenchmarkSettings.isDarkThemeEffective(this)

        benchmarkEngine = BenchmarkEngine(this)
        setupBenchmarkCallbacks()

        setupAds()

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Starting AdInspector...")
            MobileAds.openAdInspector(this) { }
        }

        setContent {
            BenchmarkTheme(darkTheme = isDarkMode) {
                MainScreen(
                    progressText = benchmarkProgressText,
                    scoreText = benchmarkScoreText,
                    isRunning = isBenchmarkRunning,
                    hasWebRun = lastRunWebId != null,
                    onStartClick = { runEnhancedBenchmark() },
                    onViewOnWebClick = {
                        lastRunWebId?.let { runId ->
                            WebLinks.openUrl(this, WebLinks.buildRunUrl(runId))
                        }
                    },
                    onShareClick = {
                        if (currentMetrics != null) {
                            showDialog = true
                        } else {
                            Toast.makeText(this, "Run benchmark first", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onHistoryClick = {
                        startActivity(Intent(this, HistoryActivity::class.java))
                    },
                    onSettingsClick = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    },
                    bannerAdUnitId = bannerAdUnitId
                )

                if (showWebResultsPrompt && currentMetrics != null && lastRunWebId != null) {
                    val metrics = currentMetrics!!
                    val runId = lastRunWebId!!
                    val syncNote = when {
                        isUploadingRun -> "Uploading run to ${BuildConfig.BENCHMARK_API_BASE_URL.removePrefix("https://")}..."
                        metrics.remoteId != null -> "Your run is synced and ready to view online."
                        metrics.isSavedLocally -> "Saved locally. It will sync automatically once online."
                        else -> "Could not save locally or upload. Check device storage and network."
                    }
                    AlertDialog(
                        onDismissRequest = { showWebResultsPrompt = false },
                        title = { Text("Benchmark Complete") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Overall Score: ${metrics.overallScore}/100 (${getPerformanceCategory(metrics.overallScore)})",
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text("Would you like to check your full breakdown and global comparison on the website?")
                                Text(
                                    text = syncNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showWebResultsPrompt = false
                                    WebLinks.openUrl(this@MainActivity, WebLinks.buildRunUrl(runId))
                                }
                            ) {
                                Text("Check on Website")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showWebResultsPrompt = false }) {
                                Text("Later")
                            }
                        }
                    )
                }

                if (showDialog && currentMetrics != null) {
                    MetricsDialog(
                        metrics = currentMetrics!!,
                        onDismiss = { showDialog = false },
                        onExport = {
                            exportResults()
                            showDialog = false
                        },
                        onShare = {
                            shareResults()
                            showDialog = false
                        },
                        onViewOnWeb = lastRunWebId?.let { runId ->
                            {
                                showDialog = false
                                WebLinks.openUrl(this@MainActivity, WebLinks.buildRunUrl(runId))
                            }
                        }
                    )
                }
            }
        }
    }

    private fun setupBenchmarkCallbacks() {
        benchmarkEngine.setProgressCallback(object : BenchmarkEngine.BenchmarkProgressCallback {
            override fun onProgressUpdate(progress: Int, currentTest: String) {
                runOnUiThread {
                    val logText = if (completedTestsLog.isEmpty()) "" else "\n" + completedTestsLog.joinToString("\n")
                    benchmarkProgressText = "Running $currentTest...\nProgress: $progress%$logText"
                }
            }

            override fun onTestComplete(testName: String, duration: Long) {
                runOnUiThread {
                    completedTestsLog.add("✓ $testName completed in ${formatNanoTime(duration)}")
                }
            }

            override fun onBenchmarkComplete(metrics: PerformanceMetrics) {
                val allowCloudUpload = DeviceEnvironment.shouldAllowCloudUpload()
                val runId = metrics.ensureClientRunId()
                runOnUiThread {
                    isBenchmarkRunning = false
                    currentMetrics = metrics
                    benchmarkProgressText = metrics.formattedResults
                    benchmarkScoreText = metrics.overallScore.toString()
                    lastRunWebId = if (allowCloudUpload) runId else null
                    isUploadingRun = allowCloudUpload
                    showWebResultsPrompt = allowCloudUpload
                    showInterstitial()
                    backgroundExecutor.execute {
                        metrics.saveToHistory(this@MainActivity, allowCloudUpload)
                        val resolvedId = if (allowCloudUpload) (metrics.webRunId ?: runId) else null
                        runOnUiThread {
                            if (currentMetrics === metrics) {
                                lastRunWebId = resolvedId
                                isUploadingRun = false
                            }
                        }
                    }
                }
            }
        })
    }

    private fun runEnhancedBenchmark() {
        isBenchmarkRunning = true
        lastRunWebId = null
        isUploadingRun = false
        showWebResultsPrompt = false
        completedTestsLog.clear()
        benchmarkProgressText = """
            🚀 Starting Enhanced Performance Benchmark...
            
            This will test:
            • SHA-512 Hash Performance
            • MD5 Hash Performance
            • AES Encryption Performance
            • Matrix Multiplication
            • Sorting Algorithms
            • Data Compression
            • Memory Bandwidth
            • Multi-threaded Performance
            • System Overhead Analysis
            
            Please wait...
        """.trimIndent()
        benchmarkScoreText = "..."
        backgroundExecutor.execute { benchmarkEngine.runComprehensiveBenchmark() }
    }

    private fun setupAds() {
        googleMobileAdsConsentManager = GoogleMobileAdsConsentManager.getInstance(applicationContext)
        googleMobileAdsConsentManager.gatherConsent(this) { consentError ->
            if (consentError != null) {
                Log.w(TAG, "${consentError.errorCode}: ${consentError.message}")
            }
            if (googleMobileAdsConsentManager.canRequestAds()) {
                initializeMobileAdsSdk()
            }
        }
        if (googleMobileAdsConsentManager.canRequestAds()) {
            initializeMobileAdsSdk()
        }
    }

    private fun initializeMobileAdsSdk() {
        if (isMobileAdsInitializeCalled.getAndSet(true)) return
        MobileAds.setRequestConfiguration(
            RequestConfiguration.Builder()
                .setTestDeviceIds(listOf(testDeviceHashedId))
                .build()
        )
        backgroundExecutor.execute {
            MobileAds.initialize(this) {
                Log.d(TAG, "Google Mobile Ads SDK Initialized.")
            }
        }
        requestNewInterstitial()
    }

    private fun requestNewInterstitial() {
        if (mInterstitialAd != null) return
        InterstitialAd.load(
            this,
            interstitialAdUnitId,
            AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(interstitialAd: InterstitialAd) {
                    mInterstitialAd = interstitialAd
                    interstitialAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                        override fun onAdDismissedFullScreenContent() { mInterstitialAd = null }
                        override fun onAdFailedToShowFullScreenContent(error: AdError) { mInterstitialAd = null }
                    }
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    mInterstitialAd = null
                }
            }
        )
    }

    private fun showInterstitial() {
        if (mInterstitialAd != null) {
            mInterstitialAd?.show(this)
        } else if (googleMobileAdsConsentManager.canRequestAds()) {
            requestNewInterstitial()
        }
    }

    override fun onResume() {
        super.onResume()
        isDarkMode = BenchmarkSettings.isDarkThemeEffective(this)
    }

    private fun formatNanoTime(nanoTime: Long): String {
        return if (nanoTime < 1_000) {
            "$nanoTime ns"
        } else if (nanoTime < 1_000_000) {
            String.format(java.util.Locale.US, "%.2f μs", nanoTime / 1_000.0)
        } else if (nanoTime < 1_000_000_000) {
            String.format(java.util.Locale.US, "%.2f ms", nanoTime / 1_000_000.0)
        } else {
            String.format(java.util.Locale.US, "%.2f s", nanoTime / 1_000_000_000.0)
        }
    }

    private fun exportResults() {
        val metrics = currentMetrics ?: return
        val text = generateExportText(metrics)
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Benchmark Results", text))

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, "CPU Benchmark Results - ${metrics.deviceModel}")
        }
        startActivity(Intent.createChooser(intent, "Share Benchmark Results"))
        Toast.makeText(this, "Results copied", Toast.LENGTH_LONG).show()
    }

    private fun shareResults() {
        val metrics = currentMetrics ?: return
        val text = generateShareText(metrics)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, "My CPU Benchmark Results - ${metrics.overallScore}/100")
        }
        startActivity(Intent.createChooser(intent, "Share Benchmark Results"))
    }

    private fun generateExportText(metrics: PerformanceMetrics): String {
        return """
            === CPU BENCHMARK RESULTS ===
            Generated: ${java.util.Date()}
            
            DEVICE INFORMATION
            Model: ${metrics.deviceModel}
            CPU Cores: ${metrics.cpuCores}
            Max Memory: ${formatBytes(metrics.totalMemory)}
            
            PERFORMANCE SCORES
            Overall Score: ${metrics.overallScore}/100
            Crypto Performance: ${metrics.cryptoScore}/100
            Efficiency: ${metrics.efficiencyScore}/100
            Stability: ${metrics.stabilityScore}/100
            
            DETAILED TIMING
            ${metrics.detailedTimingInfo}
            PERFORMANCE ANALYSIS
            Category: ${getPerformanceCategory(metrics.overallScore)}
            Algorithm Comparison: SHA-512 vs MD5 efficiency analysis
            System Utilization: CPU and memory efficiency metrics
            
            Generated by CPU Benchmark App
        """.trimIndent()
    }

    private fun generateShareText(metrics: PerformanceMetrics): String {
        return """
            🚀 CPU Benchmark Results!
            
            📱 Device: ${metrics.deviceModel}
            🎯 Overall Score: ${metrics.overallScore}/100 (${getPerformanceCategory(metrics.overallScore)})
            🔐 Crypto Performance: ${metrics.cryptoScore}/100
            ⚡ Efficiency: ${metrics.efficiencyScore}/100
            🎯 Stability: ${metrics.stabilityScore}/100
            
            Tested with CPU Benchmark App!
        """.trimIndent()
    }

    private fun getPerformanceCategory(score: Int): String {
        return when {
            score >= 90 -> "EXCELLENT"
            score >= 70 -> "GOOD"
            score >= 50 -> "AVERAGE"
            score >= 30 -> "BELOW_AVERAGE"
            else -> "POOR"
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt()
        val pre = "KMGTPE"[exp - 1]
        return String.format(java.util.Locale.US, "%.1f %sB", bytes / 1024.0.pow(exp.toDouble()), pre)
    }

    override fun onDestroy() {
        backgroundExecutor.shutdown()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    progressText: String,
    scoreText: String,
    isRunning: Boolean,
    hasWebRun: Boolean,
    onStartClick: () -> Unit,
    onViewOnWebClick: () -> Unit,
    onShareClick: () -> Unit,
    onHistoryClick: () -> Unit,
    onSettingsClick: () -> Unit,
    bannerAdUnitId: String
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("CPU Benchmark") },
                actions = {
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                    var expanded by remember { mutableStateOf(false) }
                    IconButton(onClick = { expanded = true }) {
                        Text("⋮")
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text("History") }, onClick = { expanded = false; onHistoryClick() })
                        DropdownMenuItem(text = { Text("Settings") }, onClick = { expanded = false; onSettingsClick() })
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onShareClick) {
                Text("📈")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = "CPU Performance Test", style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onStartClick, enabled = !isRunning) {
                    Text(if (isRunning) "Running..." else "Begin Test")
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Score: $scoreText",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (!isRunning && hasWebRun) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(onClick = onViewOnWebClick) {
                        Text("Check Results on Website")
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Text(
                        text = progressText,
                        modifier = Modifier.padding(16.dp),
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            }

            // Ad Banner
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(),
                contentAlignment = Alignment.Center
            ) {
                if (bannerAdUnitId.isNotEmpty()) {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight(),
                        factory = { context ->
                            AdView(context).apply {
                                setAdUnitId(bannerAdUnitId)
                                val displayMetrics = context.resources.displayMetrics
                                val adWidth = (displayMetrics.widthPixels / displayMetrics.density).toInt()
                                setAdSize(AdSize.getLargeAnchoredAdaptiveBannerAdSize(context, adWidth))
                                loadAd(AdRequest.Builder().build())
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun MetricsDialog(
    metrics: PerformanceMetrics,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onViewOnWeb: (() -> Unit)? = null
) {
    PredictiveBackHandler { progress ->
        try {
            progress.collect { }
            onDismiss()
        } catch (_: CancellationException) {
            // Back gesture was cancelled
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(16.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Text(
                    text = "📊 Detailed Performance Metrics",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 16.dp).align(Alignment.CenterHorizontally)
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    ElevatedCard(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("📈 Performance Visualization", fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(200.dp)) {
                                PerformanceVisualizer(metrics = metrics)
                            }
                        }
                    }

                    ElevatedCard(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("🎯 Performance Scores", fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Overall Score: ${metrics.overallScore}")
                            Text("Crypto Performance: ${metrics.cryptoScore}")
                            Text("Efficiency: ${metrics.efficiencyScore}")
                            Text("Stability: ${metrics.stabilityScore}")
                        }
                    }

                    ElevatedCard(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("📱 System Information", fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Device: ${metrics.deviceModel}")
                            Text("CPU Cores: ${metrics.cpuCores}")
                        }
                    }

                    ElevatedCard(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("⏱️ Timing Results", fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(metrics.detailedTimingInfo, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp)
                        }
                    }
                }

                if (onViewOnWeb != null) {
                    Button(
                        onClick = onViewOnWeb,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    ) {
                        Text("View Results on Website")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(onClick = onExport, modifier = Modifier.weight(1f)) {
                        Text("Export")
                    }
                    Button(onClick = onShare, modifier = Modifier.weight(1f)) {
                        Text("Share")
                    }
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("Close")
                    }
                }
            }
        }
    }
}