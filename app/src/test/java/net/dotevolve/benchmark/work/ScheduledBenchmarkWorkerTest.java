package net.dotevolve.benchmark.work;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ScheduledBenchmarkWorkerTest {

    @Test
    public void resolveSaveOutcome_localOnlySaved_returnsSuccess() {
        ScheduledBenchmarkWorker.RunOutcome outcome = ScheduledBenchmarkWorker.resolveSaveOutcome(
                false,
                true,
                null,
                84,
                0
        );
        assertEquals(ScheduledBenchmarkWorker.RunOutcomeType.SUCCESS, outcome.type);
        assertEquals("Saved locally (84/100)", outcome.statusMessage);
    }

    @Test
    public void resolveSaveOutcome_uploadEnabledSavedAndUploaded_returnsSuccess() {
        ScheduledBenchmarkWorker.RunOutcome outcome = ScheduledBenchmarkWorker.resolveSaveOutcome(
                true,
                true,
                "remote-123",
                91,
                0
        );
        assertEquals(ScheduledBenchmarkWorker.RunOutcomeType.SUCCESS, outcome.type);
        assertEquals("Uploaded (91/100)", outcome.statusMessage);
    }

    @Test
    public void resolveSaveOutcome_uploadedButLocalSaveFailed_returnsSuccessWithoutRetry() {
        ScheduledBenchmarkWorker.RunOutcome outcome = ScheduledBenchmarkWorker.resolveSaveOutcome(
                true,
                false,
                "remote-456",
                88,
                0
        );
        assertEquals(ScheduledBenchmarkWorker.RunOutcomeType.SUCCESS, outcome.type);
        assertEquals("Uploaded (local save failed) (88/100)", outcome.statusMessage);
    }

    @Test
    public void resolveSaveOutcome_savedLocallyButUploadDeferred_returnsQueuedSuccess() {
        ScheduledBenchmarkWorker.RunOutcome outcome = ScheduledBenchmarkWorker.resolveSaveOutcome(
                true,
                true,
                null,
                79,
                0
        );
        assertEquals(ScheduledBenchmarkWorker.RunOutcomeType.SUCCESS, outcome.type);
        assertEquals("Queued for upload (79/100)", outcome.statusMessage);
    }

    @Test
    public void resolveSaveOutcome_neitherSavedNorUploaded_retriesUpToLimitThenFails() {
        ScheduledBenchmarkWorker.RunOutcome firstLocalFailure = ScheduledBenchmarkWorker.resolveSaveOutcome(
                false,
                false,
                null,
                80,
                0
        );
        assertEquals(ScheduledBenchmarkWorker.RunOutcomeType.RETRY, firstLocalFailure.type);
        assertEquals("Save failed (retry scheduled)", firstLocalFailure.statusMessage);

        ScheduledBenchmarkWorker.RunOutcome uploadAndSaveFailure = ScheduledBenchmarkWorker.resolveSaveOutcome(
                true,
                false,
                "   ",
                80,
                ScheduledBenchmarkWorker.MAX_SAVE_RETRY_ATTEMPTS - 1
        );
        assertEquals(ScheduledBenchmarkWorker.RunOutcomeType.RETRY, uploadAndSaveFailure.type);
        assertEquals("Save failed (retry scheduled)", uploadAndSaveFailure.statusMessage);

        ScheduledBenchmarkWorker.RunOutcome exhausted = ScheduledBenchmarkWorker.resolveSaveOutcome(
                true,
                false,
                null,
                80,
                ScheduledBenchmarkWorker.MAX_SAVE_RETRY_ATTEMPTS
        );
        assertEquals(ScheduledBenchmarkWorker.RunOutcomeType.FAILURE, exhausted.type);
        assertEquals("Save failed (storage/DB error)", exhausted.statusMessage);
    }
}
