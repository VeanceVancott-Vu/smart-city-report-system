package com.smartcity.reports.task.application;

import com.smartcity.reports.report.application.ReportService;
import com.smartcity.reports.report.domain.*;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.task.api.*;
import com.smartcity.reports.task.domain.*;
import com.smartcity.reports.task.persistence.TaskRepository;
import com.smartcity.reports.task.review.*;
import com.smartcity.reports.priority.application.PriorityScoringService;
import com.smartcity.reports.user.domain.*;
import com.smartcity.reports.user.persistence.UserRepository;
import com.smartcity.reports.issue.IssueCategory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties="app.photo-review.enabled=true")
@ActiveProfiles("postgis-test")
class WorkflowIntegrityIT {
 @Autowired TaskService tasks;
 @Autowired ReportService reports;
 @Autowired ReportRepository reportRepo;
 @Autowired TaskRepository taskRepo;
 @Autowired UserRepository users;
 @Autowired TaskSubmissionStore submissions;
 @Autowired JdbcTemplate jdbc;
 @Autowired PlatformTransactionManager manager;
 @MockBean PhotoReviewWorker scheduledWorker;
 @MockBean PriorityScoringService priorityScoring;
  @MockBean com.smartcity.reports.files.application.FileStorageService fileStorage;
 private User user(UserRole role) { return users.saveAndFlush(new User(UUID.randomUUID()+"@test.local",role.name(),"hash",role)); }
 private Report report(User owner) { return reportRepo.saveAndFlush(new Report("Waste","Collect waste",IssueCategory.GARBAGE,16,108,"Street","/uploads/report-before/test.jpg",true,owner)); }

 @Test @Transactional
 void cancellationRetainsConfirmationUpvotesAndPhotos() {
  var owner=user(UserRole.CITIZEN);var overseer=user(UserRole.OVERSEER);var voter=user(UserRole.CITIZEN);var r=report(owner);
  reports.upvoteReport(r.getId(),voter);
  jdbc.update("INSERT INTO report_priority_confirmations(id,report_id,system_priority_score,system_priority_level,confirmed_priority_level,confirmation_status,confirmed_by_user_id,confirmed_at,created_at) VALUES (?, ?,0,'LOW','LOW','ACCEPTED',?,NOW(),NOW())",UUID.randomUUID(),r.getId(),overseer.getId());
  reports.cancelReport(r.getId(),"Withdrawn",owner);reports.cancelReport(r.getId(),"Repeated",owner);reportRepo.flush();
  assertThat(reportRepo.findById(r.getId()).orElseThrow().getStatus()).isEqualTo(ReportStatus.CANCELLED);
  assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_priority_confirmations WHERE report_id=?",Long.class,r.getId())).isEqualTo(1);
  assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_upvotes WHERE report_id=?",Long.class,r.getId())).isEqualTo(1);
  assertThat(r.getBeforePhotoUrl()).endsWith("test.jpg");assertThat(r.getCancelReason()).isEqualTo("Withdrawn");
 }

 @Test @Transactional
 void deniedTaskCanBeCancelledAndReassignedWithoutLosingSubmissionOrDecision() {
  var owner=user(UserRole.CITIZEN);var overseer=user(UserRole.OVERSEER);var staff=user(UserRole.STAFF);var r=report(owner);
  var created=tasks.createTask(new CreateTaskRequest("Cleanup","Original description",IssueCategory.GARBAGE,16.0,108.0,"Street",1,staff.getId(),List.of(r.getId())),overseer);
  var started=tasks.startTask(created.id(),staff);
  r.updateAfterPhoto("/uploads/report-after/round-one.jpg");reportRepo.flush();
  jdbc.update("INSERT INTO file_metadata(id,storage_key,original_filename,content_type,size_bytes,uploaded_by_user_id,created_at) VALUES(?,?,?,'image/jpeg',3,?,clock_timestamp())",UUID.randomUUID(),"report-after/round-one.jpg","round-one.jpg",staff.getId());
  var completed=tasks.completeTask(created.id(),new CompleteTaskRequest("Done",started.workAttemptId(), started.membershipRevision()),staff);
  UUID submission=completed.submissions().get(0).id();
  tasks.denyTask(created.id(),new DenyTaskRequest("Waste remains"),submission,overseer);
  tasks.cancelTask(created.id(),overseer);tasks.cancelTask(created.id(),overseer);taskRepo.flush();
  var history=submissions.history(created.id());
  assertThat(history).hasSize(1);assertThat(history.get(0).reviewDecision()).isEqualTo("DENIED");
  assertThat(history.get(0).reviewedBy()).isEqualTo(overseer.getId());assertThat(history.get(0).reviewedAt()).isNotNull();
  assertThat(history.get(0).photos().get(0).afterPhotoUrl()).endsWith("round-one.jpg");
  assertThat(submissions.assignments(created.id())).singleElement().satisfies(a->assertThat(a.endReason()).isEqualTo("TASK_CANCELLED"));
  assertThat(submissions.claim()).isEmpty();
  var newer=tasks.createTask(new CreateTaskRequest("New cleanup","New description",IssueCategory.GARBAGE,16.0,108.0,"Street",1,staff.getId(),List.of(r.getId())),overseer);
  assertThat(r.getLinkedTaskId()).isEqualTo(newer.id());
  assertThatThrownBy(()->tasks.approveTask(created.id(),submission,overseer)).isInstanceOf(IllegalArgumentException.class);
  assertThat(r.getLinkedTaskId()).isEqualTo(newer.id());assertThat(r.getStatus()).isEqualTo(ReportStatus.IN_PROGRESS);
  assertThatThrownBy(()->tasks.deleteTask(created.id(),overseer)).isInstanceOf(IllegalArgumentException.class);
 }

