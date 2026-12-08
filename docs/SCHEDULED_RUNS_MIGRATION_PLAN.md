# Scheduled Runs Migration, Legacy Cleanup & Settings Plan (Android)

**Repository:** `DotEvolve/Benchmark` (`net.dotevolve.benchmark`)  
**Companion Web Plan:** [`docs/WEB_BENCHMARK_SCHEDULED_RUNS_PLAN.md`](WEB_BENCHMARK_SCHEDULED_RUNS_PLAN.md) (`https://benchmark.dotevolve.net`)  
**Goal:** Eliminate legacy partial runs and legacy code paths completely, standardize on a single full 9-test `v2.0.0` benchmark across both manual and scheduled runs, enable opportunistic scheduled runs by default (with a dedicated Settings screen), validate all parameters before upload, and upload scheduled runs to `benchmark.dotevolve.net`.

---

## 1. Confirmed Decisions & Product Behavior

1. **Single Benchmark Suite (`v2.0.0`), Two Run Sources (`"full"` vs `"scheduled"`):**
   - Both manual and scheduled runs execute [`BenchmarkEngine.runComprehensiveBenchmark()`](../app/src/main/java/net/dotevolve/benchmark/core/BenchmarkEngine.java) (all 9 tests).
   - Manual foreground runs send `runType = "full"` (or `"manual"` if unified with web — see companion web plan).
   - Background scheduled runs send `runType = "scheduled"` and are uploaded via `saveToHistory()` + `SyncBenchmarksWorker`.
2. **Full Legacy Cleanup:**
   - Remove `BenchmarkEngine.runLegacyBenchmark()` completely.
   - Remove `"legacy"` run-type classification, fallback `50`/`75` scoring defaults for missing tests, and legacy-specific branching in `PerformanceMetrics`, `PerformanceDatabaseHelper`, and `BenchmarkEngineTest`.
   - Keep `sha1TotalTime` (SHA-512), `md5TotalTime`, and `rsaTotalTime = 0` JSON/DB field names unchanged to preserve API/SQLite compatibility.
3. **Delete Existing Local Legacy Rows (`v5 -> v6`):**
   - Delete historical `'legacy'` / partial rows from SQLite `benchmarks` table during `onUpgrade(5 -> 6)` and recompute `device_info` and `performance_trends` from remaining complete runs.
4. **Opportunistic Flex-Window Scheduling (Enabled by Default):**
   - Enabled by default (`schedule_enabled = true` when key is absent in `settings` SharedPreferences), configurable in a new dedicated **Settings** screen.
   - Configurable cadence (e.g., **Every 6 hours (4×/day)**, **Every 8 hours (3×/day)**, **Every 12 hours (2×/day)**, **Daily (1×/day)**), using WorkManager's flex window (e.g., 6-hour repeat with 6-hour flex window, or 8-hour repeat with 6-hour flex window) instead of a fixed alarm time.
   - Constraints: `setRequiresDeviceIdle(true)`, `setRequiresBatteryNotLow(true)`, and optional user-configurable `setRequiresCharging(true)` (see Section 5 recommendations).
5. **Strict Pre-Upload Validation:**
   - Reject / skip remote upload if any required parameter or any of the 9 active test timings is missing or `<= 0`.

---

## 2. Dedicated Settings Screen (`SettingsActivity`)

