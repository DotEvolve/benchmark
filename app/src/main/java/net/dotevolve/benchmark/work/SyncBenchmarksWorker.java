package net.dotevolve.benchmark.work;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import net.dotevolve.benchmark.core.DeviceEnvironment;
import net.dotevolve.benchmark.core.DeviceIdentityProvider;
import net.dotevolve.benchmark.data.db.PerformanceDatabaseHelper;
import net.dotevolve.benchmark.data.model.BenchmarkResult;
import net.dotevolve.benchmark.data.remote.BenchmarkApiClient;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * WorkManager worker for retrying pending benchmark uploads to Cloudflare API.
 */
public class SyncBenchmarksWorker extends Worker {

    public static final String UNIQUE_WORK_NAME = "sync_benchmarks_work";
    private static final String TAG = "SyncBenchmarksWorker";

    @VisibleForTesting
    static final int BATCH_SIZE = 10;

    @VisibleForTesting
    static final int MAX_401_RETRY_ATTEMPT = 2;

    @VisibleForTesting
    static final int MAX_TRANSIENT_RETRY_ATTEMPTS = 5;

    @VisibleForTesting
    static final int MAX_TRANSIENT_ERRORS_PER_RUN = 20;

    @VisibleForTesting
    static final int MAX_AUTH_ERRORS_PER_RUN = 5;

    @VisibleForTesting
    static final long BACKOFF_DELAY_MINUTES = 2L;

    @VisibleForTesting
    static final long BASE_AUTH_COOLDOWN_MS = TimeUnit.HOURS.toMillis(6);

    @VisibleForTesting
    static final long MAX_AUTH_COOLDOWN_MS = TimeUnit.HOURS.toMillis(24);

    @VisibleForTesting
    enum SyncOutcome {
        SUCCESS,
        RETRY,
        FAILURE
    }

    @VisibleForTesting
    interface SyncStore {
        List<BenchmarkResult> getPendingSyncRunsBefore(int limit, long beforeTimestamp, long beforeId);
        void updateClientRunId(long localId, String clientRunId);
        void markRunSynced(long localId, String remoteId);
        void markRunPermanentFailure(long localId);
        int incrementAuthFailureCount(long localId);
        void deferAuthRetry(long localId, long retryAfterTimestampMs);
        void clearAuthRetryBackoff();
    }

    @VisibleForTesting
    interface SyncUploader {
        BenchmarkApiClient.ApiResult upload(BenchmarkResult result);
    }

    @VisibleForTesting
    interface ResultEnricher {
        void enrich(BenchmarkResult result, SyncStore store);
    }

    @VisibleForTesting
    interface StopSignal {
        boolean isStopped();
    }

    public SyncBenchmarksWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        if (!DeviceEnvironment.shouldAllowCloudUpload()) {
            logDebug("Skipping benchmark cloud sync on emulator in release build.");
            return Result.success();
        }
        Context context = getApplicationContext();
        PerformanceDatabaseHelper dbHelper = PerformanceDatabaseHelper.getInstance(context);
        BenchmarkApiClient client = new BenchmarkApiClient();

        SyncStore store = new SyncStore() {
            @Override
            public List<BenchmarkResult> getPendingSyncRunsBefore(int limit, long beforeTimestamp, long beforeId) {
                return dbHelper.getPendingSyncRunsBefore(limit, beforeTimestamp, beforeId);
            }

            @Override
            public void updateClientRunId(long localId, String clientRunId) {
                dbHelper.updateClientRunId(localId, clientRunId);
            }

            @Override
            public void markRunSynced(long localId, String remoteId) {
                dbHelper.markRunSynced(localId, remoteId);
            }

            @Override
            public void markRunPermanentFailure(long localId) {
                dbHelper.markRunPermanentFailure(localId);
            }

            @Override
            public int incrementAuthFailureCount(long localId) {
                return dbHelper.incrementAuthFailureCount(localId);
            }

            @Override
            public void deferAuthRetry(long localId, long retryAfterTimestampMs) {
                dbHelper.deferAuthRetry(localId, retryAfterTimestampMs);
            }

            @Override
            public void clearAuthRetryBackoff() {
                dbHelper.clearAuthRetryBackoff();
            }
        };

        ResultEnricher enricher = (result, syncStore) -> {
            if (result.getClientRunId() == null || result.getClientRunId().trim().isEmpty()) {
                String generatedId = java.util.UUID.randomUUID().toString();
                result.setClientRunId(generatedId);
                syncStore.updateClientRunId(result.getId(), generatedId);
            }
            if (result.getDeviceManufacturer() == null || result.getDeviceManufacturer().trim().isEmpty()) {
                result.setDeviceManufacturer(Build.MANUFACTURER);
            }
            if (result.getDeviceBrand() == null || result.getDeviceBrand().trim().isEmpty()) {
                result.setDeviceBrand(Build.BRAND);
            }
            if (result.getClientDeviceId() == null || result.getClientDeviceId().trim().isEmpty()) {
                result.setClientDeviceId(DeviceIdentityProvider.getOrCreateClientDeviceId(context));
            }
        };

