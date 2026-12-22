package com.smartcity.reports.report.api;

import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.domain.ReportStatus;

import java.util.UUID;

public record ReportMapPinResponse(
        UUID id,
        String title,
        IssueCategory category,
        ReportStatus status,
        double latitude,
        double longitude,
        int upvoteCount,
        int priorityScore,
        UUID creatorId,
        boolean isMine, boolean canUpvote, String priorityCalculationStatus, long priorityRevision
) {
    public ReportMapPinResponse(UUID id, String title, IssueCategory category, ReportStatus status,
            double latitude, double longitude, int upvoteCount, int priorityScore, UUID creatorId) {
        this(id,title,category,status,latitude,longitude,upvoteCount,priorityScore,creatorId,false,false,"CURRENT",0);
    }
}
