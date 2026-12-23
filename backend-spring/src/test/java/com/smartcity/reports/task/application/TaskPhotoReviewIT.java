package com.smartcity.reports.task.application;

import com.smartcity.reports.files.application.FileStorageService;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.api.UpdateReportAfterPhotoRequest;
import com.smartcity.reports.report.application.ReportService;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.task.api.CompleteTaskRequest;
import com.smartcity.reports.task.api.CreateTaskRequest;
import com.smartcity.reports.task.api.DenyTaskRequest;
import com.smartcity.reports.task.domain.TaskStatus;
import com.smartcity.reports.task.review.PhotoAssessment;
import com.smartcity.reports.task.review.PhotoReviewClient;
import com.smartcity.reports.task.review.PhotoReviewWorker;
import com.smartcity.reports.task.review.TaskSubmission;
import com.smartcity.reports.task.review.TaskSubmissionStore;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import com.smartcity.reports.user.persistence.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "app.photo-review.enabled=true")
@ActiveProfiles("postgis-test")
@Transactional
class TaskPhotoReviewIT {
    @Autowired private TaskService tasks;
    @Autowired private ReportService reports;
    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository users;
    @Autowired private TaskSubmissionStore submissions;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockBean private PhotoReviewWorker scheduledWorker;
    @MockBean private FileStorageService files;
    @MockBean private PhotoReviewClient client;

    @Test
    void snapshotsMultiplePairsAndKeepsManualReviewIndependentAcrossRounds() throws Exception {
        User citizen = user(UserRole.CITIZEN);
        User staff = user(UserRole.STAFF);
        User overseer = user(UserRole.OVERSEER);
        Report first = report(citizen, "First", "before-one");
        Report second = report(citizen, "Second", "before-two");
        UUID taskId = tasks.createTask(new CreateTaskRequest("Clean street", "Collect trash",
                IssueCategory.GARBAGE, 16.0, 108.0, null, 1, staff.getId(),
                List.of(first.getId(), second.getId())), overseer).id();
        var started = tasks.startTask(taskId, staff);
        var firstAfter = attach(first, "old-one", staff);
        var secondAfter = attach(second, "old-two", staff);
        var request = new CompleteTaskRequest("First attempt", started.workAttemptId(), started.membershipRevision());
        var completed = tasks.completeTask(taskId, request, staff);
        assertThat(completed.status()).isEqualTo(TaskStatus.DONE);
        TaskSubmission roundOne = completed.submissions().get(0);
        assertThat(roundOne.getAiStatus()).isEqualTo("PENDING");
        assertThat(roundOne.photos()).hasSize(2).allSatisfy(pair -> {
            Map<UUID, String> expected = Map.of(first.getId(), firstAfter, second.getId(), secondAfter);
            assertThat(pair.afterPhotoUrl()).isEqualTo(expected.get(pair.reportId()));
            assertThat(pair.beforePhotoUrl()).isEqualTo(pair.reportId().equals(first.getId())
                    ? first.getBeforePhotoUrl() : second.getBeforePhotoUrl());
        });
        assertThat(tasks.completeTask(taskId, request, staff).submissions()).hasSize(1);
        assertThatThrownBy(() -> attach(first, "locked", staff)).hasMessageContaining("in progress");

        // Finish one job, keep another in flight when the overseer requests rework.
        var pass = new PhotoAssessment.Criterion(PhotoAssessment.Outcome.PASS, "Clear");
        var good = new PhotoAssessment("mock-model", pass, pass, pass);
        when(client.assess(any())).thenReturn(good);
        var worker = new PhotoReviewWorker(submissions, client, true);
        worker.processNext();
        verify(client).assess(any());
        assertThat(tasks.getTask(taskId, overseer).status()).isEqualTo(TaskStatus.DONE);
        var oldJob = submissions.claim().orElseThrow();
        assertThat(submissions.claim()).isEmpty();
        var denied = tasks.denyTask(taskId, new DenyTaskRequest("Collect remaining waste"), roundOne.id(), overseer);
        assertThat(denied.description()).isEqualTo("Collect trash");
        assertThat(denied.denialReason()).isEqualTo("Collect remaining waste");
        var restarted = tasks.startTask(taskId, staff);
        assertThat(reportRepository.findById(first.getId()).orElseThrow().getAfterPhotoUrl()).isNull();
        verify(files, never()).delete(firstAfter);
        verify(files, never()).delete(secondAfter);
        var newAfter = attach(first, "new-one", staff);
        attach(second, "new-two", staff);
        var resubmitted = tasks.completeTask(taskId, new CompleteTaskRequest("Second attempt", restarted.workAttemptId(), started.membershipRevision()), staff);
        assertThat(resubmitted.submissions()).hasSize(2);
        UUID currentId = resubmitted.submissions().get(0).id();

        // An old result can only address its own immutable submission and report.
        submissions.complete(oldJob, good);
        var current = tasks.getTask(taskId, overseer).submissions().get(0);
        assertThat(current.id()).isEqualTo(currentId);
        assertThat(current.getAiStatus()).isEqualTo("PENDING");
        assertThat(current.photos()).anySatisfy(pair -> assertThat(pair.afterPhotoUrl()).isEqualTo(newAfter));
        assertThatThrownBy(() -> tasks.approveTask(taskId, roundOne.id(), overseer))
                .hasMessageContaining("Submission changed");
        when(client.assess(any())).thenThrow(new IOException("provider unavailable"));
        worker.processNext();
        // Simulate the retry clock without sleeping and exercise the bounded attempts.
        for (int i = 0; i < 5; i++) {
            jdbc.update("UPDATE task_submission_photos SET available_at=NOW() WHERE submission_id=? AND ai_status='PENDING'", currentId);
            worker.processNext();
        }
        assertThat(tasks.getTask(taskId, overseer).submissions().get(0).getAiStatus()).isEqualTo("FAILED");
        assertThat(tasks.approveTask(taskId, currentId, overseer).status()).isEqualTo(TaskStatus.APPROVED);
        assertThat(reportRepository.findById(first.getId()).orElseThrow().getStatus()).isEqualTo(ReportStatus.FIXED);
        assertThat(reportRepository.findById(second.getId()).orElseThrow().getStatus()).isEqualTo(ReportStatus.FIXED);
        assertThat(tasks.closeTask(taskId, overseer).status()).isEqualTo(TaskStatus.CLOSED);
    }

