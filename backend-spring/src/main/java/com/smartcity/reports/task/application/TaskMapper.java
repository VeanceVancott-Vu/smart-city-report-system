package com.smartcity.reports.task.application;

import com.smartcity.reports.task.api.TaskResponse;
import com.smartcity.reports.task.domain.Task;
import com.smartcity.reports.task.review.TaskSubmissionStore;

import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.user.api.UserSummaryResponse;
import com.smartcity.reports.user.domain.User;
import org.springframework.stereotype.Component;

@Component
public class TaskMapper {
    private final TaskSubmissionStore submissions;

    public TaskMapper(TaskSubmissionStore submissions) {
        this.submissions = submissions;
    }

    public TaskResponse toResponse(Task task) {
        return toResponse(task, submissions.history(task.getId()), true, submissions.hasHistory(task.getId()));
    }
    public TaskResponse toResponse(Task task, java.util.List<com.smartcity.reports.task.review.TaskSubmission> history, boolean detail, boolean hasHistory) {
        return new TaskResponse(
                task.getId(),
                task.getTitle(),
                task.getDescription(),
                task.getCategory(),
                task.getStatus(),
                task.getLatitude(),
                task.getLongitude(),
                task.getAddressText(),
                task.getPriorityScore(),
                toUserSummary(task.getAssignedStaff()),
                toUserSummary(task.getCreatedByOverseer()),
                task.getStaffNote(),
                task.getAiConfidenceScore(),
                task.getAiDecision(),
                task.getStartedAt(),
                task.getSubmittedAt(),
                task.getReviewedAt(),
                task.getClosedAt(),
                task.getCreatedAt(),
                task.getUpdatedAt(),
                task.getReports().stream()
                        .map(Report::getId)
                        .toList(),
                task.getDenialReason(),
                task.getWorkAttemptId(),
                history,
                detail ? submissions.assignments(task.getId()) : java.util.List.of(),
                (task.getStatus() == com.smartcity.reports.task.domain.TaskStatus.NEW || task.getStatus() == com.smartcity.reports.task.domain.TaskStatus.ASSIGNED)
                    && task.getReports().isEmpty() && history.isEmpty() && !hasHistory,
                task.getMembershipRevision()

        );
    }

    private UserSummaryResponse toUserSummary(User user) {
        if (user == null) {
            return null;
        }
        return new UserSummaryResponse(user.getId(), user.getDisplayName(), user.getRole());
    }
}
