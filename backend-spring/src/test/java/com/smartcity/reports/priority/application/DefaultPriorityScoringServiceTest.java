package com.smartcity.reports.priority.application;

import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultPriorityScoringServiceTest {

    @Mock
    private ReportRepository reportRepository;

    @Mock
    private PriorityScoringClient priorityScoringClient;

    @Mock
    private PriorityPredictionPersistenceService persistenceService;

    @Test
    void storesOnlyScoresWithinZeroToOneHundred() {
        UUID reportId = UUID.randomUUID();
        Report report = report(reportId, 17);
        when(persistenceService.claim(reportId)).thenReturn(new PriorityPredictionPersistenceService.Work(report,0,reportId));
        when(priorityScoringClient.calculatePriorities(any())).thenReturn(List.of(prediction(reportId, 85)));

        service().recalculate(reportId);

        verify(persistenceService).persist(prediction(reportId, 85),0,reportId);
    }

    @Test
    void keepsStoredScoreWhenFastApiFails() {
        UUID reportId = UUID.randomUUID();
        Report report = report(reportId, 64);
        when(persistenceService.claim(reportId)).thenReturn(new PriorityPredictionPersistenceService.Work(report,0,reportId));
        when(priorityScoringClient.calculatePriorities(any())).thenThrow(new IllegalStateException("unavailable"));

        service().recalculate(reportId);

        verify(persistenceService, never()).persist(any(), org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void ignoresInvalidClientScores() {
        UUID reportId = UUID.randomUUID();
        Report report = report(reportId, 64);
        when(persistenceService.claim(reportId)).thenReturn(new PriorityPredictionPersistenceService.Work(report,0,reportId));
        when(priorityScoringClient.calculatePriorities(any())).thenReturn(List.of(prediction(reportId, 101)));

        service().recalculate(reportId);

        verify(persistenceService, never()).persist(any(), org.mockito.ArgumentMatchers.anyLong(), any());
    }

    private DefaultPriorityScoringService service() {
        return new DefaultPriorityScoringService(reportRepository, priorityScoringClient, persistenceService);
    }

    private static PriorityScoringClient.PriorityPrediction prediction(UUID reportId, int score) {
        return new PriorityScoringClient.PriorityPrediction(reportId, score,
                com.smartcity.reports.priority.domain.PriorityLevel.HIGH, 1.0,
                "priority-lite-v1", java.util.Map.of(), List.of(), java.util.Map.of());
    }

    private static Report report(UUID id, int score) {
        User user = new User("citizen@example.com", "Citizen", "encoded", UserRole.CITIZEN);
        Report report = new Report("Pothole", "Large pothole", IssueCategory.ROAD_DAMAGE,
                10.7, 106.7, "Road", null, false, user);
        report.setId(id);
        report.updatePriorityScore(score);
        return report;
    }
}
