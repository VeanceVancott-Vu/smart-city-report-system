package com.smartcity.reports.task.application;

import com.smartcity.reports.task.api.TaskListResponse;

import com.smartcity.reports.task.api.AssignTaskRequest;
import com.smartcity.reports.task.api.CompleteTaskRequest;
import com.smartcity.reports.task.api.CreateTaskRequest;
import com.smartcity.reports.task.api.DenyTaskRequest;
import com.smartcity.reports.task.api.TaskResponse;
import com.smartcity.reports.task.api.UpdateTaskRequest;
import com.smartcity.reports.task.domain.Task;
import com.smartcity.reports.task.domain.TaskStatus;
import com.smartcity.reports.task.persistence.TaskRepository;
import com.smartcity.reports.task.review.TaskSubmissionStore;
import com.smartcity.reports.files.application.FileReferenceCleanupService;

import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.persistence.UserRepository;
import com.smartcity.reports.user.domain.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-09T04:00:00Z");

    @Mock
    private TaskRepository taskRepository;

    @Mock
    private ReportRepository reportRepository;

    @Mock
    private UserRepository userRepository;

    @Mock private TaskSubmissionStore submissions;
    @Mock private FileReferenceCleanupService cleanup;

    private TaskService taskService;

    @BeforeEach
    void setUp() {
        taskService = new TaskService(
                taskRepository,
                reportRepository,
                userRepository,
                new TaskMapper(submissions),
                Clock.fixed(NOW, ZoneOffset.UTC),
                submissions, cleanup
        );
    }

    @Test
    void oldClientCannotCompleteWithoutRevision() {
        var staff=user(UserRole.STAFF);var overseer=user(UserRole.OVERSEER);
        var task=taskFor(overseer,staff);var id=UUID.randomUUID();task.setId(id);task.start(NOW);
        when(taskRepository.findByIdForUpdate(id)).thenReturn(Optional.of(task));
        assertThatThrownBy(()->taskService.completeTask(id,new CompleteTaskRequest("Done"),staff))
            .isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
        verify(submissions,never()).submit(any(),any());
    }

    @Test
    void oldClientCannotReplaceMembershipWithoutRevision() {
        var overseer=user(UserRole.OVERSEER);var task=taskFor(overseer,user(UserRole.STAFF));var id=UUID.randomUUID();task.setId(id);
        when(taskRepository.findByIdForUpdate(id)).thenReturn(Optional.of(task));
        var request=new UpdateTaskRequest("Updated","Description",IssueCategory.GARBAGE,16.0,108.0,null,1,null,List.of());
        assertThatThrownBy(()->taskService.updateTask(id,request,overseer))
            .isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
        verify(reportRepository,never()).findAllByIdForUpdate(any());
    }

    @Test
    void addingToAnInProgressTaskDoesNotRestartWorkAndRejectsStaleRevision() {
        var staff=user(UserRole.STAFF);var overseer=user(UserRole.OVERSEER);
        var task=taskFor(overseer,staff);var id=UUID.randomUUID();task.setId(id);task.start(NOW);
        var attempt=task.getWorkAttemptId();var report=reportFor(user(UserRole.CITIZEN));report.setId(UUID.randomUUID());
        report.updateAfterPhoto("/uploads/report-after/old-assignment.jpg");
        when(taskRepository.findByIdForUpdate(id)).thenReturn(Optional.of(task));
        when(reportRepository.findAllById(any())).thenReturn(List.of(report));
        when(reportRepository.findAllByIdForUpdate(any())).thenReturn(List.of(report));
        var result=taskService.addReports(id,List.of(report.getId()),0L,overseer);
        assertThat(result.membershipRevision()).isEqualTo(1);assertThat(result.workAttemptId()).isEqualTo(attempt);
        assertThat(report.getAfterPhotoUrl()).isNull();assertThat(report.getLinkedTaskId()).isEqualTo(id);
        assertThatThrownBy(()->taskService.addReports(id,List.of(report.getId()),0L,overseer))
            .isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
    }

    @Test
    void createTaskWithAssignedStaffSetsAssignedStatusAndLinksReports() {
        User overseer = user(UserRole.OVERSEER);
        User staff = user(UserRole.STAFF);
        Report report = reportFor(user(UserRole.CITIZEN));
        UUID taskId = UUID.randomUUID();
        report.setId(UUID.randomUUID());

        CreateTaskRequest request = new CreateTaskRequest(
                "Fix pothole",
                "Repair the pothole reported by citizens.",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                "District 1",
                4,
                staff.getId(),
                List.of(report.getId())
        );

        when(userRepository.findById(staff.getId())).thenReturn(Optional.of(staff));
        when(userRepository.getReferenceById(overseer.getId())).thenReturn(overseer);
        when(taskRepository.saveAndFlush(any(Task.class))).thenAnswer(invocation -> {
            Task task = invocation.getArgument(0);
            task.setId(taskId);
            task.setCreatedAt(NOW);
            task.setUpdatedAt(NOW);
            return task;
        });
        when(reportRepository.findAllById(any())).thenReturn(List.of(report));

        TaskResponse response = taskService.createTask(request, overseer);

        assertThat(response.status()).isEqualTo(TaskStatus.ASSIGNED);
        assertThat(response.assignedStaff().id()).isEqualTo(staff.getId());
        assertThat(response.reportIds()).containsExactly(report.getId());
        assertThat(report.getLinkedTaskId()).isEqualTo(taskId);
        assertThat(report.getStatus()).isEqualTo(ReportStatus.IN_PROGRESS);
    }

    @Test
    void createTaskRejectsReportAlreadyLinkedToAnotherTask() {
        User overseer = user(UserRole.OVERSEER);
        Report report = reportFor(user(UserRole.CITIZEN));
        UUID taskId = UUID.randomUUID();
        UUID existingTaskId = UUID.randomUUID();
        report.setId(UUID.randomUUID());
        report.linkToTask(existingTaskId);

        CreateTaskRequest request = new CreateTaskRequest(
                "Fix pothole",
                "Repair the pothole reported by citizens.",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                "District 1",
                4,
                null,
                List.of(report.getId())
        );

        when(userRepository.getReferenceById(overseer.getId())).thenReturn(overseer);
        when(taskRepository.saveAndFlush(any(Task.class))).thenAnswer(invocation -> {
            Task task = invocation.getArgument(0);
            task.setId(taskId);
            return task;
        });
        when(reportRepository.findAllById(any())).thenReturn(List.of(report));

        assertThatThrownBy(() -> taskService.createTask(request, overseer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Report is already linked to another task");
    }

    @Test
    void createTaskRejectsReportThatIsNoLongerSubmitted() {
        User overseer = user(UserRole.OVERSEER);
        Report report = reportFor(user(UserRole.CITIZEN));
        UUID taskId = UUID.randomUUID();
        report.setId(UUID.randomUUID());
        report.fix();

        CreateTaskRequest request = new CreateTaskRequest(
                "Fix pothole",
                "Repair the pothole reported by citizens.",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                "District 1",
                4,
                null,
                List.of(report.getId())
        );

        when(userRepository.getReferenceById(overseer.getId())).thenReturn(overseer);
        when(taskRepository.saveAndFlush(any(Task.class))).thenAnswer(invocation -> {
            Task task = invocation.getArgument(0);
            task.setId(taskId);
            return task;
        });
        when(reportRepository.findAllById(any())).thenReturn(List.of(report));

        assertThatThrownBy(() -> taskService.createTask(request, overseer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Only submitted reports can be linked to a task");
    }

    @Test
    void createTaskWithoutAssignedStaffDefaultsToNew() {
        User overseer = user(UserRole.OVERSEER);
        UUID taskId = UUID.randomUUID();
        CreateTaskRequest request = new CreateTaskRequest(
                "Review drainage issue",
                "Inspect the drainage issue before assignment.",
                IssueCategory.DRAINAGE,
                10.762622,
                106.660172,
                null,
                null,
                null,
                null
        );

        when(userRepository.getReferenceById(overseer.getId())).thenReturn(overseer);
        when(taskRepository.saveAndFlush(any(Task.class))).thenAnswer(invocation -> {
            Task task = invocation.getArgument(0);
            task.setId(taskId);
            task.setCreatedAt(NOW);
            task.setUpdatedAt(NOW);
            return task;
        });

        TaskResponse response = taskService.createTask(request, overseer);

        assertThat(response.status()).isEqualTo(TaskStatus.NEW);
        assertThat(response.assignedStaff()).isNull();
        assertThat(response.priorityScore()).isZero();
    }

    @Test
    void citizenCannotCreateTask() {
        CreateTaskRequest request = new CreateTaskRequest(
                "Review drainage issue",
                "Inspect the drainage issue before assignment.",
                IssueCategory.DRAINAGE,
                10.762622,
                106.660172,
                null,
                null,
                null,
                null
        );

        assertThatThrownBy(() -> taskService.createTask(request, user(UserRole.CITIZEN)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only overseers can manage tasks");
    }

    @Test
    void citizenCannotAccessTasks() {
        assertThatThrownBy(() -> taskService.getTasks(user(UserRole.CITIZEN)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void staffOnlyListsAssignedTasks() {
        User staff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), staff);
        task.setId(UUID.randomUUID());
        task.setCreatedAt(NOW);
        task.setUpdatedAt(NOW);

        when(taskRepository.findByAssignedStaff_IdOrderByCreatedAtDesc(staff.getId())).thenReturn(List.of(task));

        TaskListResponse response = taskService.getTasks(staff);

        assertThat(response.tasks()).hasSize(1);
        verify(taskRepository).findByAssignedStaff_IdOrderByCreatedAtDesc(staff.getId());
    }

    @Test
    void staffCanStartAssignedTask() {
        User staff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), staff);
        UUID taskId = UUID.randomUUID();
        task.setId(taskId);
        task.setCreatedAt(NOW);
        task.setUpdatedAt(NOW);

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.startTask(taskId, staff);

        assertThat(response.status()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(response.startedAt()).isEqualTo(NOW);
    }

    @Test
    void staffCanRestartDeniedTask() {
        User overseer = user(UserRole.OVERSEER);
        User staff = user(UserRole.STAFF);
        Task task = taskFor(overseer, staff);
        UUID taskId = UUID.randomUUID();
        task.setId(taskId);
        task.setCreatedAt(NOW);
        task.setUpdatedAt(NOW);
        task.start(NOW.minusSeconds(180));
        task.complete(NOW.minusSeconds(120), "First attempt");
        task.deny(NOW.minusSeconds(60), "Repair the damaged edge too");

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.startTask(taskId, staff);

        assertThat(response.status()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(response.description()).isEqualTo("Repair the pothole reported by citizens.");
        assertThat(response.denialReason()).isEqualTo("Repair the damaged edge too");
        assertThat(response.startedAt()).isEqualTo(NOW);
        assertThat(response.submittedAt()).isNull();
        assertThat(response.reviewedAt()).isNull();
    }

    @Test
    void staffCanCompleteOwnInProgressTask() {
        User staff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), staff);
        UUID taskId = UUID.randomUUID();
        task.setId(taskId);
        task.setCreatedAt(NOW);
        task.setUpdatedAt(NOW);
        task.start(NOW.minusSeconds(60));

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.completeTask(
                taskId,
                new CompleteTaskRequest("Done", null, 0L),
                staff
        );

        assertThat(response.status()).isEqualTo(TaskStatus.DONE);
        assertThat(response.submittedAt()).isEqualTo(NOW);
        assertThat(response.staffNote()).isEqualTo("Done");
        assertThat(response.aiConfidenceScore()).isNull();
        assertThat(response.aiDecision()).isNull();
        verify(submissions).submit(task, NOW);
    }

    @Test
    void duplicateCompletionCreatesOnlyOneSubmission() {
        User staff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), staff);
        UUID taskId = UUID.randomUUID();
        task.setId(taskId);
        task.start(NOW.minusSeconds(60));
        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));
        when(submissions.latestId(taskId)).thenReturn(null, UUID.randomUUID());
        var request = new CompleteTaskRequest("Done", task.getWorkAttemptId(), task.getMembershipRevision());

        assertThat(taskService.completeTask(taskId, request, staff).status()).isEqualTo(TaskStatus.DONE);
        assertThat(taskService.completeTask(taskId, request, staff).status()).isEqualTo(TaskStatus.DONE);
        verify(submissions, times(1)).submit(task, NOW);
    }

    @Test
    void cannotApproveOrDenyAnOlderSubmission() {
        User overseer = user(UserRole.OVERSEER);
        Task task = taskFor(overseer, user(UserRole.STAFF));
        UUID taskId = UUID.randomUUID();
        task.setId(taskId);
        task.start(NOW.minusSeconds(120));
        task.complete(NOW.minusSeconds(60), "Done");
        UUID oldSubmission = UUID.randomUUID();
        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));
        when(submissions.latestId(taskId)).thenReturn(UUID.randomUUID());

        assertThatThrownBy(() -> taskService.approveTask(taskId, oldSubmission, overseer))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Submission changed");
        assertThatThrownBy(() -> taskService.denyTask(taskId, new DenyTaskRequest("Redo"), oldSubmission, overseer))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Submission changed");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DONE);
    }

    @Test
    void reworkClearsAfterPhotosAndRejectsDelayedCompletion() {
        User staff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), staff);
        UUID taskId = UUID.randomUUID();
        task.setId(taskId);
        Report report = reportFor(user(UserRole.CITIZEN));
        report.setId(UUID.randomUUID());
        report.updateAfterPhoto("/uploads/report-after/old.jpg");
        task.linkReport(report);
        task.start(NOW.minusSeconds(180));
        UUID oldAttempt = task.getWorkAttemptId();
        task.complete(NOW.minusSeconds(120), "Done");
        task.deny(NOW.minusSeconds(60), "Redo");
        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));
        when(submissions.latestId(taskId)).thenReturn(UUID.randomUUID());

        TaskResponse restarted = taskService.startTask(taskId, staff);
        assertThat(restarted.workAttemptId()).isNotEqualTo(oldAttempt);
        assertThat(report.getAfterPhotoUrl()).isNull();
        assertThatThrownBy(() -> taskService.completeTask(taskId, new CompleteTaskRequest(null, oldAttempt, task.getMembershipRevision()), staff))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Work attempt changed");
        assertThatThrownBy(() -> taskService.completeTask(taskId,
                new CompleteTaskRequest(null, restarted.workAttemptId(), restarted.membershipRevision()), staff))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("after photo");
        verify(submissions, never()).submit(any(), any());
    }

    @Test
    void completeTaskAllowsEmptyStaffNoteWithMembershipRevision() {
        User staff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), staff);
        UUID taskId = UUID.randomUUID();
        task.start(NOW.minusSeconds(60));

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.completeTask(taskId, new CompleteTaskRequest(null, null, 0L), staff);

        assertThat(response.status()).isEqualTo(TaskStatus.DONE);
        assertThat(response.staffNote()).isNull();
    }

    @Test
    void completeTaskRequiresAssignedStaff() {
        User assignedStaff = user(UserRole.STAFF);
        User otherStaff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), assignedStaff);
        UUID taskId = UUID.randomUUID();
        task.start(NOW.minusSeconds(60));

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.completeTask(
                taskId,
                new CompleteTaskRequest("Done", null, 0L),
                otherStaff
        ))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Task is not assigned to this staff user");
    }

    @Test
    void completeTaskRequiresInProgressStatus() {
        User staff = user(UserRole.STAFF);
        Task task = taskFor(user(UserRole.OVERSEER), staff);
        UUID taskId = UUID.randomUUID();

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.completeTask(
                taskId,
                new CompleteTaskRequest("Done", null, 0L),
                staff
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only in-progress tasks can be completed");
    }

    @Test
    void closeApprovedTaskKeepsRelatedReportsFixed() {
        User overseer = user(UserRole.OVERSEER);
        User staff = user(UserRole.STAFF);
        Report report = reportFor(user(UserRole.CITIZEN));
        Task task = taskFor(overseer, staff);
        UUID taskId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        task.setId(taskId);
        task.setCreatedAt(NOW);
        task.setUpdatedAt(NOW);
        report.setId(reportId);
        task.linkReport(report);
        report.linkToTask(taskId);
        task.approve(NOW.minusSeconds(60));
        report.fix();

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.closeTask(taskId, overseer);

        assertThat(response.status()).isEqualTo(TaskStatus.CLOSED);
        assertThat(response.closedAt()).isEqualTo(NOW);
        assertThat(report.getStatus()).isEqualTo(ReportStatus.FIXED);
    }

    @Test
    void overseerCanApproveDoneTaskAndFixesLinkedReports() {
        User overseer = user(UserRole.OVERSEER);
        User staff = user(UserRole.STAFF);
        Task task = taskFor(overseer, staff);
        Report report = reportFor(user(UserRole.CITIZEN));
        UUID taskId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        task.setId(taskId);
        task.setCreatedAt(NOW);
        task.setUpdatedAt(NOW);
        report.setId(reportId);
        task.linkReport(report);
        report.linkToTask(taskId);
        task.start(NOW.minusSeconds(120));
        task.complete(NOW.minusSeconds(60), "Done");
        assertThat(report.getStatus()).isEqualTo(ReportStatus.IN_PROGRESS);

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.approveTask(taskId, null, overseer);

        assertThat(response.status()).isEqualTo(TaskStatus.APPROVED);
        assertThat(response.reviewedAt()).isEqualTo(NOW);
        assertThat(response.reportIds()).containsExactly(reportId);
        assertThat(report.getStatus()).isEqualTo(ReportStatus.FIXED);
    }

    @Test
    void overseerCanDenyDoneTaskWithoutFixingLinkedReport() {
        User overseer = user(UserRole.OVERSEER);
        User staff = user(UserRole.STAFF);
        Task task = taskFor(overseer, staff);
        Report report = reportFor(user(UserRole.CITIZEN));
        UUID taskId = UUID.randomUUID();
        task.setId(taskId);
        task.setCreatedAt(NOW);
        task.setUpdatedAt(NOW);
        report.setId(UUID.randomUUID());
        task.linkReport(report);
        report.linkToTask(taskId);
        task.start(NOW.minusSeconds(120));
        task.complete(NOW.minusSeconds(60), "Done");

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.denyTask(
                taskId,
                new DenyTaskRequest("  Repair the damaged edge too  "),
                null, overseer
        );

        assertThat(response.status()).isEqualTo(TaskStatus.DENIED);
        assertThat(response.description()).isEqualTo("Repair the pothole reported by citizens.");
        assertThat(response.denialReason()).isEqualTo("Repair the damaged edge too");
        assertThat(response.reviewedAt()).isEqualTo(NOW);
        assertThat(report.getStatus()).isEqualTo(ReportStatus.IN_PROGRESS);
        assertThat(report.getLinkedTaskId()).isEqualTo(taskId);
    }

    @Test
    void denyTaskRequiresDoneOrPendingReviewStatus() {
        User overseer = user(UserRole.OVERSEER);
        Task task = taskFor(overseer, null);
        UUID taskId = UUID.randomUUID();

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.denyTask(
                taskId,
                new DenyTaskRequest("Needs more work"),
                null, overseer
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only done or pending-review tasks can be denied");
    }

    @Test
    void approveTaskRequiresDoneOrPendingReviewStatus() {
        User overseer = user(UserRole.OVERSEER);
        Task task = taskFor(overseer, null);
        UUID taskId = UUID.randomUUID();

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.approveTask(taskId, null, overseer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only done or pending-review tasks can be approved");
    }

    @Test
    void deletionPreservesTaskWithAssignmentHistory() {
        User overseer = user(UserRole.OVERSEER);
        User staff = user(UserRole.STAFF);
        Report report = reportFor(user(UserRole.CITIZEN));
        Task task = taskFor(overseer, staff);
        UUID taskId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        task.setId(taskId);
        report.setId(reportId);
        task.linkReport(report);
        report.linkToTask(taskId);

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.deleteTask(taskId, overseer)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("history");
        assertThat(task.getReports()).contains(report);
        assertThat(report.getLinkedTaskId()).isEqualTo(taskId);
        verify(taskRepository,never()).delete(any());
    }

    @Test
    void overseerCannotDeleteTaskAwaitingReview() {
        User overseer = user(UserRole.OVERSEER);
        User staff = user(UserRole.STAFF);
        Task task = taskFor(overseer, staff);
        UUID taskId = UUID.randomUUID();
        task.start(NOW.minusSeconds(120));
        task.complete(NOW.minusSeconds(60), "Done");

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.deleteTask(taskId, overseer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only new, assigned, or in-progress tasks can be deleted");
    }

    @Test
    void staffCannotDeleteTask() {
        assertThatThrownBy(() -> taskService.deleteTask(UUID.randomUUID(), user(UserRole.STAFF)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only overseers can manage tasks");
    }
    @Test
    void staffCannotCloseTask() {
        assertThatThrownBy(() -> taskService.closeTask(UUID.randomUUID(), user(UserRole.STAFF)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only overseers can manage tasks");
    }

    @Test
    void assignTaskRequiresStaffRole() {
        User overseer = user(UserRole.OVERSEER);
        User citizen = user(UserRole.CITIZEN);
        UUID taskId = UUID.randomUUID();
        Task task = taskFor(overseer, null);

        when(taskRepository.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));
        when(userRepository.findById(citizen.getId())).thenReturn(Optional.of(citizen));

        assertThatThrownBy(() -> taskService.assignTask(taskId, new AssignTaskRequest(citizen.getId()), overseer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Assigned user must have STAFF role");
    }

    private User user(UserRole role) {
        User user = new User(role.name().toLowerCase() + "@example.local", role.name(), "hash", role);
        user.setId(UUID.randomUUID());
        return user;
    }

    @Test
    void cancellationReopensOnlyCurrentInProgressReportsAndPreservesHistory() {
        User overseer=user(UserRole.OVERSEER);var task=taskFor(overseer,user(UserRole.STAFF));task.setId(UUID.randomUUID());
        var current=reportFor(user(UserRole.CITIZEN));current.setId(UUID.randomUUID());current.linkToTask(task.getId());task.linkReport(current);
        var fixed=reportFor(user(UserRole.CITIZEN));fixed.setId(UUID.randomUUID());fixed.linkToTask(task.getId());fixed.fix();task.linkReport(fixed);
        var reassigned=reportFor(user(UserRole.CITIZEN));reassigned.setId(UUID.randomUUID());UUID newer=UUID.randomUUID();reassigned.linkToTask(newer);task.linkReport(reassigned);
        when(taskRepository.findByIdForUpdate(task.getId())).thenReturn(Optional.of(task));
        taskService.cancelTask(task.getId(),overseer);taskService.cancelTask(task.getId(),overseer);
        assertThat(current.getStatus()).isEqualTo(ReportStatus.SUBMITTED);assertThat(current.getLinkedTaskId()).isNull();
        assertThat(fixed.getStatus()).isEqualTo(ReportStatus.FIXED);assertThat(reassigned.getLinkedTaskId()).isEqualTo(newer);
        assertThat(task.getReports()).isEmpty();assertThat(task.getStatus()).isEqualTo(TaskStatus.CANCELLED);
        verify(submissions,times(3)).unlinked(any(),any(),any(),org.mockito.ArgumentMatchers.eq("TASK_CANCELLED"),any());
    }
    @Test
    void cannotCancelTaskAwaitingReviewOrAlreadyApproved() {
        var overseer=user(UserRole.OVERSEER);var task=taskFor(overseer,user(UserRole.STAFF));task.setId(UUID.randomUUID());task.start(NOW);task.complete(NOW,"done");
        when(taskRepository.findByIdForUpdate(task.getId())).thenReturn(Optional.of(task));
        assertThatThrownBy(()->taskService.cancelTask(task.getId(),overseer)).isInstanceOf(IllegalArgumentException.class);
        task.approve(NOW);
        assertThatThrownBy(()->taskService.cancelTask(task.getId(),overseer)).isInstanceOf(IllegalArgumentException.class);
    }

    private Task taskFor(User overseer, User staff) {
        return new Task(
                "Fix pothole",
                "Repair the pothole reported by citizens.",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                "District 1",
                4,
                staff,
                overseer
        );
    }

    private Report reportFor(User user) {
        return new Report(
                "Pothole",
                "Large pothole in the right lane.",
                IssueCategory.ROAD_DAMAGE,
                10.762622,
                106.660172,
                "District 1",
                null,
                false,
                user
        );
    }
}
