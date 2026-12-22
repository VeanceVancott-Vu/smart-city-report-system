package com.smartcity.reports.report.api;

import java.util.UUID;

public record ReportUpvoteResponse(
        UUID id,
        int upvoteCount,
        int priorityScore,
        boolean hasUpvoted,
        com.smartcity.reports.priority.domain.PriorityLevel priorityLevel,
        long priorityRevision, long priorityAppliedRevision, String priorityCalculationStatus
) {
    public ReportUpvoteResponse(UUID id, int count, int score, boolean voted) {
        this(id,count,score,voted,null,0,0,"CURRENT");
    }
}