 @Test
 void cancellationRacingAssignmentLeavesExactlyOneValidOutcome() throws Exception {
  var tx=new TransactionTemplate(manager);
  var owner=tx.execute(t->user(UserRole.CITIZEN));var staff=tx.execute(t->user(UserRole.STAFF));var overseer=tx.execute(t->user(UserRole.OVERSEER));
  UUID reportId=tx.execute(t->report(owner).getId());
  var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);var taskId=new java.util.concurrent.atomic.AtomicReference<UUID>();
  try {
   Future<Boolean> cancel=pool.submit(()->{start.await();try{reports.cancelReport(reportId,owner);return true;}catch(IllegalArgumentException e){return false;}});
   Future<Boolean> assign=pool.submit(()->{start.await();try{taskId.set(tasks.createTask(new CreateTaskRequest("Race","Description",IssueCategory.GARBAGE,16.0,108.0,"Street",1,staff.getId(),List.of(reportId)),overseer).id());return true;}catch(IllegalArgumentException e){return false;}});
   start.countDown();boolean cancelled=cancel.get(20,TimeUnit.SECONDS),assigned=assign.get(20,TimeUnit.SECONDS);
   assertThat(cancelled ^ assigned).isTrue();
   var row=jdbc.queryForMap("SELECT status,linked_task_id FROM reports WHERE id=?",reportId);
   if(cancelled){assertThat(row.get("status")).isEqualTo("CANCELLED");assertThat(row.get("linked_task_id")).isNull();}
   else{assertThat(row.get("status")).isEqualTo("IN_PROGRESS");assertThat(row.get("linked_task_id")).isEqualTo(taskId.get());}
  } finally {
   pool.shutdownNow();
   tx.executeWithoutResult(t->{
    jdbc.update("DELETE FROM task_report_assignments WHERE report_id=?",reportId);
    jdbc.update("UPDATE reports SET linked_task_id=NULL WHERE id=?",reportId);
    if(taskId.get()!=null) jdbc.update("DELETE FROM tasks WHERE id=?",taskId.get());
    jdbc.update("DELETE FROM reports WHERE id=?",reportId);
    jdbc.update("DELETE FROM users WHERE id IN (?,?,?)",owner.getId(),staff.getId(),overseer.getId());
   });
  }
 }

 @Test
 void concurrentVotesKeepStoredCountAndRevisionConsistent() throws Exception {
  var tx=new TransactionTemplate(manager);
  User owner=tx.execute(s->user(UserRole.CITIZEN));User first=tx.execute(s->user(UserRole.CITIZEN));User second=tx.execute(s->user(UserRole.CITIZEN));
  UUID id=tx.execute(s->report(owner).getId());
  var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var start=new CountDownLatch(1);
  try {
   var futures=new ArrayList<Future<?>>();
   for(User voter:List.of(first,second)) futures.add(pool.submit(()->{ready.countDown();try{if(!start.await(10,TimeUnit.SECONDS))throw new IllegalStateException("start timeout");}catch(InterruptedException e){throw new RuntimeException(e);}reports.upvoteReport(id,voter);}));
   assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();start.countDown();for(var future:futures)future.get(20,TimeUnit.SECONDS);
   assertThat(jdbc.queryForObject("SELECT upvote_count FROM reports WHERE id=?",Integer.class,id)).isEqualTo(2);
   assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_upvotes WHERE report_id=?",Integer.class,id)).isEqualTo(2);
   assertThat(jdbc.queryForObject("SELECT priority_revision FROM reports WHERE id=?",Long.class,id)).isEqualTo(2);
  } finally {
   pool.shutdownNow();
   tx.executeWithoutResult(s->{jdbc.update("DELETE FROM reports WHERE id=?",id);jdbc.update("DELETE FROM users WHERE id IN (?,?,?)",owner.getId(),first.getId(),second.getId());});
  }
 }
}
