package com.smartcity.reports.analytics.application;
import org.junit.jupiter.api.Test;
import java.time.*;
import com.smartcity.reports.user.domain.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class OverseerAnalyticsServiceTest {
 @Test void validatesAuthorizationRangeAndMapLimitsBeforeQuerying() {
  var queries=mock(AnalyticsQueryRepository.class);
  var service=new OverseerAnalyticsService(queries,Clock.systemUTC());
  var citizen=new User("c@t","Citizen","hash",UserRole.CITIZEN);
  var overseer=new User("o@t","Overseer","hash",UserRole.OVERSEER);
  assertThatThrownBy(()->service.getAnalytics(null,null,null,null,null,citizen)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
  assertThatThrownBy(()->service.getAnalytics(Instant.MAX,Instant.EPOCH,null,null,null,overseer)).isInstanceOf(IllegalArgumentException.class);
  assertThatThrownBy(()->service.map(null,null,null,null,null,0,201,overseer)).isInstanceOf(IllegalArgumentException.class);
  verifyNoInteractions(queries);
 }
}
