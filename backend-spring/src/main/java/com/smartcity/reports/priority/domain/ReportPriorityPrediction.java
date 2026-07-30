package com.smartcity.reports.priority.domain;

import com.smartcity.reports.report.domain.Report;
import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.sql.Types;
import java.util.UUID;

@Entity
@Table(name = "report_priority_predictions")
public class ReportPriorityPrediction {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "report_id", nullable = false)
    private Report report;

    @Column(name = "priority_score", nullable = false)
    private int priorityScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority_level", nullable = false)
    private PriorityLevel priorityLevel;

    @JdbcTypeCode(Types.NUMERIC)
    @Column(name = "priority_confidence", precision = 5, scale = 4)
    private Double priorityConfidence;

    @Column(name = "model_version", nullable = false)
    private String modelVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PrioritySource source;

    @Column(name = "component_scores", nullable = false, columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private String componentScores;

    @Column(nullable = false, columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private String reasons;

    @Column(name = "feature_snapshot", nullable = false, columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private String featureSnapshot;

    @Column(name = "requires_manual_review", nullable = false)
    private boolean requiresManualReview;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ReportPriorityPrediction() { }

    public ReportPriorityPrediction(Report report, int priorityScore, PriorityLevel priorityLevel,
                                    Double priorityConfidence, String modelVersion, PrioritySource source,
                                    String componentScores, String reasons, String featureSnapshot,
                                    boolean requiresManualReview, Instant createdAt) {
        this.report = report; this.priorityScore = priorityScore; this.priorityLevel = priorityLevel;
        this.priorityConfidence = priorityConfidence; this.modelVersion = modelVersion; this.source = source;
        this.componentScores = componentScores; this.reasons = reasons; this.featureSnapshot = featureSnapshot;
        this.requiresManualReview = requiresManualReview; this.createdAt = createdAt;
    }
    public UUID getId() { return id; }
    public int getPriorityScore() { return priorityScore; }
    public PriorityLevel getPriorityLevel() { return priorityLevel; }
    public Double getPriorityConfidence() { return priorityConfidence; }
    public String getModelVersion() { return modelVersion; }
    public PrioritySource getSource() { return source; }
    public String getComponentScores() { return componentScores; }
    public String getReasons() { return reasons; }
    public String getFeatureSnapshot() { return featureSnapshot; }
    public boolean isRequiresManualReview() { return requiresManualReview; }
    public Instant getCreatedAt() { return createdAt; }
}
