package net.dotevolve.benchmark.work;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.dotevolve.benchmark.data.model.BenchmarkResult;
import net.dotevolve.benchmark.data.remote.BenchmarkApiClient;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

public class SyncBenchmarksWorkerTest {

    @Test
    public void shouldDeferAuthError_onlyAfterConfigured401Attempts() {
        assertFalse(SyncBenchmarksWorker.shouldDeferAuthError(401, 0));
        assertFalse(SyncBenchmarksWorker.shouldDeferAuthError(401, 1));
        assertTrue(SyncBenchmarksWorker.shouldDeferAuthError(401, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT));
        assertTrue(SyncBenchmarksWorker.shouldDeferAuthError(401, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT + 1));

        // Non-401 transient status codes must not be deferred by 401 guard
        assertFalse(SyncBenchmarksWorker.shouldDeferAuthError(429, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT));
        assertFalse(SyncBenchmarksWorker.shouldDeferAuthError(503, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT));

        assertEquals(0L, SyncBenchmarksWorker.computeAuthCooldownMs(1));
        assertEquals(SyncBenchmarksWorker.BASE_AUTH_COOLDOWN_MS,
                SyncBenchmarksWorker.computeAuthCooldownMs(SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT));
        assertEquals(SyncBenchmarksWorker.MAX_AUTH_COOLDOWN_MS,
                SyncBenchmarksWorker.computeAuthCooldownMs(SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT + 10));
    }

    @Test
    public void shouldRetryTransientFailure_stopsAtMaxAttempts() {
        assertTrue(SyncBenchmarksWorker.shouldRetryTransientFailure(0));
        assertTrue(SyncBenchmarksWorker.shouldRetryTransientFailure(SyncBenchmarksWorker.MAX_TRANSIENT_RETRY_ATTEMPTS - 1));
        assertFalse(SyncBenchmarksWorker.shouldRetryTransientFailure(SyncBenchmarksWorker.MAX_TRANSIENT_RETRY_ATTEMPTS));
        assertFalse(SyncBenchmarksWorker.shouldRetryTransientFailure(SyncBenchmarksWorker.MAX_TRANSIENT_RETRY_ATTEMPTS + 1));
    }