    @Test
    void workerOnlySeesCommittedJobsAndExpiredClaimCannotOverwriteNewClaim() throws Exception {
        User citizen = user(UserRole.CITIZEN);
        User staff = user(UserRole.STAFF);
        User overseer = user(UserRole.OVERSEER);
        Report report = report(citizen, "Lease test", UUID.randomUUID().toString());
        UUID taskId = tasks.createTask(new CreateTaskRequest("Lease test", "Collect trash",
                IssueCategory.GARBAGE, 16.0, 108.0, null, 1, staff.getId(), List.of(report.getId())), overseer).id();
        var started = tasks.startTask(taskId, staff);
        attach(report, UUID.randomUUID().toString(), staff);
        var done = tasks.completeTask(taskId, new CompleteTaskRequest("Done", started.workAttemptId(), started.membershipRevision()), staff);
        UUID submissionId = done.submissions().get(0).id();
        var separate = new TransactionTemplate(transactionManager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var beforeCommit = separate.execute(status -> submissions.claim());
        assertThat(beforeCommit).isEmpty();

        TestTransaction.flagForCommit();
        TestTransaction.end();
        try {
            var old = submissions.claim().orElseThrow();
            assertThat(old.submissionId()).isEqualTo(submissionId);
            assertThat(submissions.claim()).isEmpty();
            jdbc.update("UPDATE task_submission_photos SET available_at=NOW() WHERE submission_id=?", submissionId);
            var replacement = submissions.claim().orElseThrow();
            assertThat(replacement.token()).isNotEqualTo(old.token());
            var pass = new PhotoAssessment.Criterion(PhotoAssessment.Outcome.PASS, "Clear");
            var assessment = new PhotoAssessment("mock-model", pass, pass, pass);
            submissions.complete(old, assessment);
            assertThat(tasks.getTask(taskId, overseer).submissions().get(0).getAiStatus()).isEqualTo("RUNNING");
            submissions.complete(replacement, assessment);
            assertThat(tasks.getTask(taskId, overseer).submissions().get(0).getReviewPriority()).isEqualTo("LOW");
            assertThat(tasks.getTask(taskId, overseer).status()).isEqualTo(TaskStatus.DONE);
        } finally {
            jdbc.update("UPDATE reports SET linked_task_id=NULL WHERE id=?", report.getId());
            jdbc.update("DELETE FROM task_report_assignments WHERE task_id=?", taskId);
            jdbc.update("DELETE FROM tasks WHERE id=?", taskId);
            jdbc.update("DELETE FROM reports WHERE id=?", report.getId());
            jdbc.update("DELETE FROM file_metadata WHERE uploaded_by_user_id IN (?,?,?)", citizen.getId(), staff.getId(), overseer.getId());
            jdbc.update("DELETE FROM users WHERE id IN (?,?,?)", citizen.getId(), staff.getId(), overseer.getId());
        }
    }

    private String attach(Report report, String name, User staff) {
        String url = "/uploads/report-after/" + name + ".jpg";
        jdbc.update("INSERT INTO file_metadata(id,storage_key,original_filename,content_type,size_bytes,uploaded_by_user_id,created_at) VALUES(?,?,?,'image/jpeg',3,?,clock_timestamp())",UUID.randomUUID(),url.substring(9),name,staff.getId());
        reports.updateAfterPhoto(report.getId(), new UpdateReportAfterPhotoRequest(url), staff);
        return url;
    }

    private Report report(User citizen, String title, String name) {
        return reportRepository.saveAndFlush(new Report(title, "Waste", IssueCategory.GARBAGE,
                16.0, 108.0, null, "/uploads/report-before/" + name + ".jpg", false, citizen));
    }

    private User user(UserRole role) {
        return users.saveAndFlush(new User(UUID.randomUUID() + "@test.local", role.name(), "hash", role));
    }
}
