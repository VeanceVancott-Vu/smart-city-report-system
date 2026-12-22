package com.smartcity.reports.priority.application;
import com.smartcity.reports.report.domain.*;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.user.domain.*;
import com.smartcity.reports.priority.domain.*;
import com.smartcity.reports.priority.persistence.ReportPriorityPredictionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.time.Instant;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class PriorityRevisionTest {
 @Test void oldResultsAndDuplicateClaimsCannotOverwriteCurrentScore() {
  var u=new User("c@t","Citizen","hash",UserRole.CITIZEN);u.setId(UUID.randomUUID());
  var r=new Report("Title","Description",IssueCategory.GARBAGE,10,106,null,null,false,u);r.setId(UUID.randomUUID());
  var reports=mock(ReportRepository.class);var history=mock(ReportPriorityPredictionRepository.class);
  when(reports.findByIdForUpdate(r.getId())).thenReturn(Optional.of(r));
  var service=new PriorityPredictionPersistenceService(reports,history,new ObjectMapper());
  r.requestPriorityRecalculation();var old=service.claim(r.getId());
  assertThat(service.claim(r.getId())).isNull(); // scheduler/event share the same claim
  r.requestPriorityRecalculation();var latest=service.claim(r.getId());
  var prediction=new PriorityScoringClient.PriorityPrediction(r.getId(),24,PriorityLevel.LOW,1.0,"test",Map.of(),List.of(),Map.of());
  service.persist(prediction,latest.revision(),latest.token());
  service.persist(new PriorityScoringClient.PriorityPrediction(r.getId(),80,PriorityLevel.CRITICAL,1.0,"test",Map.of(),List.of(),Map.of()),old.revision(),old.token());
  assertThat(r.getPriorityScore()).isEqualTo(24);assertThat(r.getPriorityAppliedRevision()).isEqualTo(latest.revision());
  verify(history,times(1)).save(any());
  var next=service.claim(r.getId());r.cancel(u,null,Instant.now());
  service.persist(prediction,next.revision(),next.token());
  assertThat(r.getStatus()).isEqualTo(ReportStatus.CANCELLED);verify(history,times(1)).save(any());
 }
}
