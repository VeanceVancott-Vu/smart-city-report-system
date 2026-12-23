package com.smartcity.reports.report.application;

import com.smartcity.reports.report.api.ReportMapPinResponse;
import com.smartcity.reports.report.api.ReportResponse;
import com.smartcity.reports.report.api.ReportUpvoteResponse;
import com.smartcity.reports.user.api.UserSummaryResponse;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.user.domain.User;
import org.springframework.stereotype.Component;

@Component
public class ReportMapper {

    ReportResponse toResponse(Report report) {
        return toResponse(report, null, null);
    }

    ReportResponse toResponse(Report report, User assignedStaff) {
        return toResponse(report, assignedStaff, null);
    }

    ReportResponse toResponse(Report report, User assignedStaff, User viewer) {
        User creator = maySeeCreator(report, viewer) ? report.getCreatedBy() : null;
        return new ReportResponse(
                report.getId(),
                report.getTitle(),
                report.getDescription(),
                report.getCategory(),
                report.getStatus(),
                report.getLatitude(),
                report.getLongitude(),
                report.getAddressText(),
                report.getBeforePhotoUrl(),
                report.getAfterPhotoUrl(),
                report.isAnonymous(),
                report.getUpvoteCount(),
                report.getPriorityScore(),
                report.getCreatedAt(),
                report.getUpdatedAt(),
                toUserSummary(creator),
                toUserSummary(assignedStaff),
                report.getPriorityLevel(),
                report.getPriorityConfidence(),
                report.getPriorityModelVersion(),
                report.getPrioritySource(),
                report.getPriorityCalculatedAt(),
                report.isPriorityRequiresReview(),
                report.getPriorityConfirmationStatus(), report.getConfirmedPriorityLevel(),
                report.getPriorityConfirmedBy() == null ? null : report.getPriorityConfirmedBy().getId(),
                report.getPriorityConfirmedBy() == null ? null : report.getPriorityConfirmedBy().getFullName(),
                report.getPriorityConfirmedAt(), report.getPriorityOverrideReason(),
                isMine(report, viewer), canUpvote(report, viewer),
                viewer != null && (isMine(report, viewer) || viewer.getRole() == com.smartcity.reports.user.domain.UserRole.OVERSEER)
                    && report.getStatus() == com.smartcity.reports.report.domain.ReportStatus.SUBMITTED && report.getLinkedTaskId() == null,
                report.getCancelledAt(), report.getCancelReason(), report.getPriorityRevision(),
                report.getPriorityAppliedRevision(), report.getPriorityCalculationStatus()
        );
    }

    private UserSummaryResponse toUserSummary(User user) {
        return user == null
                ? null
                : new UserSummaryResponse(user.getId(), user.getDisplayName(), user.getRole());
    }

    private boolean isMine(Report report, User viewer) {
        return viewer != null && report.getCreatedBy().getId().equals(viewer.getId());
    }
    private boolean maySeeCreator(Report report, User viewer) {
        return !report.isAnonymous() || isMine(report, viewer) ||
            (viewer != null && viewer.getRole() == com.smartcity.reports.user.domain.UserRole.OVERSEER);
    }
    private boolean canUpvote(Report report, User viewer) {
        return viewer != null && viewer.getRole() == com.smartcity.reports.user.domain.UserRole.CITIZEN
            && !isMine(report, viewer) && (report.getStatus() == com.smartcity.reports.report.domain.ReportStatus.SUBMITTED
                || report.getStatus() == com.smartcity.reports.report.domain.ReportStatus.IN_PROGRESS);
    }
    ReportMapPinResponse toMapPinResponse(Report report) { return toMapPinResponse(report, null); }
    ReportMapPinResponse toMapPinResponse(Report report, User viewer) {
        return new ReportMapPinResponse(
                report.getId(),
                report.getTitle(),
                report.getCategory(),
                report.getStatus(),
                report.getLatitude(),
                report.getLongitude(),
                report.getUpvoteCount(),
                report.getPriorityScore(),
                viewer != null && viewer.getRole() != com.smartcity.reports.user.domain.UserRole.CITIZEN && maySeeCreator(report, viewer) ? report.getCreatedBy().getId() : null,
                isMine(report, viewer), canUpvote(report, viewer), report.getPriorityCalculationStatus(), report.getPriorityRevision()
        );
    }

    ReportUpvoteResponse toUpvoteResponse(Report report, boolean hasUpvoted) {
        return new ReportUpvoteResponse(
                report.getId(),
                report.getUpvoteCount(),
                report.getPriorityScore(),
                hasUpvoted, report.getPriorityLevel(), report.getPriorityRevision(),
                report.getPriorityAppliedRevision(), report.getPriorityCalculationStatus()
        );
    }
}
