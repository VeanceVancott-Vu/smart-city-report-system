package com.smartcity.reports.task.review;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TaskSubmission(UUID id, int roundNumber, Instant submittedAt, String staffNote,
                             String denialReason, List<PhotoPair> photos,
                             String reviewDecision, UUID reviewedBy, Instant reviewedAt) {
    public TaskSubmission(UUID id, int round, Instant at, String note, String denial, List<PhotoPair> photos) {
        this(id, round, at, note, denial, photos, null, null, null);
    }
    public record PhotoPair(UUID reportId, String title, String category, String description,
                            String beforePhotoUrl, String afterPhotoUrl, String aiStatus,
                            String reviewPriority, PhotoAssessment assessment, String errorMessage) {}

    public String getAiStatus() {
        if (photos.isEmpty()) return "NOT_APPLICABLE";
        if (photos.stream().anyMatch(p -> p.aiStatus().equals("RUNNING"))) return "RUNNING";
        if (photos.stream().anyMatch(p -> p.aiStatus().equals("PENDING"))) return "PENDING";
        if (photos.stream().anyMatch(p -> p.aiStatus().equals("FAILED"))) return "FAILED";
        if (photos.stream().anyMatch(p -> p.aiStatus().equals("DISABLED"))) return "DISABLED";
        return "COMPLETED";
    }

    public String getReviewPriority() {
        if (photos.stream().anyMatch(p -> "HIGH".equals(p.reviewPriority()))) return "HIGH";
        return getAiStatus().equals("COMPLETED") ? "LOW" : "UNASSESSED";
    }
}
