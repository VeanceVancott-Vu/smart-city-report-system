package com.smartcity.reports.report.api;

import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.user.api.UserSummaryResponse;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.priority.domain.PriorityLevel;
import com.smartcity.reports.priority.domain.PrioritySource;
import com.smartcity.reports.priority.domain.PriorityConfirmationStatus;

import java.time.Instant;
import java.util.UUID;

public record ReportResponse(
        UUID id,
        String title,
        String description,
        IssueCategory category,
        ReportStatus status,
        double latitude,
        double longitude,
        String addressText,
        String beforePhotoUrl,
        String afterPhotoUrl,
        boolean anonymous,
        int upvoteCount,
        int priorityScore,
        Instant createdAt,
        Instant updatedAt,
        UserSummaryResponse createdBy,
        UserSummaryResponse assignedStaff,
        PriorityLevel priorityLevel,
        Double priorityConfidence,
        String priorityModelVersion,
        PrioritySource prioritySource,
        Instant priorityCalculatedAt,
        boolean priorityRequiresReview,
        PriorityConfirmationStatus priorityConfirmationStatus,
        PriorityLevel confirmedPriorityLevel,
        UUID priorityConfirmedByUserId,
        String priorityConfirmedByName,
        Instant priorityConfirmedAt,
        String priorityOverrideReason,
        boolean isMine, boolean canUpvote, boolean canCancel,
        Instant cancelledAt, String cancelReason,
        long priorityRevision, long priorityAppliedRevision, String priorityCalculationStatus
) {

    public ReportResponse(
            UUID id,
            String title,
            String description,
            IssueCategory category,
            ReportStatus status,
            double latitude,
            double longitude,
            String addressText,
            String beforePhotoUrl,
            String afterPhotoUrl,
            boolean anonymous,
            int upvoteCount,
            int priorityScore,
            Instant createdAt,
            Instant updatedAt,
            UserSummaryResponse createdBy
    ) {
        this(
                id,
                title,
                description,
                category,
                status,
                latitude,
                longitude,
                addressText,
                beforePhotoUrl,
                afterPhotoUrl,
                anonymous,
                upvoteCount,
                priorityScore,
                createdAt,
                updatedAt,
                createdBy,
                null, null, null, null, null, null, false, PriorityConfirmationStatus.UNREVIEWED, null, null, null, null, null, false, false, false, null, null, 0, 0, "CURRENT"
        );
    }

    public ReportResponse(
            UUID id,
            String title,
            String description,
            IssueCategory category,
            ReportStatus status,
            double latitude,
            double longitude,
            String addressText,
            String beforePhotoUrl,
            boolean anonymous,
            int upvoteCount,
            int priorityScore,
            Instant createdAt,
            Instant updatedAt,
            UserSummaryResponse createdBy
    ) {
        this(
                id,
                title,
                description,
                category,
                status,
                latitude,
                longitude,
                addressText,
                beforePhotoUrl,
                null,
                anonymous,
                upvoteCount,
                priorityScore,
                createdAt,
                updatedAt,
                createdBy,
                null, null, null, null, null, null, false, PriorityConfirmationStatus.UNREVIEWED, null, null, null, null, null, false, false, false, null, null, 0, 0, "CURRENT"
        );
    }
}