        SyncOutcome outcome = processPendingRuns(
                store,
                client::uploadBenchmark,
                enricher,
                getRunAttemptCount(),
                this::isStopped
        );
        return switch (outcome) {
            case RETRY -> Result.retry();
            case FAILURE -> Result.failure();
            case SUCCESS -> Result.success();
        };
    }

    @VisibleForTesting
    static SyncOutcome processPendingRuns(
            @NonNull SyncStore store,
            @NonNull SyncUploader uploader,
            @Nullable ResultEnricher enricher,
            int attemptCount,
            @Nullable StopSignal stopSignal
    ) {
        return processPendingRuns(store, uploader, enricher, attemptCount, stopSignal, System.currentTimeMillis());
    }

    @VisibleForTesting
    static SyncOutcome processPendingRuns(
            @NonNull SyncStore store,
            @NonNull SyncUploader uploader,
            @Nullable ResultEnricher enricher,
            int attemptCount,
            @Nullable StopSignal stopSignal,
            long nowMs
    ) {
        long cursorTimestamp = -1L;
        long cursorId = -1L;
        boolean hasTransientError = false;
        boolean anySucceeded = false;
        int transientErrorCount = 0;
        int authErrorCount = 0;
        boolean pausedOnErrorCap = false;
        boolean stoppedEarly = false;
        int totalProcessed = 0;

        while (true) {
            if (stopSignal != null && stopSignal.isStopped()) {
                stoppedEarly = true;
                break;
            }

            List<BenchmarkResult> batch = store.getPendingSyncRunsBefore(BATCH_SIZE, cursorTimestamp, cursorId);
            if (batch == null || batch.isEmpty()) {
                if (totalProcessed == 0) {
                    logDebug("No pending benchmark runs to sync.");
                }
                break;
            }

            logDebug("Attempting to sync batch of " + batch.size() +
                    " pending benchmark runs (attempt=" + attemptCount + ", totalSoFar=" + totalProcessed + ").");

            for (BenchmarkResult result : batch) {
                if (stopSignal != null && stopSignal.isStopped()) {
                    stoppedEarly = true;
                    break;
                }
                totalProcessed++;
                if (enricher != null) {
                    enricher.enrich(result, store);
                }
                if (!BenchmarkApiClient.isValidResultForUpload(result)) {
                    store.markRunPermanentFailure(result.getId());
                    logError("Skipping invalid/incomplete run " + result.getId() + " and marking permanent failure", null);
                    continue;
                }
                BenchmarkApiClient.ApiResult apiResult = uploader.upload(result);
                if (apiResult.status == BenchmarkApiClient.ApiResultStatus.SUCCESS) {
                    store.markRunSynced(result.getId(), apiResult.remoteId);
                    anySucceeded = true;
                    logDebug("Successfully synced run " + result.getId() + " (remoteId=" + apiResult.remoteId + ")");
                } else if (apiResult.status == BenchmarkApiClient.ApiResultStatus.PERMANENT_ERROR) {
                    store.markRunPermanentFailure(result.getId());
                    logError("Permanent failure syncing run " + result.getId() + ": " + apiResult.errorMessage, null);
                } else if (apiResult.httpStatusCode == 401) {
                    int rowAuthFailures = store.incrementAuthFailureCount(result.getId());
                    result.setAuthFailureCount(rowAuthFailures);
                    authErrorCount++;
                    if (shouldDeferAuthError(apiResult.httpStatusCode, rowAuthFailures)) {
                        long cooldownMs = computeAuthCooldownMs(rowAuthFailures);
                        long retryAfterMs = nowMs + cooldownMs;
                        store.deferAuthRetry(result.getId(), retryAfterMs);
                        result.setAuthRetryAfter(retryAfterMs);
                        logWarn("Deferring run " + result.getId() + " after " + rowAuthFailures +
                                " HTTP 401 auth failures; cooldownMs=" + cooldownMs);
                    } else {
                        hasTransientError = true;
                        transientErrorCount++;
                        logWarn("Transient 401 App Check failure syncing run " + result.getId() +
                                " (rowAuthAttempt=" + rowAuthFailures + "): " + apiResult.errorMessage);
                    }
                    if (authErrorCount >= MAX_AUTH_ERRORS_PER_RUN
                            || transientErrorCount >= MAX_TRANSIENT_ERRORS_PER_RUN) {
                        pausedOnErrorCap = true;
                        logWarn("Reached per-run error cap (authErrors=" + authErrorCount +
                                ", transientErrors=" + transientErrorCount + "); pausing batch drain.");
                        break;
                    }
                } else {
                    hasTransientError = true;
                    transientErrorCount++;
                    logWarn("Transient failure syncing run " + result.getId() + ": " + apiResult.errorMessage);
                    if (transientErrorCount >= MAX_TRANSIENT_ERRORS_PER_RUN) {
                        pausedOnErrorCap = true;
                        logWarn("Reached per-run transient error cap (" + MAX_TRANSIENT_ERRORS_PER_RUN + "); pausing batch drain.");
                        break;
                    }
                }
            }

            if (stoppedEarly || pausedOnErrorCap) {
                break;
            }
            if (batch.size() < BATCH_SIZE) {
                break;
            }

            BenchmarkResult last = batch.get(batch.size() - 1);
            if (cursorId > 0L && last.getTimestamp() == cursorTimestamp && last.getId() == cursorId) {
                break;
            }
            cursorTimestamp = last.getTimestamp();
            cursorId = last.getId();
        }

        if (anySucceeded && authErrorCount > 0) {
            store.clearAuthRetryBackoff();
        }

        if (hasTransientError || pausedOnErrorCap) {
            if (shouldRetryTransientFailure(attemptCount)) {
                return SyncOutcome.RETRY;
            }
            logWarn("Reached max sync retry attempts (" + MAX_TRANSIENT_RETRY_ATTEMPTS + "); stopping retries.");
            return SyncOutcome.FAILURE;
        }
        if (stoppedEarly) {
            return SyncOutcome.RETRY;
        }
        return SyncOutcome.SUCCESS;
    }

    @VisibleForTesting
    static boolean shouldDeferAuthError(int httpStatusCode, int rowAuthFailureCount) {
        return httpStatusCode == 401 && rowAuthFailureCount >= MAX_401_RETRY_ATTEMPT;
    }

    @VisibleForTesting
    static long computeAuthCooldownMs(int rowAuthFailureCount) {
        if (rowAuthFailureCount < MAX_401_RETRY_ATTEMPT) {
            return 0L;
        }
        int shift = Math.min(4, rowAuthFailureCount - MAX_401_RETRY_ATTEMPT);
        long cooldownMs = BASE_AUTH_COOLDOWN_MS << shift;
        return Math.min(MAX_AUTH_COOLDOWN_MS, cooldownMs);
    }

    @VisibleForTesting
    static boolean shouldRetryTransientFailure(int runAttemptCount) {
        return runAttemptCount < MAX_TRANSIENT_RETRY_ATTEMPTS;
    }

    public static void enqueue(Context context) {
        if (!DeviceEnvironment.shouldAllowCloudUpload()) {
            logDebug("Skipping SyncBenchmarksWorker enqueue on emulator in release build.");
            return;
        }
        enqueueInternal(context, ExistingWorkPolicy.APPEND_OR_REPLACE);
    }

    public static void enqueueIfPending(Context context) {
        if (context == null || !DeviceEnvironment.shouldAllowCloudUpload()) {
            return;
        }
        try {
            Context appContext = context.getApplicationContext();
            if (PerformanceDatabaseHelper.getInstance(appContext).hasPendingSyncRuns()) {
                enqueueInternal(appContext, ExistingWorkPolicy.KEEP);
            }
        } catch (Exception e) {
            logError("Failed to check pending benchmark runs for sync", e);
        }
    }

    private static void enqueueInternal(Context context, ExistingWorkPolicy policy) {
        if (context == null) {
            return;
        }
        try {
            Context appContext = context.getApplicationContext();
            Constraints constraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();

            OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(SyncBenchmarksWorker.class)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_MINUTES, TimeUnit.MINUTES)
                    .build();

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    policy,
                    request
            );
            logDebug("Enqueued SyncBenchmarksWorker for background upload (policy=" + policy + ")");
        } catch (Exception e) {
            logError("Failed to enqueue SyncBenchmarksWorker", e);
        }
    }

    private static void logDebug(String message) {
        try {
            Log.d(TAG, message);
        } catch (RuntimeException ignored) {
            // Ignored in local JVM unit tests where android.util.Log is not mocked
        }
    }

    private static void logWarn(String message) {
        try {
            Log.w(TAG, message);
        } catch (RuntimeException ignored) {
            // Ignored in local JVM unit tests where android.util.Log is not mocked
        }
    }

    private static void logError(String message, @Nullable Throwable error) {
        try {
            if (error != null) {
                Log.e(TAG, message, error);
            } else {
                Log.e(TAG, message);
            }
        } catch (RuntimeException ignored) {
            // Ignored in local JVM unit tests where android.util.Log is not mocked
        }
    }
}
