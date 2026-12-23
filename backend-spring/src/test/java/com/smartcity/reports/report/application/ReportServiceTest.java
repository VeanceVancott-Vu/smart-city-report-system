package com.smartcity.reports.report.application;

import com.smartcity.reports.common.ResourceNotFoundException;
import com.smartcity.reports.files.application.FileReferenceCleanupService;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.priority.application.PriorityScoringRequestedEvent;
import com.smartcity.reports.report.api.CreateReportRequest;
import com.smartcity.reports.report.api.ReportListResponse;
import com.smartcity.reports.report.api.ReportMapPinResponse;
import com.smartcity.reports.report.api.ReportResponse;
import com.smartcity.reports.report.api.ReportUpvoteResponse;
import com.smartcity.reports.report.api.UpdateReportRequest;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.report.domain.ReportUpvote;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.report.persistence.ReportUpvoteRepository;
import com.smartcity.reports.task.domain.Task;
import com.smartcity.reports.task.persistence.TaskRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    @Mock
    private ReportRepository reportRepository;

    @Mock
    private ReportUpvoteRepository reportUpvoteRepository;

    @Mock
    private FileReferenceCleanupService fileReferenceCleanupService;

    @Mock
    private TaskRepository taskRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final ReportMapper reportMapper = new ReportMapper();

    private ReportService reportService;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(reportRepository.findByIdForUpdate(any())).thenAnswer(i -> reportRepository.findById(i.getArgument(0)));
        reportService = new ReportService(
                reportRepository,
                reportUpvoteRepository,
                reportMapper,
                fileReferenceCleanupService,
                taskRepository,
                null,
                eventPublisher
        );
    }

    @Test
    void createReportDefaultsStatusPriorityAndUpvotes() {
        User user = user(UserRole.CITIZEN);

        CreateReportRequest request = new CreateReportRequest(
                "Broken street light",
                "The street light near the park is not working.",
                IssueCategory.STREET_LIGHT,
                10.762622,
                106.660172,
                "Near the park",
                "/uploads/report-before/before.jpg",
                null
        );

        when(reportRepository.save(org.mockito.ArgumentMatchers.any(Report.class))).thenAnswer(invocation -> {
            Report report = invocation.getArgument(0);
            report.setId(UUID.randomUUID());
            report.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
            report.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));
            return report;
        });

        ReportResponse response = reportService.createReport(request, user);

        ArgumentCaptor<Report> reportCaptor = ArgumentCaptor.forClass(Report.class);
        verify(reportRepository).save(reportCaptor.capture());
        assertThat(reportCaptor.getValue().getStatus()).isEqualTo(ReportStatus.SUBMITTED);
        assertThat(reportCaptor.getValue().getUpvoteCount()).isZero();
        assertThat(reportCaptor.getValue().getPriorityScore()).isZero();
        assertThat(reportCaptor.getValue().getAddressText()).isEqualTo("Near the park");
        assertThat(response.status()).isEqualTo(ReportStatus.SUBMITTED);
        assertThat(response.createdBy().id()).isEqualTo(user.getId());
        ArgumentCaptor<PriorityScoringRequestedEvent> eventCaptor = ArgumentCaptor.forClass(PriorityScoringRequestedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().reportId()).isEqualTo(response.id());
    }

    @Test
    void createReportRejectsNonCitizenUser() {
        CreateReportRequest request = new CreateReportRequest(
                "Pothole",
                "Large pothole in the right lane.",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                null,
                "/uploads/report-before/before.jpg",
                null
        );

        assertThatThrownBy(() -> reportService.createReport(request, user(UserRole.STAFF)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void overseerReportListSortsStoredPrioritiesWithoutScoring() {
        User creator = user(UserRole.CITIZEN);
        Report lowerPriority = reportFor(creator);
        lowerPriority.setId(UUID.randomUUID());
        lowerPriority.setCreatedAt(Instant.parse("2026-06-09T05:00:00Z"));
        lowerPriority.setUpdatedAt(Instant.parse("2026-06-09T05:00:00Z"));
        Report higherPriority = reportFor(creator);
        higherPriority.setId(UUID.randomUUID());
        higherPriority.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        higherPriority.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        lowerPriority.updatePriorityScore(28);
        higherPriority.updatePriorityScore(91);

        when(reportRepository.findAll(
                org.mockito.ArgumentMatchers.<Specification<Report>>any(),
                any(Sort.class)
        )).thenReturn(List.of(lowerPriority, higherPriority));

        ReportListResponse response = reportService.getReports(
                user(UserRole.OVERSEER),
                false,
                null,
                null
        );

        assertThat(response.reports())
                .extracting(ReportResponse::id)
                .containsExactly(higherPriority.getId(), lowerPriority.getId());
        assertThat(response.reports())
                .extracting(ReportResponse::priorityScore)
                .containsExactly(91, 28);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void citizenReportListDoesNotTriggerPriorityRecalculation() {
        when(reportRepository.findAll(
                org.mockito.ArgumentMatchers.<Specification<Report>>any(),
                any(Sort.class)
        )).thenReturn(List.of());

        reportService.getReports(user(UserRole.CITIZEN), false, null, null);

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void getReportsForMapRejectsInvalidBounds() {
        assertThatThrownBy(() -> reportService.getReportsForMap(11, 106, 10, 107, user(UserRole.OVERSEER)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("minLat must be less than or equal to maxLat");
    }

    @Test
    void submittedReportCanReplaceBeforePhoto() {
        UUID reportId = UUID.randomUUID();
        Report report = reportFor(user(UserRole.CITIZEN));
        report.setId(reportId);
        report.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        ReportResponse response = reportService.updateReport(
                reportId,
                new UpdateReportRequest(
                        "Updated pothole",
                        "Large pothole in the right lane.",
                        IssueCategory.ROAD_DAMAGE,
                        10.762622,
                        106.660172,
                        null,
                        "/uploads/report-before/replacement.png"
                ),
                report.getCreatedBy()
        );

        assertThat(response.beforePhotoUrl()).isEqualTo("/uploads/report-before/replacement.png");
        verify(eventPublisher).publishEvent(new PriorityScoringRequestedEvent(reportId));
    }

    @Test
    void fixedReportCannotReplaceBeforePhoto() {
        UUID reportId = UUID.randomUUID();
        Report report = reportFor(user(UserRole.CITIZEN));
        report.fix();

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> reportService.updateReport(
                reportId,
                new UpdateReportRequest(
                        "Updated pothole",
                        "Large pothole in the right lane.",
                        IssueCategory.ROAD_DAMAGE,
                        10.762622,
                        106.660172,
                        null,
                        "/uploads/report-before/replacement.png"
                ),
                user(UserRole.OVERSEER)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Before photo can only be replaced while report is SUBMITTED");
    }

    @Test
    void fixedReportCanBeUpdatedWhenBeforePhotoIsUnchanged() {
        UUID reportId = UUID.randomUUID();
        Report report = reportFor(user(UserRole.CITIZEN));
        report.setId(reportId);
        report.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.fix();

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        ReportResponse response = reportService.updateReport(
                reportId,
                new UpdateReportRequest(
                        "Updated pothole",
                        "Large pothole in the right lane.",
                        IssueCategory.ROAD_DAMAGE,
                        10.762622,
                        106.660172,
                        null,
                        report.getBeforePhotoUrl()
                ),
                user(UserRole.OVERSEER)
        );

        assertThat(response.beforePhotoUrl()).isEqualTo(report.getBeforePhotoUrl());
    }

    @Test
    void getReportsForMapReturnsSubmittedPinSummary() {
        User citizen = user(UserRole.CITIZEN);
        User otherCitizen = user(UserRole.CITIZEN);
        Report report = reportFor(otherCitizen);
        report.setId(UUID.randomUUID());

        when(reportRepository.findSubmittedWithinBounds(10.7, 106.6, 10.8, 106.8))
                .thenReturn(List.of(report));

        List<ReportMapPinResponse> response = reportService.getReportsForMap(
                10.7,
                106.6,
                10.8,
                106.8,
                citizen
        );

        assertThat(response).hasSize(1);
        assertThat(response.get(0).id()).isEqualTo(report.getId());
        assertThat(response.get(0).title()).isEqualTo("Pothole");
        assertThat(response.get(0).status()).isEqualTo(ReportStatus.SUBMITTED);
        verify(reportRepository).findSubmittedWithinBounds(10.7, 106.6, 10.8, 106.8);
    }

    @Test
    void getReportsForMapReturnsAllPinsForOverseer() {
        User overseer = user(UserRole.OVERSEER);
        User otherCitizen = user(UserRole.CITIZEN);
        Report report = reportFor(otherCitizen);
        report.setId(UUID.randomUUID());

        when(reportRepository.findWithinBounds(10.7, 106.6, 10.8, 106.8))
                .thenReturn(List.of(report));

        List<ReportMapPinResponse> response = reportService.getReportsForMap(
                10.7,
                106.6,
                10.8,
                106.8,
                overseer
        );

        assertThat(response).hasSize(1);
        assertThat(response.get(0).id()).isEqualTo(report.getId());
        assertThat(response.get(0).title()).isEqualTo("Pothole");
        verify(reportRepository).findWithinBounds(10.7, 106.6, 10.8, 106.8);
    }

    @Test
    void citizenCanViewAnotherUsersSubmittedReport() {
        UUID reportId = UUID.randomUUID();
        User otherCitizen = user(UserRole.CITIZEN);
        Report report = reportFor(otherCitizen);
        report.setId(reportId);
        report.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        ReportResponse response = reportService.getReport(reportId, user(UserRole.CITIZEN));

        assertThat(response.id()).isEqualTo(reportId);
        assertThat(response.status()).isEqualTo(ReportStatus.SUBMITTED);
        assertThat(response.createdBy().id()).isEqualTo(otherCitizen.getId());
    }

    @Test
    void citizenCannotViewAnotherUsersNonSubmittedReport() {
        UUID reportId = UUID.randomUUID();
        Report report = reportFor(user(UserRole.CITIZEN));
        report.fix();

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> reportService.getReport(reportId, user(UserRole.CITIZEN)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void overseerCanFixReport() {
        UUID reportId = UUID.randomUUID();
        Report report = reportFor(user(UserRole.CITIZEN));
        report.setId(reportId);
        report.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        ReportResponse response = reportService.fixReport(reportId, user(UserRole.OVERSEER));

        assertThat(report.getStatus()).isEqualTo(ReportStatus.FIXED);
        assertThat(response.status()).isEqualTo(ReportStatus.FIXED);
    }

    @Test
    void citizenCannotFixReport() {
        UUID reportId = UUID.randomUUID();

        assertThatThrownBy(() -> reportService.fixReport(reportId, user(UserRole.CITIZEN)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void upvoteReportUpdatesCountWithoutOverwritingAiPriority() {
        UUID reportId = UUID.randomUUID();
        User currentUser = user(UserRole.CITIZEN);
        Report report = reportFor(user(UserRole.CITIZEN));
        report.setId(reportId);
        report.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.updatePriorityScore(64);

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));
        when(reportUpvoteRepository.insertIfAbsent(reportId, currentUser.getId())).thenReturn(1);
        when(reportUpvoteRepository.countByReport_Id(reportId)).thenReturn(1L);

        ReportUpvoteResponse response = reportService.upvoteReport(reportId, currentUser);

        verify(reportUpvoteRepository).insertIfAbsent(reportId, currentUser.getId());
        verify(eventPublisher).publishEvent(new PriorityScoringRequestedEvent(reportId));
        assertThat(response.upvoteCount()).isEqualTo(1);
        assertThat(response.priorityScore()).isEqualTo(64);
        assertThat(response.hasUpvoted()).isTrue();
    }

    @Test
    void upvoteReportDoesNotDoubleCountSameUser() {
        UUID reportId = UUID.randomUUID();
        User currentUser = user(UserRole.CITIZEN);
        Report report = reportFor(user(UserRole.CITIZEN));
        report.setId(reportId);
        report.setCreatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.setUpdatedAt(Instant.parse("2026-06-08T05:00:00Z"));
        report.updatePriorityScore(52);

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));
        when(reportUpvoteRepository.insertIfAbsent(reportId, currentUser.getId())).thenReturn(0);
        when(reportUpvoteRepository.countByReport_Id(reportId)).thenReturn(2L);

        ReportUpvoteResponse response = reportService.upvoteReport(reportId, currentUser);

        verify(reportUpvoteRepository, never()).save(any(ReportUpvote.class));
        verifyNoInteractions(eventPublisher);
        assertThat(response.upvoteCount()).isEqualTo(2);
        assertThat(response.priorityScore()).isEqualTo(52);
        assertThat(response.hasUpvoted()).isTrue();
    }

    @Test
    void removeUpvoteUpdatesCountWithoutOverwritingAiPriority() {
        UUID reportId = UUID.randomUUID();
        User currentUser = user(UserRole.CITIZEN);
        Report report = reportFor(user(UserRole.CITIZEN));
        report.setId(reportId);
        report.updatePriorityScore(41);

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));
        when(reportUpvoteRepository.deleteByReport_IdAndUser_Id(reportId, currentUser.getId())).thenReturn(1L);
        when(reportUpvoteRepository.countByReport_Id(reportId)).thenReturn(0L);

        ReportUpvoteResponse response = reportService.removeUpvote(reportId, currentUser);

        verify(reportUpvoteRepository).deleteByReport_IdAndUser_Id(reportId, currentUser.getId());
        assertThat(response.upvoteCount()).isZero();
        assertThat(response.priorityScore()).isEqualTo(41);
        assertThat(response.hasUpvoted()).isFalse();
    }

    @Test
    void repeatedRemovalPublishesOnlyOneRecalculationAndReturnsPendingSnapshot() {
        var voter=user(UserRole.CITIZEN);var report=reportFor(user(UserRole.CITIZEN));report.setId(UUID.randomUUID());
        when(reportRepository.findById(report.getId())).thenReturn(Optional.of(report));
        when(reportUpvoteRepository.deleteByReport_IdAndUser_Id(report.getId(),voter.getId())).thenReturn(1L,0L);
        when(reportUpvoteRepository.countByReport_Id(report.getId())).thenReturn(0L);
        var response=reportService.removeUpvote(report.getId(),voter);
        reportService.removeUpvote(report.getId(),voter);
        assertThat(response.priorityCalculationStatus()).isEqualTo("PENDING");
        assertThat(report.getPriorityRevision()).isEqualTo(1);
        verify(eventPublisher,org.mockito.Mockito.times(1)).publishEvent(new PriorityScoringRequestedEvent(report.getId()));
    }

    @Test
    void upvoteReportRejectsSelfUpvote() {
        UUID reportId = UUID.randomUUID();
        User currentUser = user(UserRole.CITIZEN);
        Report report = reportFor(currentUser);
        report.setId(reportId);

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> reportService.upvoteReport(reportId, currentUser))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Creators cannot upvote their own reports");
    }

    @Test
    void upvoteReportRejectsCancelledReport() {
        UUID reportId = UUID.randomUUID();
        Report report = reportFor(user(UserRole.CITIZEN));
        report.cancel();

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> reportService.upvoteReport(reportId, user(UserRole.CITIZEN)))
                .isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class)
                .hasMessageContaining("Report is no longer open");
    }

    @Test
    void upvoteReportRejectsFixedReport() {
        UUID reportId = UUID.randomUUID();
        Report report = reportFor(user(UserRole.CITIZEN));
        report.fix();

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> reportService.upvoteReport(reportId, user(UserRole.CITIZEN)))
                .isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class)
                .hasMessageContaining("Report is no longer open");
    }

    @Test
    void upvoteReportAcceptsInProgressIdempotently() {
        var voter=user(UserRole.CITIZEN);var report=reportFor(user(UserRole.CITIZEN));report.setId(UUID.randomUUID());report.markInProgress();
        when(reportRepository.findById(report.getId())).thenReturn(Optional.of(report));
        when(reportUpvoteRepository.insertIfAbsent(report.getId(),voter.getId())).thenReturn(1,0);
        when(reportUpvoteRepository.countByReport_Id(report.getId())).thenReturn(1L);
        long revision=report.getPriorityRevision();
        assertThat(reportService.upvoteReport(report.getId(),voter).hasUpvoted()).isTrue();
        assertThat(reportService.upvoteReport(report.getId(),voter).upvoteCount()).isEqualTo(1);
        assertThat(report.getPriorityRevision()).isEqualTo(revision+1);
        assertThat(report.getStatus()).isEqualTo(ReportStatus.IN_PROGRESS);
    }

    @Test
    void citizenCannotCancelInProgressReport() {
        UUID reportId = UUID.randomUUID();
        User owner = user(UserRole.CITIZEN);
        Report report = reportFor(owner);
        report.markInProgress();

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> reportService.cancelReport(reportId, owner))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only unassigned submitted reports can be cancelled");
    }

    @Test
    void upvoteReportRejectsStaffUser() {
        assertThatThrownBy(() -> reportService.upvoteReport(UUID.randomUUID(), user(UserRole.STAFF)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only citizens can upvote reports");
    }

    @Test
    void removeUpvoteRejectsOverseerUser() {
        assertThatThrownBy(() -> reportService.removeUpvote(UUID.randomUUID(), user(UserRole.OVERSEER)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only citizens can remove report upvotes");
    }

    @Test
    void fixedReportIncludesStaffAssignedToItsLinkedTask() {
        User citizen = user(UserRole.CITIZEN);
        User staff = user(UserRole.STAFF);
        User overseer = user(UserRole.OVERSEER);
        UUID reportId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-07-21T08:00:00Z");

        Report report = reportFor(citizen);
        report.setId(reportId);
        report.setCreatedAt(timestamp);
        report.setUpdatedAt(timestamp);
        report.linkToTask(taskId);
        report.fix();

        Task task = new Task(
                "Repair pothole",
                "Repair the linked report",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                "Near the park",
                2,
                staff,
                overseer
        );

        when(reportRepository.findById(reportId)).thenReturn(Optional.of(report));
        when(taskRepository.findById(taskId)).thenReturn(Optional.of(task));

        ReportResponse response = reportService.getReport(reportId, citizen);

        assertThat(response.status()).isEqualTo(ReportStatus.FIXED);
        assertThat(response.assignedStaff()).isNotNull();
        assertThat(response.assignedStaff().id()).isEqualTo(staff.getId());
        assertThat(response.assignedStaff().displayName()).isEqualTo(staff.getDisplayName());
        assertThat(response.assignedStaff().role()).isEqualTo(UserRole.STAFF);
    }

    @Test
    void getReportThrowsWhenReportDoesNotExist() {
        UUID reportId = UUID.randomUUID();
        when(reportRepository.findById(reportId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> reportService.getReport(reportId, user(UserRole.OVERSEER)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Report not found");
    }

    private User user(UserRole role) {
        User user = new User(role.name().toLowerCase() + "@example.local", role.name(), "hash", role);
        user.setId(UUID.randomUUID());
        return user;
    }

    private Report reportFor(User user) {
        return new Report(
                "Pothole",
                "Large pothole in the right lane.",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                null,
                "/uploads/report-before/before.jpg",
                false,
                user
        );
    }
}
