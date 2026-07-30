package com.smartcity.reports.priority.application;

import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.priority.config.PrioritySchedulingProperties;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PriorityRecalculationSchedulerTest {

    @Mock
    private ReportRepository reportRepository;

    @Mock
    private PriorityScoringService priorityScoringService;

    @Test
    void processesSubmittedReportsInPagesAndSkipsClosedStatuses() {
        Report first = report();
        Report second = report();
        when(reportRepository.findByStatus(eq(ReportStatus.SUBMITTED), any(Pageable.class)))
                .thenReturn(
                        new PageImpl<>(List.of(first), PageRequest.of(0, 1), 2),
                        new PageImpl<>(List.of(second), PageRequest.of(1, 1), 2)
                );

        scheduler().recalculateActiveReports();

        ArgumentCaptor<List<UUID>> ids = ArgumentCaptor.forClass(List.class);
        verify(priorityScoringService, org.mockito.Mockito.times(2)).recalculateBatch(ids.capture());
        assertThat(ids.getAllValues())
                .containsExactly(List.of(first.getId()), List.of(second.getId()));
        verify(reportRepository, org.mockito.Mockito.times(2))
                .findByStatus(eq(ReportStatus.SUBMITTED), any(Pageable.class));
    }

    private PriorityRecalculationScheduler scheduler() {
        return new PriorityRecalculationScheduler(
                reportRepository,
                priorityScoringService,
                new PrioritySchedulingProperties(3_600_000, 1)
        );
    }

    private static Report report() {
        User user = new User("citizen@example.com", "Citizen", "encoded", UserRole.CITIZEN);
        Report report = new Report("Pothole", "Large pothole", IssueCategory.ROAD_DAMAGE,
                10.7, 106.7, "Road", null, false, user);
        report.setId(UUID.randomUUID());
        return report;
    }
}
