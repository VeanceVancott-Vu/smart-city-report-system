package com.smartcity.reports.report.domain;

import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.priority.domain.PriorityLevel;
import com.smartcity.reports.priority.domain.PrioritySource;
import com.smartcity.reports.priority.domain.PriorityConfirmationStatus;
import com.smartcity.reports.user.domain.User;
import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.locationtech.jts.geom.Point;

import java.time.Instant;
import java.sql.Types;
import java.util.UUID;

@Entity
@Table(name = "reports")
public class Report {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private IssueCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ReportStatus status;

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    @Column(name = "address_text", length = 255)
    private String addressText;

    @Column(name = "before_photo_url", length = 2048)
    private String beforePhotoUrl;

    @Column(name = "after_photo_url", length = 2048)
    private String afterPhotoUrl;

    @Column(name = "is_anonymous", nullable = false)
    private boolean anonymous;

    @Column(name = "upvote_count", nullable = false)
    private int upvoteCount;

    @Column(name = "priority_score", nullable = false)
    private int priorityScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority_level", nullable = false)
    private PriorityLevel priorityLevel = PriorityLevel.LOW;

    @JdbcTypeCode(Types.NUMERIC)
    @Column(name = "priority_confidence", precision = 5, scale = 4)
    private Double priorityConfidence;

    @Column(name = "priority_model_version")
    private String priorityModelVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority_source", nullable = false)
    private PrioritySource prioritySource = PrioritySource.BACKFILL;

    @Column(name = "priority_calculated_at")
    private Instant priorityCalculatedAt;

