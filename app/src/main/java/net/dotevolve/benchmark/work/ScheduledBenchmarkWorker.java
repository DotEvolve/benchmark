package net.dotevolve.benchmark.work;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import net.dotevolve.benchmark.core.BenchmarkEngine;
import net.dotevolve.benchmark.core.PerformanceMetrics;
import net.dotevolve.benchmark.settings.BenchmarkSettings;

import java.util.concurrent.TimeUnit;

/**
 * Periodic worker that runs the full comprehensive benchmark opportunistically in the background,
 * saves results locally, and uploads them when enabled.
 */
public class ScheduledBenchmarkWorker extends Worker {

    public static final String UNIQUE_WORK_NAME = "daily_benchmark_work";
    private static final String TAG = "BenchmarkWorker";

    public ScheduledBenchmarkWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        if (!BenchmarkSettings.isScheduleEnabled(context)) {
            Log.d(TAG, "Scheduled benchmark skipped because scheduling is disabled.");
            return Result.success();
        }

        try {
            BenchmarkEngine engine = new BenchmarkEngine(context);
            engine.runComprehensiveBenchmark("scheduled");

            PerformanceMetrics metrics = engine.getMetrics();
            if (!metrics.isValidForUpload()) {
                Log.w(TAG, "Scheduled benchmark produced incomplete metrics; retrying later.");
                BenchmarkSettings.recordScheduledRunOutcome(
                        context,
                        System.currentTimeMillis(),
                        "Incomplete run (retry scheduled)"
                );
                return Result.retry();
            }

            boolean uploadEnabled = BenchmarkSettings.isScheduleUploadEnabled(context);
            metrics.saveToHistory(context, uploadEnabled);

            String status;
            if (!uploadEnabled) {
                status = "Saved locally (" + metrics.getOverallScore() + "/100)";
            } else if (metrics.getRemoteId() != null && !metrics.getRemoteId().isEmpty()) {
                status = "Uploaded (" + metrics.getOverallScore() + "/100)";
            } else {
                status = "Queued for upload (" + metrics.getOverallScore() + "/100)";
            }
            BenchmarkSettings.recordScheduledRunOutcome(context, System.currentTimeMillis(), status);

            Log.d(TAG, "Scheduled benchmark completed: " + status);
            return Result.success();
        } catch (Exception e) {
            Log.e(TAG, "Scheduled benchmark failed", e);
            BenchmarkSettings.recordScheduledRunOutcome(
                    context,
                    System.currentTimeMillis(),
                    "Failed (" + e.getClass().getSimpleName() + ")"
            );
            return Result.retry();
        }
    }

    public static void syncScheduleFromPreferences(@NonNull Context context) {
        applyScheduleFromPreferences(context, false);
    }

    public static void updateScheduleFromSettings(@NonNull Context context) {
        applyScheduleFromPreferences(context, true);
    }

    private static void applyScheduleFromPreferences(@NonNull Context context, boolean forceUpdate) {
        Context appContext = context.getApplicationContext();
        if (!BenchmarkSettings.isScheduleEnabled(appContext)) {
            cancel(appContext);
            BenchmarkSettings.setAppliedScheduleConfigVersion(
                    appContext,
                    BenchmarkSettings.CURRENT_SCHEDULE_CONFIG_VERSION
            );
            return;
        }

        int intervalHours = BenchmarkSettings.getScheduleIntervalHours(appContext);
        int flexHours = BenchmarkSettings.getScheduleFlexHours(appContext);
        boolean requireCharging = BenchmarkSettings.isScheduleRequireCharging(appContext);
        boolean requireIdle = BenchmarkSettings.isScheduleRequireDeviceIdle(appContext);
        int appliedVersion = BenchmarkSettings.getAppliedScheduleConfigVersion(appContext);

        ExistingPeriodicWorkPolicy policy =
                (forceUpdate || appliedVersion < BenchmarkSettings.CURRENT_SCHEDULE_CONFIG_VERSION)
                        ? ExistingPeriodicWorkPolicy.UPDATE
                        : ExistingPeriodicWorkPolicy.KEEP;

        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .setRequiresBatteryNotLow(true)
                .setRequiresDeviceIdle(requireIdle)
                .setRequiresCharging(requireCharging)
                .build();

        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                ScheduledBenchmarkWorker.class,
                intervalHours, TimeUnit.HOURS,
                flexHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build();

        WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                policy,
                request
        );
        BenchmarkSettings.setAppliedScheduleConfigVersion(
                appContext,
                BenchmarkSettings.CURRENT_SCHEDULE_CONFIG_VERSION
        );
        Log.d(TAG, "Scheduled benchmark configured: interval=" + intervalHours +
                "h, flex=" + flexHours + "h, idle=" + requireIdle +
                ", charging=" + requireCharging + ", policy=" + policy);
    }

    public static void cancel(@NonNull Context context) {
        WorkManager.getInstance(context.getApplicationContext()).cancelUniqueWork(UNIQUE_WORK_NAME);
        Log.d(TAG, "Canceled scheduled benchmark work");
    }
}