Move settings out of the overflow `DropdownMenu` actions in `MainActivity` into a dedicated Material 3 Compose `SettingsActivity` (reachable from `MainActivity`'s top app bar gear icon / menu):

### Proposed Settings Preferences (`SharedPreferences("settings", MODE_PRIVATE)`)
| Key | Type | Default | UI Control |
| :--- | :--- | :--- | :--- |
| `dark_mode` | `Boolean` (or system/light/dark enum) | System default | **Theme / Dark Mode** switch (or System / Light / Dark selector) |
| `schedule_enabled` | `Boolean` | `true` | **Scheduled Benchmarks** master switch (with clear subtitle disclosing automatic background runs & upload) |
| `schedule_interval_hours` | `Int` | `6` (or `8`) | **Run Frequency** selector: `Every 6 hours (4×/day)`, `Every 8 hours (3×/day)`, `Every 12 hours (2×/day)`, `Daily (24h)` |
| `schedule_flex_hours` | `Int` | `6` | **Execution Window** (e.g., `6 hours` flex window — opportunistic inside each interval) |
| `schedule_require_charging` | `Boolean` | `true` *(recommended default)* | **Only While Charging** toggle |
| `schedule_upload_enabled` | `Boolean` | `true` | **Auto-Upload Scheduled Runs** toggle *(gives users control over background data/telemetry)* |
| *(Read-only info)* | — | — | **Device ID** (`DeviceIdentityProvider.getOrCreateClientDeviceId()`), last scheduled run status/timestamp, and **Engine Version (`v2.0.0`)** |

### UI Sync Detail
- Update `MainActivity.onResume()`, `HistoryActivity.onResume()`, and `ResultDetailActivity.onResume()` to re-read `dark_mode` (or observe a shared state holder) so returning from `SettingsActivity` updates the theme immediately without recreating the back stack manually.
- Register `SettingsActivity` in `AndroidManifest.xml` (`exported="false"`, `parentActivityName=".ui.MainActivity"`).

---

## 3. WorkManager Scheduling & Upload Architecture

### 3.1 `BenchmarkApplication.kt` Startup Registration
- In `BenchmarkApplication.onCreate()`, call `ScheduledBenchmarkWorker.syncScheduleFromPreferences(this)`:
  - If `schedule_enabled` is `true` (default when unset), enqueue/update unique periodic work (`ExistingPeriodicWorkPolicy.UPDATE` or `KEEP` when config version hasn't changed, and `UPDATE` when the user edits Settings or on app version upgrade).
  - Note: Do **not** blindly call `ExistingPeriodicWorkPolicy.UPDATE` on *every* cold start if nothing changed, as WorkManager resets the initial delay/flex timer on `UPDATE`. Only call `UPDATE` when settings change or a stored `schedule_config_version` integer is bumped.

### 3.2 `ScheduledBenchmarkWorker.java`
- Build `PeriodicWorkRequest`:
  ```java
  Constraints constraints = new Constraints.Builder()
          .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
          .setRequiresDeviceIdle(true)
          .setRequiresBatteryNotLow(true)
          .setRequiresCharging(requireCharging)
          .build();

  PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
          ScheduledBenchmarkWorker.class,
          intervalHours, TimeUnit.HOURS,
          Math.min(flexHours, intervalHours), TimeUnit.HOURS)
          .setConstraints(constraints)
          .build();
  ```
- In `doWork()`:
  1. Check `prefs.getBoolean("schedule_enabled", true)` as a safety guard; if disabled, return `Result.success()`.
  2. Run `engine.runComprehensiveBenchmark("scheduled")` (sets `runType = "scheduled"`).
  3. Validate completeness before saving/uploading; call `metrics.saveToHistory(getApplicationContext())`.
  4. If auto-upload is enabled (`schedule_upload_enabled == true`), `saveToHistory()` attempts direct upload if network is available, and otherwise enqueues `SyncBenchmarksWorker` (`NetworkType.CONNECTED` + exponential backoff).
  5. Record `last_scheduled_run_ms` in SharedPreferences for display in `SettingsActivity`.

### 3.3 Strict Pre-Upload Validation (`PerformanceMetrics` & `BenchmarkApiClient`)
Before uploading (in both `PerformanceMetrics.saveToHistory()` and `SyncBenchmarksWorker` / `BenchmarkApiClient.buildPayload()`):
- Require all mandatory metadata to be non-null/non-blank (`clientRunId`, `runType`, `deviceModel`, `androidVersion`, `architecture`, `benchmarkVersion`, `cpuCores > 0`, `totalMemory > 0`).
- Require all 9 active benchmark timings to be `> 0`:
  - `sha1TotalTime`, `md5TotalTime`, `aesTotalTime`, `loopOverheadTime`, `matrixMultiplicationTime`, `sortingTime`, `compressionTime`, `memoryBandwidthTime`, `multiThreadedTime`.
- Require all 7 scores to be in `[0, 100]`.
- If any required parameter is missing/invalid:
  - Do **not** upload to the API; log an error (and mark `synced = -1` if already in DB) so invalid/incomplete payloads never reach `benchmark.dotevolve.net`.

### 3.4 Background App Check Resilience
- Currently, `BenchmarkApiClient.executeUpload()` marks HTTP `401` / `403` as `PERMANENT_ERROR` (`synced = -1`), and `attachAppCheckToken()` uses `getAppCheckToken(false)` with a 3s timeout.
- **Fix:**
  - If `attachAppCheckToken()` fails or times out (e.g., offline or transient Play Services error in Doze), or if HTTP `401` is returned on a `getAppCheckToken(false)` cached token, retry once with `getAppCheckToken(true)` or treat token-acquisition failures as `TRANSIENT_ERROR` so `SyncBenchmarksWorker` retries instead of permanently dropping a valid scheduled run.

---

## 4. SQLite Migration (`PerformanceDatabaseHelper.java` `v5 -> v6`) & Code Cleanup

### 4.1 Database Migration (`DATABASE_VERSION = 6`)
In `onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion)` when `oldVersion < 6`:
1. Delete legacy/incomplete rows:
   ```sql
   DELETE FROM benchmarks
   WHERE run_type = 'legacy'
      OR sha1_time <= 0 OR md5_time <= 0 OR aes_time <= 0
      OR loop_time <= 0 OR matrix_time <= 0 OR sort_time <= 0
      OR compression_time <= 0 OR memory_bandwidth_time <= 0
      OR multi_thread_time <= 0;
   ```
2. Rebuild `device_info` and `performance_trends` from the remaining valid `benchmarks` rows (since deleting legacy rows otherwise leaves stale `total_benchmarks`, `best_score`, `worst_score`, and trend averages).
3. Update `getPendingSyncRuns(int limit)`:
   - Select `WHERE synced = 0 AND run_type IN ('full', 'scheduled')` (or all `synced = 0` rows once invalid/legacy rows are deleted and prevented on insert).

### 4.2 Legacy Code Cleanup
- **`BenchmarkEngine.java`**:
  - Remove `runLegacyBenchmark()`.
  - Parameterize or overload `runComprehensiveBenchmark(String runType)` (default `"full"`).
- **`PerformanceMetrics.java`**:
  - Remove `"legacy"` fallback score assumptions (`50` / `75`) — return `0` if a required test timing is missing, and add `hasAllRequiredTimings()` / `isValidForUpload()`.
  - Clean up `"SHA-1"` copy in `MainActivity.generateExportText()` (`"SHA-512 vs MD5"`).
- **`ResultDetailActivity.kt`**:
  - Show `"View on Web"` only when `result.synced == 1` or `!result.remoteId.isNullOrBlank()`, and display `Run Type` (`Manual` vs `Scheduled`) in the detail summary.
- **`BenchmarkEngineTest.java` & Unit Tests**:
  - Replace `runLegacyBenchmark_resetsPreviousFullRunState()` with `runComprehensiveBenchmark_resetsPreviousRunState()`.
  - Add unit tests for `isValidForUpload()` (rejects missing/zero timings or blank metadata), `BenchmarkApiClient` validation with `"scheduled"`, and DB `v5 -> v6` cleanup/recalculation.

---

## 5. Engineering Thoughts & Recommendations

1. **Default-On 3–4×/day Background Benchmarks — Battery, Thermal & Play Policy Risks:**
   - Running a heavy CPU/memory benchmark **3–4 times daily by default** (especially off-charger) can show noticeable battery drain in Android's *Battery Usage* screen and trigger Android Vitals *Excessive Background CPU / Wakeup* alerts or user uninstalls.
   - **Strongly recommended defaults:**
     - Keep **Scheduled Benchmarks ON by default**, AND default **`Only While Charging = true`** alongside `requiresDeviceIdle = true` + `requiresBatteryNotLow = true`. That guarantees 0% battery-drain complaints and clean, unthrottled benchmark scores while still collecting ~1–4 runs/day whenever the phone is plugged in and idle (e.g., overnight + desk charging).
     - Alternatively, if off-charger runs are desired, default to **Daily (24h, 6h window)** and let power users pick **Every 6h (4×/day)** in Settings.
2. **`PeriodicWorkRequest` Flex Window Behavior:**
   - In Android WorkManager, `PeriodicWorkRequest.Builder(Worker, 6, HOURS, 6, HOURS)` gives WorkManager the full 6-hour window to pick an idle/charging moment.
   - Remember that `ExistingPeriodicWorkPolicy.UPDATE` resets the current period's schedule timer, so only re-enqueue when Settings actually change or on a one-time migration flag (`schedule_config_version`), not on every app launch.
3. **Foreground / Active-Use Guard:**
   - Even with `requiresDeviceIdle(true)`, OEM implementations vary. You can check `PowerManager.isInteractive` or thermal headroom (`PowerManager.getThermalHeadroom` on API 30+) if you want extra protection against skewed scores, though `requiresDeviceIdle` + `requiresCharging` handles most cases cleanly.
4. **Disclosure & Privacy:**
   - Because scheduled runs are enabled by default and auto-upload device specs + scores + `clientDeviceId`, clearly explain this in `SettingsActivity` ("Runs automatically when your device is idle and uploads results to benchmark.dotevolve.net") and ensure Play Store Data Safety / Privacy Policy covers background telemetry.
5. **Cross-Repo Rollout Order:**
   - **Deploy `benchmark.dotevolve.net` backend changes FIRST** (see [`WEB_BENCHMARK_SCHEDULED_RUNS_PLAN.md`](WEB_BENCHMARK_SCHEDULED_RUNS_PLAN.md)) before shipping the Android update, so incoming `"scheduled"` payloads from Android never hit `400 Bad Request` (`synced = -1` permanent failure).
