package com.smartcity.reports.task.review;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

@Component
public class PhotoReviewWorker {
    private static final Logger log = LoggerFactory.getLogger(PhotoReviewWorker.class);
    private final TaskSubmissionStore store;
    private final PhotoReviewClient client;
    private final boolean enabled;

    public PhotoReviewWorker(TaskSubmissionStore store, PhotoReviewClient client,
                             @Value("${app.photo-review.enabled:false}") boolean enabled) {
        this.store = store;
        this.client = client;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${app.photo-review.poll-ms:2000}", scheduler = "photoReviewScheduler")
    public void processNext() {
        if (!enabled) return;
        store.claim().ifPresent(this::process);
    }

    private void process(TaskSubmissionStore.Job job) {
        try {
            store.complete(job, client.assess(job));
        } catch (RestClientResponseException e) {
            boolean retry = e.getStatusCode().is5xxServerError() || e.getStatusCode().value() == 429;
            store.fail(job, retry, "AI service returned HTTP " + e.getStatusCode().value());
        } catch (Exception e) {
            log.warn("Photo review failed for submission {} report {} ({})",
                    job.submissionId(), job.reportId(), e.getClass().getSimpleName());
            store.fail(job, true, "Unable to analyze stored photos");
        }
    }
}
