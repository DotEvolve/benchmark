package net.dotevolve.benchmark.work;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SyncBenchmarksWorkerTest {

    @Test
    public void shouldMarkAuthErrorPermanent_onlyAfterConfigured401Attempts() {
        assertFalse(SyncBenchmarksWorker.shouldMarkAuthErrorPermanent(401, 0));
        assertFalse(SyncBenchmarksWorker.shouldMarkAuthErrorPermanent(401, 1));
        assertTrue(SyncBenchmarksWorker.shouldMarkAuthErrorPermanent(401, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT));
        assertTrue(SyncBenchmarksWorker.shouldMarkAuthErrorPermanent(401, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT + 1));

        // Non-401 transient status codes must not be marked permanent by 401 guard
        assertFalse(SyncBenchmarksWorker.shouldMarkAuthErrorPermanent(429, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT));
        assertFalse(SyncBenchmarksWorker.shouldMarkAuthErrorPermanent(503, SyncBenchmarksWorker.MAX_401_RETRY_ATTEMPT));
    }

    @Test
    public void shouldRetryTransientFailure_stopsAtMaxAttempts() {
        assertTrue(SyncBenchmarksWorker.shouldRetryTransientFailure(0));
        assertTrue(SyncBenchmarksWorker.shouldRetryTransientFailure(SyncBenchmarksWorker.MAX_TRANSIENT_RETRY_ATTEMPTS - 1));
        assertFalse(SyncBenchmarksWorker.shouldRetryTransientFailure(SyncBenchmarksWorker.MAX_TRANSIENT_RETRY_ATTEMPTS));
        assertFalse(SyncBenchmarksWorker.shouldRetryTransientFailure(SyncBenchmarksWorker.MAX_TRANSIENT_RETRY_ATTEMPTS + 1));
    }
}
