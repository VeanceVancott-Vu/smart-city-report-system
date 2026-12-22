package com.smartcity.reports.task.application;

import com.smartcity.reports.task.review.PhotoAssessment;
import com.smartcity.reports.task.review.PhotoReviewClient;
import com.smartcity.reports.task.review.PhotoReviewWorker;
import com.smartcity.reports.task.review.TaskSubmission;
import com.smartcity.reports.task.review.TaskSubmissionStore;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PhotoReviewWorkerTest {
    private final TaskSubmissionStore store = mock(TaskSubmissionStore.class);
    private final PhotoReviewClient client = mock(PhotoReviewClient.class);
    private final TaskSubmissionStore.Job job = new TaskSubmissionStore.Job(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), 1, "GARBAGE", "Waste", "/uploads/report-before/b.jpg", "/uploads/report-after/a.jpg");
    private final PhotoAssessment.Criterion pass = new PhotoAssessment.Criterion(PhotoAssessment.Outcome.PASS, "Clear");

    @Test
    void workerCallsClientWithClaimedPairAndSavesOnlyAssessment() throws Exception {
        PhotoAssessment assessment = new PhotoAssessment("test", pass, pass, pass);
        when(store.claim()).thenReturn(Optional.of(job));
        when(client.assess(job)).thenReturn(assessment);
        new PhotoReviewWorker(store, client, true).processNext();
        verify(store).complete(job, assessment);
        assertThat(assessment.reviewPriority()).isEqualTo("LOW");
    }

    @Test
    void failedAnalysisIsRetriedAndDisabledWorkerDoesNotClaim() throws Exception {
        when(store.claim()).thenReturn(Optional.of(job));
        when(client.assess(job)).thenThrow(new IOException("unavailable"));
        new PhotoReviewWorker(store, client, true).processNext();
        verify(store).fail(job, true, "Unable to analyze stored photos");
        new PhotoReviewWorker(store, client, false).processNext();
        verify(store, times(1)).claim();
    }

    @Test
    void oneFlaggedPairHasHighPriorityEvenIfAnotherPairIsPending() {
        var unknown = new PhotoAssessment.Criterion(PhotoAssessment.Outcome.INSUFFICIENT_EVIDENCE, "No landmark");
        var flagged = new PhotoAssessment("test", unknown, pass, pass);
        var first = pair("COMPLETED", flagged.reviewPriority(), flagged);
        var second = pair("PENDING", null, null);
        var submission = new TaskSubmission(UUID.randomUUID(), 1, Instant.now(), null, null, List.of(first, second));
        assertThat(submission.getReviewPriority()).isEqualTo("HIGH");
        assertThat(submission.getAiStatus()).isEqualTo("PENDING");
    }

    private TaskSubmission.PhotoPair pair(String status, String priority, PhotoAssessment assessment) {
        return new TaskSubmission.PhotoPair(UUID.randomUUID(), "Waste", "GARBAGE", "Waste",
                "before.jpg", "after.jpg", status, priority, assessment, null);
    }
}
