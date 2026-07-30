package com.smartcity.reports.priority.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.priority.persistence.ReportPriorityPredictionRepository;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class PriorityHistoryServiceTest {
    @Mock private ReportRepository reportRepository;
    @Mock private ReportPriorityPredictionRepository predictionRepository;

    @Test
    void rejectsNonOverseerBeforeReadingHistory() {
        assertThatThrownBy(() -> service().getHistory(UUID.randomUUID(), user(UserRole.CITIZEN)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only overseers can view priority history");
        verifyNoInteractions(reportRepository, predictionRepository);
    }

    private PriorityHistoryService service() {
        return new PriorityHistoryService(reportRepository, predictionRepository, new ObjectMapper());
    }
    private static User user(UserRole role) { return new User("user@test.com", "User", "hash", role); }
}