    @Test
    public void processPendingRuns_drainsAllBatchesBeyondBatchSize() {
        InMemorySyncStore store = new InMemorySyncStore();
        for (int i = 1; i <= 25; i++) {
            store.add(createValidResult(i, 1_700_000_000_000L + i * 1_000L));
        }

        List<Long> uploadedIds = new ArrayList<>();
        SyncBenchmarksWorker.SyncOutcome outcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    uploadedIds.add(result.getId());
                    return BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201);
                },
                null,
                0,
                () -> false
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.SUCCESS, outcome);
        assertEquals(25, uploadedIds.size());
        for (int i = 1; i <= 25; i++) {
            assertEquals(1, store.getSyncedState(i));
        }
    }

    @Test
    public void processPendingRuns_doesNotStarveOlderRowsWhenNewestBatchFailsTransiently() {
        InMemorySyncStore store = new InMemorySyncStore();
        // IDs 1..5 are oldest, IDs 6..15 are newest 10
        for (int i = 1; i <= 15; i++) {
            store.add(createValidResult(i, 1_700_000_000_000L + i * 1_000L));
        }

        List<Long> attemptedIds = new ArrayList<>();
        SyncBenchmarksWorker.SyncUploader uploader = result -> {
            attemptedIds.add(result.getId());
            if (result.getId() >= 6) {
                return BenchmarkApiClient.ApiResult.transientError(503, "Service Unavailable");
            }
            return BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201);
        };

        SyncBenchmarksWorker.SyncOutcome retryOutcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                uploader,
                null,
                0,
                () -> false
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.RETRY, retryOutcome);
        assertEquals(15, attemptedIds.size());
        // Older 5 rows were synced despite newest 10 failing transiently
        for (int i = 1; i <= 5; i++) {
            assertEquals(1, store.getSyncedState(i));
        }
        // Newest 10 remain pending (synced = 0)
        for (int i = 6; i <= 15; i++) {
            assertEquals(0, store.getSyncedState(i));
        }

        // At max transient retry attempts, returns FAILURE while still leaving pending rows at 0 for future recovery
        SyncBenchmarksWorker.SyncOutcome failureOutcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                uploader,
                null,
                SyncBenchmarksWorker.MAX_TRANSIENT_RETRY_ATTEMPTS,
                () -> false
        );
        assertEquals(SyncBenchmarksWorker.SyncOutcome.FAILURE, failureOutcome);
        for (int i = 6; i <= 15; i++) {
            assertEquals(0, store.getSyncedState(i));
        }
    }

    @Test
    public void processPendingRuns_stopsAtPerRunTransientErrorCap() {
        InMemorySyncStore store = new InMemorySyncStore();
        for (int i = 1; i <= 25; i++) {
            store.add(createValidResult(i, 1_700_000_000_000L + i * 1_000L));
        }

        AtomicInteger attempts = new AtomicInteger(0);
        SyncBenchmarksWorker.SyncOutcome outcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    attempts.incrementAndGet();
                    return BenchmarkApiClient.ApiResult.transientError(503, "Down");
                },
                null,
                0,
                () -> false
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.RETRY, outcome);
        assertEquals(SyncBenchmarksWorker.MAX_TRANSIENT_ERRORS_PER_RUN, attempts.get());
    }

    @Test
    public void processPendingRuns_marksInvalidAndPermanentFailuresWithoutBlockingRemainingBatches() {
        InMemorySyncStore store = new InMemorySyncStore();
        for (int i = 1; i <= 12; i++) {
            BenchmarkResult r = createValidResult(i, 1_700_000_000_000L + i * 1_000L);
            if (i == 11) {
                r.setAesTime(0L); // Invalid timing
            }
            store.add(r);
        }

        SyncBenchmarksWorker.SyncOutcome outcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    if (result.getId() == 10) {
                        return BenchmarkApiClient.ApiResult.permanentError(400, "Bad payload");
                    }
                    return BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201);
                },
                null,
                0,
                () -> false
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.SUCCESS, outcome);
        assertEquals(-1, store.getSyncedState(11));
        assertEquals(-1, store.getSyncedState(10));
        for (int i = 1; i <= 12; i++) {
            if (i != 10 && i != 11) {
                assertEquals(1, store.getSyncedState(i));
            }
        }
    }

    @Test
    public void processPendingRuns_handlesDuplicateTimestampsViaIdCursor() {
        InMemorySyncStore store = new InMemorySyncStore();
        long sharedTimestamp = 1_700_000_000_000L;
        for (int i = 1; i <= 12; i++) {
            store.add(createValidResult(i, sharedTimestamp));
        }

        List<Long> uploadedIds = new ArrayList<>();
        SyncBenchmarksWorker.SyncOutcome outcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    uploadedIds.add(result.getId());
                    return BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201);
                },
                null,
                0,
                () -> false
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.SUCCESS, outcome);
        assertEquals(12, uploadedIds.size());
        // Ordered descending by id when timestamps match: 12, 11, ..., 1
        assertEquals(Long.valueOf(12L), uploadedIds.get(0));
        assertEquals(Long.valueOf(1L), uploadedIds.get(11));
    }

    @Test
    public void processPendingRuns_stopsGracefullyWhenStoppedMidRun() {
        InMemorySyncStore store = new InMemorySyncStore();
        for (int i = 1; i <= 5; i++) {
            store.add(createValidResult(i, 1_700_000_000_000L + i * 1_000L));
        }

        AtomicInteger uploads = new AtomicInteger(0);
        SyncBenchmarksWorker.SyncOutcome outcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    uploads.incrementAndGet();
                    return BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201);
                },
                null,
                0,
                () -> uploads.get() >= 2
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.RETRY, outcome);
        assertEquals(2, uploads.get());
        assertEquals(1, store.getSyncedState(5));
        assertEquals(1, store.getSyncedState(4));
        assertEquals(0, store.getSyncedState(3));
    }

    @Test
    public void processPendingRuns_defers401RowsWithCooldownAndRecoversAfterCooldown() {
        long t0 = 1_700_000_010_000L;
        InMemorySyncStore store = new InMemorySyncStore();
        store.setNowMs(t0);
        store.add(createValidResult(2, 1_700_000_002_000L));

        // Even at high worker attemptCount (e.g. from prior 503 retries), row 2's first 401 must retry, not defer or drop.
        SyncBenchmarksWorker.SyncOutcome firstOutcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> BenchmarkApiClient.ApiResult.transientError(401, "Temporary App Check timeout"),
                null,
                SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT,
                () -> false,
                t0
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.RETRY, firstOutcome);
        assertEquals(0, store.getSyncedState(2));
        assertEquals(1, store.getAuthFailureCount(2));
        assertEquals(0L, store.getAuthRetryAfter(2));

        // On row 2's second 401, row 2 is deferred for cooldown (synced stays 0, never -1).
        long t1 = t0 + 120_000L;
        store.setNowMs(t1);
        SyncBenchmarksWorker.SyncOutcome secondOutcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> BenchmarkApiClient.ApiResult.transientError(401, "Auth outage"),
                null,
                SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT,
                () -> false,
                t1
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.SUCCESS, secondOutcome);
        assertEquals(0, store.getSyncedState(2));
        assertEquals(SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT, store.getAuthFailureCount(2));
        assertEquals(t1 + SyncBenchmarksWorker.BASE_AUTH_COOLDOWN_MS, store.getAuthRetryAfter(2));

        // During cooldown, row 2 is skipped without burning network calls.
        long tDuringCooldown = t1 + 60_000L;
        store.setNowMs(tDuringCooldown);
        AtomicInteger callsDuringCooldown = new AtomicInteger(0);
        SyncBenchmarksWorker.SyncOutcome duringCooldownOutcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    callsDuringCooldown.incrementAndGet();
                    return BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201);
                },
                null,
                0,
                () -> false,
                tDuringCooldown
        );
        assertEquals(SyncBenchmarksWorker.SyncOutcome.SUCCESS, duringCooldownOutcome);
        assertEquals(0, callsDuringCooldown.get());

        // Once cooldown expires and auth recovers, row 2 is retried and uploaded.
        long tAfterCooldown = t1 + SyncBenchmarksWorker.BASE_AUTH_COOLDOWN_MS;
        store.setNowMs(tAfterCooldown);
        SyncBenchmarksWorker.SyncOutcome recoveredOutcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201),
                null,
                0,
                () -> false,
                tAfterCooldown
        );
        assertEquals(SyncBenchmarksWorker.SyncOutcome.SUCCESS, recoveredOutcome);
        assertEquals(1, store.getSyncedState(2));
        assertEquals(0, store.getAuthFailureCount(2));
        assertEquals(0L, store.getAuthRetryAfter(2));
    }

    @Test
    public void processPendingRuns_stopsAtPerRunAuthErrorCapWithoutDroppingBacklog() {
        long t0 = 1_700_000_020_000L;
        InMemorySyncStore store = new InMemorySyncStore();
        store.setNowMs(t0);
        // Pre-seed 12 rows already at 1 prior auth failure so a 2nd 401 defers them
        for (int i = 1; i <= 12; i++) {
            BenchmarkResult r = createValidResult(i, 1_700_000_000_000L + i * 1_000L);
            r.setAuthFailureCount(SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT - 1);
            store.add(r);
        }

        AtomicInteger uploads = new AtomicInteger(0);
        SyncBenchmarksWorker.SyncOutcome outcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    uploads.incrementAndGet();
                    return BenchmarkApiClient.ApiResult.transientError(401, "App Check outage");
                },
                null,
                SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT,
                () -> false,
                t0
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.RETRY, outcome);
        assertEquals(SyncBenchmarksWorker.MAX_AUTH_ERRORS_PER_RUN, uploads.get());
        // Only the newest MAX_AUTH_ERRORS_PER_RUN (IDs 8..12) were deferred; none were marked -1.
        for (int i = 8; i <= 12; i++) {
            assertEquals(0, store.getSyncedState(i));
            assertEquals(t0 + SyncBenchmarksWorker.BASE_AUTH_COOLDOWN_MS, store.getAuthRetryAfter(i));
        }
        // Older backlog (IDs 1..7) remains untouched for subsequent runs.
        for (int i = 1; i <= 7; i++) {
            assertEquals(0, store.getSyncedState(i));
            assertEquals(SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT - 1, store.getAuthFailureCount(i));
            assertEquals(0L, store.getAuthRetryAfter(i));
        }
    }

    @Test
    public void processPendingRuns_clearsDeferredAuthCooldownWhenAnotherUploadSucceeds() {
        long t0 = 1_700_000_030_000L;
        InMemorySyncStore store = new InMemorySyncStore();
        store.setNowMs(t0);
        store.add(createValidResult(1, 1_700_000_001_000L));
        BenchmarkResult flakyRow = createValidResult(2, 1_700_000_002_000L);
        flakyRow.setAuthFailureCount(SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT - 1);
        store.add(flakyRow);

        // Row 2 hits 401 and gets deferred, then row 1 succeeds in the same run -> cooldown is cleared for immediate recovery.
        SyncBenchmarksWorker.SyncOutcome outcome = SyncBenchmarksWorker.processPendingRuns(
                store,
                result -> {
                    if (result.getId() == 2) {
                        return BenchmarkApiClient.ApiResult.transientError(401, "Flaky auth");
                    }
                    return BenchmarkApiClient.ApiResult.success("remote-" + result.getId(), 201);
                },
                null,
                0,
                () -> false,
                t0
        );

        assertEquals(SyncBenchmarksWorker.SyncOutcome.SUCCESS, outcome);
        assertEquals(1, store.getSyncedState(1));
        assertEquals(0, store.getSyncedState(2));
        assertEquals(0, store.getAuthFailureCount(2));
        assertEquals(0L, store.getAuthRetryAfter(2));
    }

    private static BenchmarkResult createValidResult(long id, long timestamp) {
        BenchmarkResult result = new BenchmarkResult();
        result.setId(id);
        result.setTimestamp(timestamp);
        result.setClientRunId("550e8400-e29b-41d4-a716-44665544" + String.format(Locale.US, "%04d", id));
        result.setRunType("scheduled");
        result.setDeviceModel("Pixel 8 Pro");
        result.setAndroidVersion("Android 15");
        result.setCpuCores(8);
        result.setTotalMemory(536870912L);
        result.setArchitecture("arm64-v8a");
        result.setBenchmarkVersion("2.0.0");
        result.setOverallScore(80);
        result.setCryptoScore(80);
        result.setComputationalScore(80);
        result.setMemoryScore(80);
        result.setEfficiencyScore(80);
        result.setStabilityScore(80);
        result.setMultiThreadingScore(80);
        result.setSha1Time(100L);
        result.setMd5Time(100L);
        result.setAesTime(100L);
        result.setLoopTime(100L);
        result.setMatrixTime(100L);
        result.setSortTime(100L);
        result.setCompressionTime(100L);
        result.setMemoryBandwidthTime(100L);
        result.setMultiThreadedTime(100L);
        result.setSynced(0);
        return result;
    }

    private static class InMemorySyncStore implements SyncBenchmarksWorker.SyncStore {
        private final Map<Long, BenchmarkResult> rows = new HashMap<>();
        private long nowMs = 1_700_000_000_000L;

        void setNowMs(long nowMs) {
            this.nowMs = nowMs;
        }

        void add(BenchmarkResult result) {
            rows.put(result.getId(), result);
        }

        int getSyncedState(long id) {
            return Objects.requireNonNull(rows.get(id)).getSynced();
        }

        int getAuthFailureCount(long id) {
            return Objects.requireNonNull(rows.get(id)).getAuthFailureCount();
        }

        long getAuthRetryAfter(long id) {
            return Objects.requireNonNull(rows.get(id)).getAuthRetryAfter();
        }

        @Override
        public List<BenchmarkResult> getPendingSyncRunsBefore(int limit, long beforeTimestamp, long beforeId) {
            List<BenchmarkResult> matching = new ArrayList<>();
            for (BenchmarkResult r : rows.values()) {
                if (r.getSynced() != 0) {
                    continue;
                }
                if (!"full".equals(r.getRunType()) && !"scheduled".equals(r.getRunType())) {
                    continue;
                }
                if (r.getAuthRetryAfter() > nowMs) {
                    continue;
                }
                if (beforeId > 0L) {
                    boolean older = r.getTimestamp() < beforeTimestamp
                            || (r.getTimestamp() == beforeTimestamp && r.getId() < beforeId);
                    if (!older) {
                        continue;
                    }
                }
                matching.add(r);
            }
            matching.sort(Comparator
                    .comparingLong(BenchmarkResult::getTimestamp).reversed()
                    .thenComparing(Comparator.comparingLong(BenchmarkResult::getId).reversed()));
            if (limit > 0 && matching.size() > limit) {
                return new ArrayList<>(matching.subList(0, limit));
            }
            return matching;
        }

        @Override
        public void updateClientRunId(long localId, String clientRunId) {
            BenchmarkResult r = rows.get(localId);
            if (r != null) {
                r.setClientRunId(clientRunId);
            }
        }

        @Override
        public void markRunSynced(long localId, String remoteId) {
            BenchmarkResult r = rows.get(localId);
            if (r != null) {
                r.setSynced(1);
                r.setRemoteId(remoteId);
                r.setAuthFailureCount(0);
                r.setAuthRetryAfter(0L);
            }
        }

        @Override
        public void markRunPermanentFailure(long localId) {
            BenchmarkResult r = rows.get(localId);
            if (r != null) {
                r.setSynced(-1);
            }
        }

        @Override
        public int incrementAuthFailureCount(long localId) {
            BenchmarkResult r = rows.get(localId);
            if (r == null) {
                return 0;
            }
            int updated = r.getAuthFailureCount() + 1;
            r.setAuthFailureCount(updated);
            return updated;
        }

        @Override
        public void deferAuthRetry(long localId, long retryAfterTimestampMs) {
            BenchmarkResult r = rows.get(localId);
            if (r != null) {
                r.setAuthRetryAfter(retryAfterTimestampMs);
            }
        }

        @Override
        public void clearAuthRetryBackoff() {
            for (BenchmarkResult r : rows.values()) {
                if (r.getSynced() == 0) {
                    r.setAuthFailureCount(0);
                    r.setAuthRetryAfter(0L);
                }
            }
        }
    }
}
