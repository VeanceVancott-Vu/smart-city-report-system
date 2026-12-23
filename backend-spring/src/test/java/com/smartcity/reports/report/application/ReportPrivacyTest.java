package com.smartcity.reports.report.application;
import com.smartcity.reports.report.api.*;
import com.smartcity.reports.report.domain.*;
import com.smartcity.reports.report.persistence.*;
import com.smartcity.reports.files.application.*;
import com.smartcity.reports.user.domain.*;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.priority.application.PriorityHistoryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.support.*;
import org.springframework.core.MethodParameter;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.bind.support.WebDataBinderFactory;
import java.util.*;
import java.time.Instant;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class ReportPrivacyTest {
 private User user(UserRole role) { var u=new User(UUID.randomUUID()+"@test","Private Name","hash",role);u.setId(UUID.randomUUID());return u; }
 private Report report(User owner) { var r=new Report("Pothole","Large pothole",IssueCategory.ROAD_DAMAGE,10,106,"Street","/uploads/before.jpg",true,owner);r.setId(UUID.randomUUID());r.setCreatedAt(Instant.now());r.setUpdatedAt(Instant.now());return r; }
 @ParameterizedTest @ValueSource(strings={"OWNER","CITIZEN","ASSIGNED_STAFF","OTHER_STAFF","OVERSEER"})
 void identityIsFilteredOnActualDetailListAndMapJson(String role) throws Exception {
  User owner=user(UserRole.CITIZEN),viewer=role.equals("OWNER")?owner:user(role.contains("STAFF")?UserRole.STAFF:UserRole.valueOf(role));
  var report=report(owner);var repo=mock(ReportRepository.class);
  if(role.equals("ASSIGNED_STAFF")) report.linkToTask(UUID.randomUUID());
  when(repo.findById(report.getId())).thenReturn(Optional.of(report));
  when(repo.findAll(any(org.springframework.data.jpa.domain.Specification.class),any(org.springframework.data.domain.Sort.class))).thenReturn(List.of(report));
  when(repo.findSubmittedWithinBounds(anyDouble(),anyDouble(),anyDouble(),anyDouble())).thenReturn(List.of(report));
  when(repo.findWithinBounds(anyDouble(),anyDouble(),anyDouble(),anyDouble())).thenReturn(List.of(report));
  var service=new ReportService(repo,mock(ReportUpvoteRepository.class),new ReportMapper(),mock(FileReferenceCleanupService.class));
  var controller=new ReportController(service,mock(PriorityHistoryService.class));
  var publicReports=mock(PublicReportService.class);
  when(publicReports.get(report.getId(),viewer)).thenReturn(Map.of("id",report.getId(),"isMine",role.equals("OWNER")));
  org.springframework.test.util.ReflectionTestUtils.setField(controller,"publicReports",publicReports);
  var mvc=MockMvcBuilders.standaloneSetup(controller)
   .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
    public boolean supportsParameter(MethodParameter p){return p.getParameterType()==User.class;}
    public Object resolveArgument(MethodParameter p,ModelAndViewContainer m,NativeWebRequest w,WebDataBinderFactory f){return viewer;}
   }).build();
  boolean visible=role.equals("OWNER")||role.equals("OVERSEER");
  var detail=mvc.perform(get("/api/reports/"+report.getId())).andExpect(status().isOk());
  var list=mvc.perform(get("/api/reports")).andExpect(status().isOk());
  var map=mvc.perform(get("/api/reports/map?minLat=0&minLng=100&maxLat=20&maxLng=120")).andExpect(status().isOk());
  if(visible){detail.andExpect(jsonPath("$.createdBy.id").value(owner.getId().toString()));list.andExpect(jsonPath("$.reports[0].createdBy.id").value(owner.getId().toString()));if(role.equals("OVERSEER"))map.andExpect(jsonPath("$[0].creatorId").value(owner.getId().toString()));else map.andExpect(jsonPath("$[0].creatorId").doesNotExist());}
  else {detail.andExpect(jsonPath("$.createdBy").doesNotExist());list.andExpect(jsonPath("$.reports[0].createdBy").doesNotExist());map.andExpect(jsonPath("$[0].creatorId").doesNotExist());}
  detail.andExpect(jsonPath("$.isMine").value(role.equals("OWNER")));
  assertThat(report.getCreatedBy()).isSameAs(owner);
 }
 @Test void staffPhotoMutationReturnsNoAnonymousCreator() throws Exception {
  var owner=user(UserRole.CITIZEN);var staff=user(UserRole.STAFF);var r=report(owner);
  var task=new com.smartcity.reports.task.domain.Task("Cleanup","Description",IssueCategory.GARBAGE,10,106,null,1,staff,user(UserRole.OVERSEER));
  task.setId(UUID.randomUUID());task.start(Instant.now());task.linkReport(r);r.linkToTask(task.getId());
  var repo=mock(ReportRepository.class);var taskRepo=mock(com.smartcity.reports.task.persistence.TaskRepository.class);
  when(repo.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));when(repo.findLinkedTaskId(r.getId())).thenReturn(Optional.of(task.getId()));
  when(taskRepo.findByIdForUpdate(task.getId())).thenReturn(Optional.of(task));when(taskRepo.findById(task.getId())).thenReturn(Optional.of(task));
  var service=new ReportService(repo,mock(ReportUpvoteRepository.class),new ReportMapper(),mock(FileReferenceCleanupService.class),taskRepo,mock(FileStorageService.class));
  var response=service.updateAfterPhoto(r.getId(),new UpdateReportAfterPhotoRequest("/uploads/report-after/new.jpg"),staff);
  var json=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().valueToTree(response);
  assertThat(json.get("createdBy").isNull()).isTrue();assertThat(json.get("afterPhotoUrl").asText()).endsWith("new.jpg");
 }
 @Test void cancellationKeepsRecordPhotosAndAuditAndIsIdempotent() {
  User owner=user(UserRole.CITIZEN);var r=report(owner);var repo=mock(ReportRepository.class);var cleanup=mock(FileReferenceCleanupService.class);
  when(repo.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
  var service=new ReportService(repo,mock(ReportUpvoteRepository.class),new ReportMapper(),cleanup);
  var response=service.cancelReport(r.getId(),"duplicate",owner);var at=r.getCancelledAt();
  service.cancelReport(r.getId(),"changed",owner);
  assertThat(response.status()).isEqualTo(ReportStatus.CANCELLED);assertThat(r.getCancelledAt()).isEqualTo(at);
  assertThat(r.getCancelReason()).isEqualTo("duplicate");assertThat(r.getBeforePhotoUrl()).isNotNull();
  verify(repo,never()).delete(any(Report.class));verifyNoInteractions(cleanup);
 }
 @Test void linkedReportCannotBeCancelledOrFixedDirectly() {
  var owner=user(UserRole.CITIZEN);var r=report(owner);r.linkToTask(UUID.randomUUID());var repo=mock(ReportRepository.class);
  when(repo.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
  var service=new ReportService(repo,mock(ReportUpvoteRepository.class),new ReportMapper(),mock(FileReferenceCleanupService.class));
  assertThatThrownBy(()->service.cancelReport(r.getId(),owner)).isInstanceOf(IllegalArgumentException.class);
  assertThatThrownBy(()->service.fixReport(r.getId(),user(UserRole.OVERSEER))).isInstanceOf(IllegalArgumentException.class);
 }
}
