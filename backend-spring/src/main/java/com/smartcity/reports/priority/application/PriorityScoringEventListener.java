package com.smartcity.reports.priority.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class PriorityScoringEventListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(PriorityScoringEventListener.class);

    private final PriorityScoringService priorityScoringService;

    public PriorityScoringEventListener(PriorityScoringService priorityScoringService) {
        this.priorityScoringService = priorityScoringService;
    }

    @Async("priorityScoringExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPriorityScoringRequested(PriorityScoringRequestedEvent event) {
        try {
            priorityScoringService.recalculate(event.reportId());
        } catch (RuntimeException exception) {
            LOGGER.warn("Asynchronous priority recalculation failed for report {}", event.reportId(), exception);
        }
    }
}
