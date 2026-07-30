package com.smartcity.reports.priority.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PriorityScoringEventListenerTest {

    @Mock
    private PriorityScoringService priorityScoringService;

    @Test
    void invokesScoringForCommittedReport() {
        UUID reportId = UUID.randomUUID();

        listener().onPriorityScoringRequested(new PriorityScoringRequestedEvent(reportId));

        verify(priorityScoringService).recalculate(reportId);
    }

    @Test
    void containsScoringFailures() {
        UUID reportId = UUID.randomUUID();
        doThrow(new IllegalStateException("unavailable"))
                .when(priorityScoringService).recalculate(reportId);

        listener().onPriorityScoringRequested(new PriorityScoringRequestedEvent(reportId));

        verify(priorityScoringService).recalculate(reportId);
    }

    private PriorityScoringEventListener listener() {
        return new PriorityScoringEventListener(priorityScoringService);
    }
}
