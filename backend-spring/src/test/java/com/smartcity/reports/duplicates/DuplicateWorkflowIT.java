package com.smartcity.reports.duplicates;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.files.application.*;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.api.*;
import com.smartcity.reports.report.application.*;
import com.smartcity.reports.report.domain.*;
import com.smartcity.reports.report.persistence.*;
import com.smartcity.reports.task.api.*;
import com.smartcity.reports.task.application.TaskService;
import com.smartcity.reports.task.review.PhotoReviewWorker;
import com.smartcity.reports.priority.application.PriorityScoringService;
import com.smartcity.reports.user.domain.*;
import com.smartcity.reports.user.persistence.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Requires a dedicated PostGIS test database; provider and filesystem are mocked. */
@SpringBootTest(properties={"app.duplicates.enabled=true","app.duplicates.max-candidates=2","app.duplicates.display-limit=2"})
@ActiveProfiles("postgis-test")
class DuplicateWorkflowIT {
    @Autowired DuplicateService duplicates; @Autowired ReportService reports; @Autowired PublicReportService publicReports;
    @Autowired ReportRepository reportRepo; @Autowired UserRepository users; @Autowired TaskService tasks;
    @Autowired FileAccessService files; @Autowired DraftFileCleanup cleanup; @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json; @Autowired org.springframework.transaction.PlatformTransactionManager manager;
    @MockBean DuplicateClient client; @MockBean FileStorageService storage;
    @MockBean PhotoReviewWorker worker; @MockBean PriorityScoringService priority;
    User user(UserRole role){return users.saveAndFlush(new User(UUID.randomUUID()+"@test.local",role.name(),"test-hash",role));}
    String photo(User user,String kind){String key=kind+"/"+UUID.randomUUID()+".jpg";
        jdbc.update("INSERT INTO file_metadata(id,storage_key,original_filename,content_type,size_bytes,uploaded_by_user_id,created_at) VALUES(?,?,?,'image/jpeg',3,?,clock_timestamp())",UUID.randomUUID(),key,"test.jpg",user.getId());return "/uploads/"+key;}
    CreateReportRequest draft(User user,UUID key,UUID check){return new CreateReportRequest("Hố ga hỏng","Nắp hố ga trước chợ bị vỡ",IssueCategory.DRAINAGE,16.0,108.0,null,photo(user,"report-before"),true,check,key);}
    Report report(User owner,double lat,double lng){return reportRepo.saveAndFlush(new Report("Nắp ga","Vỡ",IssueCategory.OTHER,lat,lng,null,photo(owner,"report-before"),true,owner));}
    @Test @Transactional void sqlBoundsOldReportsPrivacyAndConfirmations() {
        var owner=user(UserRole.CITIZEN);var voter=user(UserRole.CITIZEN);
        var nearby=report(owner,16,108);var far=report(owner,17,109);var closed=report(owner,16,108);closed.fix();reportRepo.flush();
        jdbc.update("UPDATE reports SET created_at='2020-01-01' WHERE id=?",nearby.getId());
        var candidates=publicReports.candidates(16,108,"DRAINAGE",200,20);
        assertThat(candidates).extracting(PublicReportService.Candidate::id).contains(nearby.getId()).doesNotContain(far.getId(),closed.getId());
        assertThat(publicReports.get(nearby.getId(),voter)).doesNotContainKeys("createdBy","assignedStaff","priorityConfirmedBy","priorityOverrideReason");
        reports.upvoteReport(nearby.getId(),voter);reports.upvoteReport(nearby.getId(),voter);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_upvotes WHERE report_id=?",Long.class,nearby.getId())).isEqualTo(1);
        assertThatThrownBy(()->reports.upvoteReport(nearby.getId(),owner)).hasMessageContaining("own");
        nearby.fix();reportRepo.flush();
        assertThat(publicReports.confirmed(voter,0)).anySatisfy(r->assertThat(r.get("status")).isEqualTo("FIXED"));
        assertThatThrownBy(()->reports.upvoteReport(nearby.getId(),voter)).isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
    }
    @Test @Transactional void sessionBindingExpiryRetryAndDecisionHistory() throws Exception {
        var owner=user(UserRole.CITIZEN);var citizen=user(UserRole.CITIZEN);var other=user(UserRole.CITIZEN);var overseer=user(UserRole.OVERSEER);
        var candidate=report(owner,16,108);var draft=draft(citizen,UUID.randomUUID(),null);
        when(client.compare(any(),any())).thenReturn(json.readTree("{\"status\":\"MATCHES\",\"model\":\"mock\",\"matches\":[{\"id\":\""+candidate.getId()+"\",\"reason\":\"Cùng nắp ga\"}]}"));
        var result=duplicates.check(draft,1,citizen);UUID check=(UUID)result.get("checkId");
        var checked=new CreateReportRequest(draft.title(),draft.description(),draft.category(),draft.latitude(),draft.longitude(),draft.addressText(),draft.beforePhotoUrl(),true,check,draft.requestKey());
        var created=reports.createReport(checked,citizen);var retry=reports.createReport(checked,citizen);
        assertThat(retry.id()).isEqualTo(created.id());assertThat(duplicates.relations(overseer,0)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_upvotes WHERE report_id=?",Long.class,candidate.getId())).isZero();
        var relation=duplicates.relations(overseer,0).get(0);UUID id=(UUID)relation.get("id");
        duplicates.decide(id,0,"SAME_INCIDENT","Cùng vật thể",overseer);
        assertThatThrownBy(()->duplicates.decide(id,0,"DIFFERENT_INCIDENT","Stale",overseer)).isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
        assertThat((List<?>)duplicates.detail(id,overseer).get("history")).hasSize(1);
        var forged=draft(other,UUID.randomUUID(),check);reports.createReport(forged,other);
        assertThat(duplicates.relations(overseer,0)).hasSize(1);
        jdbc.update("UPDATE duplicate_checks SET expires_at=NOW()-INTERVAL '1 second' WHERE id=?",check);
        var expired=new CreateReportRequest(checked.title(),checked.description(),checked.category(),checked.latitude(),checked.longitude(),checked.addressText(),checked.beforePhotoUrl(),true,check,UUID.randomUUID());
        reports.createReport(expired,citizen);assertThat(duplicates.relations(overseer,0)).hasSize(1);
        assertThatThrownBy(()->files.validateBefore(draft.beforePhotoUrl(),other)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test @Transactional void truncatedCandidatesServiceErrorsAndChangedDraftRemainDistinct() throws Exception {
        var owner=user(UserRole.CITIZEN);var citizen=user(UserRole.CITIZEN);var overseer=user(UserRole.OVERSEER);
        report(owner,16,108);report(owner,16,108);report(owner,16,108);
        var draft=draft(citizen,UUID.randomUUID(),null);
        when(client.compare(any(),any())).thenReturn(json.readTree("{\"status\":\"INSUFFICIENT_EVIDENCE\",\"model\":\"mock\",\"matches\":[]}"));
        var checked=duplicates.check(draft,1,citizen);
        assertThat(checked.get("truncated")).isEqualTo(true);assertThat(checked.get("status")).isEqualTo("INSUFFICIENT_EVIDENCE");
        var changed=new CreateReportRequest("Different object",draft.description(),draft.category(),draft.latitude(),draft.longitude(),draft.addressText(),draft.beforePhotoUrl(),true,(UUID)checked.get("checkId"),draft.requestKey());
        var created=reports.createReport(changed,citizen);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_duplicate_audits WHERE report_id=?",Long.class,created.id())).isZero();
        assertThatThrownBy(()->reports.createReport(draft,citizen)).isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
        when(client.compare(any(),any())).thenThrow(new java.net.http.HttpTimeoutException("test"));
        assertThat(duplicates.check(draft,2,citizen).get("status")).isEqualTo("UNAVAILABLE");
        var distant=new CreateReportRequest(draft.title(),draft.description(),draft.category(),0.0,0.0,null,draft.beforePhotoUrl(),true);
        assertThat(duplicates.check(distant,3,citizen).get("status")).isEqualTo("NO_CANDIDATES");
        assertThat(duplicates.relations(overseer,0)).isEmpty();
    }
    @Test @Transactional void replacementMembershipRejectsAnOlderOverseerForm() {
        var owner=user(UserRole.CITIZEN);var overseer=user(UserRole.OVERSEER);var first=report(owner,16,108);var second=report(owner,16,108);
        var t=tasks.createTask(new CreateTaskRequest("Repair","Drain",IssueCategory.DRAINAGE,16.0,108.0,null,1,null,List.of(first.getId())),overseer);
        var updated=tasks.updateTask(t.id(),new UpdateTaskRequest("Repair","Drain",IssueCategory.DRAINAGE,16.0,108.0,null,1,null,List.of(first.getId(),second.getId()),t.membershipRevision()),overseer);
        assertThat(updated.reportIds()).hasSize(2);
        assertThatThrownBy(()->tasks.updateTask(t.id(),new UpdateTaskRequest("Repair","Drain",IssueCategory.DRAINAGE,16.0,108.0,null,1,null,List.of(first.getId()),t.membershipRevision()),overseer))
            .isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
    }
    @Test @Transactional void addRequiresFreshMembershipAndFreshPhotoWithoutChangingAttempt() {
        var owner=user(UserRole.CITIZEN);var staff=user(UserRole.STAFF);var overseer=user(UserRole.OVERSEER);
        var first=report(owner,16,108);var second=report(owner,16,108);
        var task=tasks.createTask(new CreateTaskRequest("Repair","Repair drain",IssueCategory.DRAINAGE,16.0,108.0,null,1,staff.getId(),List.of(first.getId())),overseer);
        var started=tasks.startTask(task.id(),staff);String stale=photo(staff,"report-after");
        var added=tasks.addReports(task.id(),List.of(second.getId()),started.membershipRevision(),overseer);
        assertThat(added.workAttemptId()).isEqualTo(started.workAttemptId());assertThat(added.membershipRevision()).isEqualTo(started.membershipRevision()+1);
        assertThatThrownBy(()->tasks.addReports(task.id(),List.of(second.getId()),started.membershipRevision(),overseer)).isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
        assertThatThrownBy(()->tasks.completeTask(task.id(),new CompleteTaskRequest(null,started.workAttemptId(),started.membershipRevision()),staff)).isInstanceOf(com.smartcity.reports.common.WorkflowConflictException.class);
        assertThatThrownBy(()->reports.updateAfterPhoto(second.getId(),new UpdateReportAfterPhotoRequest(stale),staff)).hasMessageContaining("new after photo");
        reports.updateAfterPhoto(first.getId(),new UpdateReportAfterPhotoRequest(photo(staff,"report-after")),staff);
        reports.updateAfterPhoto(second.getId(),new UpdateReportAfterPhotoRequest(photo(staff,"report-after")),staff);
        var done=tasks.completeTask(task.id(),new CompleteTaskRequest(null,started.workAttemptId(),added.membershipRevision()),staff);
        assertThat(done.submissions().get(0).photos()).hasSize(2);
        assertThatThrownBy(()->tasks.addReports(task.id(),List.of(second.getId()),done.membershipRevision(),overseer)).hasMessageContaining("cannot accept");
    }
    @Test @Transactional void draftPublicAndHistoricalPhotoPermissionsAreDifferentFromReuse() {
        var owner=user(UserRole.CITIZEN);var other=user(UserRole.CITIZEN);var overseer=user(UserRole.OVERSEER);var staff=user(UserRole.STAFF);
        String draft=photo(owner,"report-before");
        assertThatCode(()->files.requireReadable(draft,owner)).doesNotThrowAnyException();
        assertThatThrownBy(()->files.requireReadable(draft,other)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        var r=report(owner,16,108);
        assertThatCode(()->files.requireReadable(r.getBeforePhotoUrl(),other)).doesNotThrowAnyException();
        assertThatThrownBy(()->files.validateBefore(r.getBeforePhotoUrl(),other)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        var t=tasks.createTask(new CreateTaskRequest("Repair","Drain",IssueCategory.DRAINAGE,16.0,108.0,null,1,staff.getId(),List.of(r.getId())),overseer);
        var started=tasks.startTask(t.id(),staff);String after=photo(staff,"report-after");
        reports.updateAfterPhoto(r.getId(),new UpdateReportAfterPhotoRequest(after),staff);
        var done=tasks.completeTask(t.id(),new CompleteTaskRequest(null,started.workAttemptId(),started.membershipRevision()),staff);
        tasks.approveTask(t.id(),done.submissions().get(0).id(),overseer);reportRepo.flush();
        assertThatThrownBy(()->files.requireReadable(after,other)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatCode(()->files.requireReadable(after,staff)).doesNotThrowAnyException();
        assertThatCode(()->files.requireReadable(after,overseer)).doesNotThrowAnyException();
        assertThatCode(()->files.requireReadable(after,owner)).doesNotThrowAnyException();
    }
    @Test void cleanupCannotDeleteAFileBeingAttached() throws Exception {
        var tx=new TransactionTemplate(manager);var citizen=tx.execute(s->user(UserRole.CITIZEN));
        var draft=tx.execute(s->draft(citizen,UUID.randomUUID(),null));
        jdbc.update("UPDATE file_metadata SET created_at=NOW()-INTERVAL '2 days' WHERE storage_key=?",draft.beforePhotoUrl().substring(9));
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var pool=Executors.newSingleThreadExecutor();
        try {
            var attaching=pool.submit(()->tx.execute(s->{
                jdbc.queryForList("SELECT id FROM file_metadata WHERE storage_key=? FOR UPDATE",draft.beforePhotoUrl().substring(9));
                locked.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test timeout");}catch(InterruptedException e){throw new RuntimeException(e);}
                return reports.createReport(draft,citizen);
            }));
            assertThat(locked.await(10,TimeUnit.SECONDS)).isTrue();cleanup.clean();release.countDown();
            var created=attaching.get(10,TimeUnit.SECONDS);cleanup.clean();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM file_metadata WHERE storage_key=?",Long.class,draft.beforePhotoUrl().substring(9))).isEqualTo(1);
            // Remove this committed fixture only; never truncate shared tables.
            tx.executeWithoutResult(s->{jdbc.update("DELETE FROM report_creation_requests WHERE report_id=?",created.id());jdbc.update("DELETE FROM reports WHERE id=?",created.id());jdbc.update("DELETE FROM file_metadata WHERE uploaded_by_user_id=?",citizen.getId());jdbc.update("DELETE FROM users WHERE id=?",citizen.getId());});
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test void addRacingCompletionHasExactlyOneValidOutcome() throws Exception {
        var tx=new TransactionTemplate(manager);
        var owner=tx.execute(s->user(UserRole.CITIZEN));var staff=tx.execute(s->user(UserRole.STAFF));var overseer=tx.execute(s->user(UserRole.OVERSEER));
        var first=tx.execute(s->report(owner,16,108));var second=tx.execute(s->report(owner,16,108));
        var task=tasks.createTask(new CreateTaskRequest("Repair","Drain",IssueCategory.DRAINAGE,16.0,108.0,null,1,staff.getId(),List.of(first.getId())),overseer);
        var started=tasks.startTask(task.id(),staff);var after=tx.execute(s->photo(staff,"report-after"));
        reports.updateAfterPhoto(first.getId(),new UpdateReportAfterPhotoRequest(after),staff);
        var barrier=new CyclicBarrier(2);var pool=Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> add=()->{barrier.await(10,TimeUnit.SECONDS);try{tasks.addReports(task.id(),List.of(second.getId()),started.membershipRevision(),overseer);return true;}catch(com.smartcity.reports.common.WorkflowConflictException e){return false;}};
            Callable<Boolean> complete=()->{barrier.await(10,TimeUnit.SECONDS);try{tasks.completeTask(task.id(),new CompleteTaskRequest(null,started.workAttemptId(),started.membershipRevision()),staff);return true;}catch(com.smartcity.reports.common.WorkflowConflictException e){return false;}};
            var a=pool.submit(add);var b=pool.submit(complete);boolean added=a.get(15,TimeUnit.SECONDS),completed=b.get(15,TimeUnit.SECONDS);
            assertThat(added ^ completed).isTrue();var current=tasks.getTask(task.id(),overseer);
            assertThat(current.reportIds()).hasSize(added?2:1);
            if(added){assertThat(current.submissions()).isEmpty();assertThat(current.status().name()).isEqualTo("IN_PROGRESS");}
            else assertThat(current.submissions().get(0).photos()).hasSize(1);
        }finally{
            pool.shutdownNow();tx.executeWithoutResult(s->{
                jdbc.update("DELETE FROM task_submission_photos WHERE submission_id IN (SELECT id FROM task_submissions WHERE task_id=?)",task.id());
                jdbc.update("DELETE FROM task_submissions WHERE task_id=?",task.id());jdbc.update("DELETE FROM task_report_assignments WHERE task_id=?",task.id());jdbc.update("DELETE FROM task_reports WHERE task_id=?",task.id());
                jdbc.update("UPDATE reports SET linked_task_id=NULL WHERE linked_task_id=?",task.id());jdbc.update("DELETE FROM tasks WHERE id=?",task.id());jdbc.update("DELETE FROM reports WHERE id IN (?,?)",first.getId(),second.getId());
                jdbc.update("DELETE FROM file_metadata WHERE uploaded_by_user_id IN (?,?,?)",owner.getId(),staff.getId(),overseer.getId());jdbc.update("DELETE FROM users WHERE id IN (?,?,?)",owner.getId(),staff.getId(),overseer.getId());
            });
        }
    }
}
