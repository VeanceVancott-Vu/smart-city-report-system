package com.smartcity.reports.analytics.application;

import com.smartcity.reports.analytics.api.OverseerAnalyticsResponse;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.user.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.AccessDeniedException;
import java.time.*;
import java.util.*;

@Service
public class OverseerAnalyticsService {
    private final AnalyticsQueryRepository queries;
    private final Clock clock;
    public OverseerAnalyticsService(AnalyticsQueryRepository queries, Clock clock) { this.queries=queries; this.clock=clock; }
    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public OverseerAnalyticsResponse getAnalytics(Instant from, Instant to, IssueCategory category, UUID staffId, String area, User user) {
        requireOverseer(user);
        Instant end = to == null ? clock.instant() : to;
        validate(from,end);
        return queries.analytics(from,end,category,staffId,normalize(area),clock.instant());
    }
    @Transactional(readOnly=true)
    public AnalyticsQueryRepository.MapPage map(Instant from, Instant to, IssueCategory category, UUID staffId, String area, int page, int size, User user) {
        requireOverseer(user);
        Instant end = to == null ? clock.instant() : to;
        validate(from,end);
        if (page<0 || size<1 || size>200) throw new IllegalArgumentException("Invalid map page (size 1-200)");
        return queries.map(from,end,category,staffId,normalize(area),page,size);
    }
    private void validate(Instant from, Instant end) { if (from!=null && from.isAfter(end)) throw new IllegalArgumentException("Analytics start date must not be after end date"); }
    private String normalize(String area) { return area==null || area.isBlank()?null:area.trim().toLowerCase(Locale.ROOT); }
    private void requireOverseer(User user) {
        if (user==null || user.getRole()!=UserRole.OVERSEER) throw new AccessDeniedException("Only overseers can view system analytics");
    }
}