    @Column(name = "priority_requires_review", nullable = false)
    private boolean priorityRequiresReview;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority_confirmation_status", nullable = false)
    private PriorityConfirmationStatus priorityConfirmationStatus = PriorityConfirmationStatus.UNREVIEWED;
    @Enumerated(EnumType.STRING) @Column(name = "confirmed_priority_level")
    private PriorityLevel confirmedPriorityLevel;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "priority_confirmed_by_user_id")
    private User priorityConfirmedBy;
    @Column(name = "priority_confirmed_at") private Instant priorityConfirmedAt;
    @Column(name = "priority_override_reason") private String priorityOverrideReason;

    @Column(name = "linked_task_id")
    private UUID linkedTaskId;

    @Column(
            name = "location",
            insertable = false,
            updatable = false,
            columnDefinition = "geometry(Point,4326)"
    )
    private Point location;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_user_id", nullable = false)
    private User createdBy;

    @Column(name = "cancelled_at") private Instant cancelledAt;
    @Column(name = "cancelled_by") private UUID cancelledBy;
    @Column(name = "cancel_reason") private String cancelReason;
    @Column(name = "priority_revision", nullable = false) private long priorityRevision;
    @Column(name = "priority_applied_revision", nullable = false) private long priorityAppliedRevision;
    @Column(name = "priority_calculation_status", nullable = false) private String priorityCalculationStatus = "CURRENT";

    public void cancel(User actor, String reason, Instant now) {
        if (status == ReportStatus.CANCELLED) return;
        if (status != ReportStatus.SUBMITTED || linkedTaskId != null)
            throw new IllegalArgumentException("Only unassigned submitted reports can be cancelled");
        cancel(); cancelledBy = actor.getId(); cancelledAt = now;
        cancelReason = reason == null || reason.isBlank() ? null : reason.trim();

    }
    public Instant getCancelledAt() { return cancelledAt; }
    public UUID getCancelledBy() { return cancelledBy; }
    public String getCancelReason() { return cancelReason; }
    public long getPriorityRevision() { return priorityRevision; }
    public long getPriorityAppliedRevision() { return priorityAppliedRevision; }
    public String getPriorityCalculationStatus() { return priorityCalculationStatus; }
    @Column(name = "priority_claim_token") private UUID priorityClaimToken;
    @Column(name = "priority_claim_revision") private Long priorityClaimRevision;
    @Column(name = "priority_claim_until") private Instant priorityClaimUntil;
    public UUID claimPriority(Instant now) {
        if (status != ReportStatus.SUBMITTED && status != ReportStatus.IN_PROGRESS) return null;
        if (priorityClaimUntil != null && priorityClaimUntil.isAfter(now) &&
            priorityClaimRevision != null && priorityClaimRevision == priorityRevision) return null;
        priorityClaimToken = UUID.randomUUID(); priorityClaimRevision = priorityRevision;
        priorityClaimUntil = now.plusSeconds(120); priorityCalculationStatus = "PENDING";
        return priorityClaimToken;
    }
    public boolean matchesPriorityClaim(long revision, UUID token) {
        return priorityRevision == revision && java.util.Objects.equals(token, priorityClaimToken)
            && (status == ReportStatus.SUBMITTED || status == ReportStatus.IN_PROGRESS);
    }
    public void releasePriorityClaim() { priorityClaimToken = null; priorityClaimUntil = null; }
    public void requestPriorityRecalculation() { priorityRevision++; priorityCalculationStatus = "PENDING"; }
    public void priorityCalculationFinished(long revision, String state) {
        if (revision != priorityRevision) return;
        priorityCalculationStatus = state;
        if ("CURRENT".equals(state)) priorityAppliedRevision = revision;
    }

    protected Report() {
    }

    public Report(
            String title,
            String description,
            IssueCategory category,
            double latitude,
            double longitude,
            String addressText,
            String beforePhotoUrl,
            boolean anonymous,
            User createdBy
    ) {
        this.title = title;
        this.description = description;
        this.category = category;
        this.status = ReportStatus.SUBMITTED;
        this.latitude = latitude;
        this.longitude = longitude;
        this.addressText = addressText;
        this.beforePhotoUrl = beforePhotoUrl;
        this.anonymous = anonymous;
        this.upvoteCount = 0;
        this.priorityScore = 0;
        this.createdBy = createdBy;
    }

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
        if (status == null) {
            status = ReportStatus.SUBMITTED;
        }
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }

    public void updateDetails(
            String title,
            String description,
            IssueCategory category,
            double latitude,
            double longitude,
            String addressText,
            String beforePhotoUrl
    ) {
        this.title = title;
        this.description = description;
        this.category = category;
        this.latitude = latitude;
        this.longitude = longitude;
        this.addressText = addressText;
        this.beforePhotoUrl = beforePhotoUrl;
    }

    public void updateAfterPhoto(String afterPhotoUrl) {
        this.afterPhotoUrl = afterPhotoUrl;
    }

    public void cancel() {
        if (status != ReportStatus.CANCELLED) {
            status = ReportStatus.CANCELLED;
            priorityRevision++; priorityCalculationStatus = "STALE";
        }
    }

    public void markInProgress() {
        if (status == ReportStatus.SUBMITTED) {
            status = ReportStatus.IN_PROGRESS;
            priorityRevision++; priorityCalculationStatus = "STALE";
        }
    }

    public void reopen() {
        if (status == ReportStatus.IN_PROGRESS) {
            status = ReportStatus.SUBMITTED;
            requestPriorityRecalculation();
        }
    }

    public void fix() {
        if (status != ReportStatus.FIXED) {
            status = ReportStatus.FIXED;
            priorityRevision++; priorityCalculationStatus = "STALE";
        }
    }

    public void linkToTask(UUID taskId) {
        linkedTaskId = taskId;
        markInProgress();
    }

    public void unlinkFromTask(UUID taskId) {
        if (linkedTaskId != null && linkedTaskId.equals(taskId)) {
            linkedTaskId = null;
            reopen();
        }
    }

    public void updateUpvoteCount(int upvoteCount) {
        this.upvoteCount = Math.max(0, upvoteCount);
    }

    public void updatePriorityScore(int priorityScore) {
        this.priorityScore = Math.max(0, Math.min(priorityScore, 100));
    }

    public void updatePriorityMetadata(int score, PriorityLevel level, Double confidence,
                                       String modelVersion, PrioritySource source,
                                       Instant calculatedAt, boolean requiresReview) {
        updatePriorityScore(score);
        this.priorityLevel = level;
        this.priorityConfidence = confidence;
        this.priorityModelVersion = modelVersion;
        this.prioritySource = source;
        this.priorityCalculatedAt = calculatedAt;
        this.priorityRequiresReview = requiresReview;
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public IssueCategory getCategory() {
        return category;
    }

    public ReportStatus getStatus() {
        return status;
    }

    public double getLatitude() {
        return latitude;
    }

    public double getLongitude() {
        return longitude;
    }

    public String getAddressText() {
        return addressText;
    }

    public String getBeforePhotoUrl() {
        return beforePhotoUrl;
    }

    public String getAfterPhotoUrl() {
        return afterPhotoUrl;
    }

    public boolean isAnonymous() {
        return anonymous;
    }

    public int getUpvoteCount() {
        return upvoteCount;
    }

    public int getPriorityScore() {
        return priorityScore;
    }
    public PriorityLevel getPriorityLevel() { return priorityLevel; }
    public Double getPriorityConfidence() { return priorityConfidence; }
    public String getPriorityModelVersion() { return priorityModelVersion; }
    public PrioritySource getPrioritySource() { return prioritySource; }
    public Instant getPriorityCalculatedAt() { return priorityCalculatedAt; }
    public boolean isPriorityRequiresReview() { return priorityRequiresReview; }
    public PriorityConfirmationStatus getPriorityConfirmationStatus() { return priorityConfirmationStatus == null ? PriorityConfirmationStatus.UNREVIEWED : priorityConfirmationStatus; }
    public PriorityLevel getConfirmedPriorityLevel() { return confirmedPriorityLevel; }
    public User getPriorityConfirmedBy() { return priorityConfirmedBy; }
    public Instant getPriorityConfirmedAt() { return priorityConfirmedAt; }
    public String getPriorityOverrideReason() { return priorityOverrideReason; }
    public void updatePriorityConfirmation(PriorityConfirmationStatus status, PriorityLevel level, User user, Instant at, String reason) {
        if (status == null || level == null || user == null || at == null) throw new IllegalArgumentException("Confirmation data is required");
        this.priorityConfirmationStatus=status; this.confirmedPriorityLevel=level; this.priorityConfirmedBy=user; this.priorityConfirmedAt=at;
        this.priorityOverrideReason=reason == null || reason.isBlank() ? null : reason.trim();
    }

    public UUID getLinkedTaskId() {
        return linkedTaskId;
    }

    public Point getLocation() {
        return location;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public User getCreatedBy() {
        return createdBy;
    }
}
