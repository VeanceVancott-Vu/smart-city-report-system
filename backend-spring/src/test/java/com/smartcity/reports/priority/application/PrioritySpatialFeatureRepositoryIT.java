package com.smartcity.reports.priority.application;

import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import com.smartcity.reports.user.persistence.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("postgis-test")
@Transactional
class PrioritySpatialFeatureRepositoryIT {
    private static final double CENTER_LAT = 16.0678;
    private static final double CENTER_LNG = 108.2208;
    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PrioritySpatialFeatureService spatialFeatureService;
    private User citizen;

    @BeforeEach
    void setUp() {
        citizen = userRepository.save(new User("spatial-" + UUID.randomUUID() + "@test.local", "Spatial Test", "hash", UserRole.CITIZEN));
    }

    @Test
    void calculatesAllSpatialFeaturesWithRealPostgis() {
        Report current = saveReport("current", CENTER_LAT, CENTER_LNG, IssueCategory.ROAD_DAMAGE, ReportStatus.SUBMITTED, Instant.now());
        saveReport("near-same-category", CENTER_LAT + 0.0007, CENTER_LNG, IssueCategory.ROAD_DAMAGE, ReportStatus.SUBMITTED, Instant.now());
        saveReport("near-different-category", CENTER_LAT + 0.0012, CENTER_LNG, IssueCategory.GARBAGE, ReportStatus.SUBMITTED, Instant.now());
        saveReport("between-300-and-500", CENTER_LAT + 0.0034, CENTER_LNG, IssueCategory.GARBAGE, ReportStatus.SUBMITTED, Instant.now());
        saveReport("near-fixed", CENTER_LAT + 0.0005, CENTER_LNG, IssueCategory.ROAD_DAMAGE, ReportStatus.FIXED, Instant.now());
        saveReport("near-cancelled", CENTER_LAT + 0.0005, CENTER_LNG + 0.0001, IssueCategory.ROAD_DAMAGE, ReportStatus.CANCELLED, Instant.now());
        saveReport("near-old", CENTER_LAT + 0.0006, CENTER_LNG, IssueCategory.ROAD_DAMAGE, ReportStatus.SUBMITTED, Instant.now().minus(8, ChronoUnit.DAYS));
        saveReport("outside-500", CENTER_LAT + 0.0060, CENTER_LNG, IssueCategory.ROAD_DAMAGE, ReportStatus.SUBMITTED, Instant.now());
        PrioritySpatialFeatures features = spatialFeatureService.featuresFor(current.getId());
        assertThat(features.spatialFeaturesAvailable()).isTrue();
        assertThat(features.nearbyReportCount300m()).isEqualTo(3);
        assertThat(features.sameCategoryReportCount300m()).isEqualTo(2);
        assertThat(features.activeReportCount300m()).isEqualTo(3);
        assertThat(features.nearbyReportCount500m()).isEqualTo(4);
        assertThat(features.reportsLast7Days500m()).isEqualTo(3);
    }

    @Test void excludesTheCurrentReportFromEverySpatialCount() {
        Report current = saveReport("self-only", CENTER_LAT, CENTER_LNG, IssueCategory.ROAD_DAMAGE, ReportStatus.SUBMITTED, Instant.now());
        PrioritySpatialFeatures features = spatialFeatureService.featuresFor(current.getId());
        assertThat(features.spatialFeaturesAvailable()).isTrue();
        assertThat(features.nearbyReportCount300m()).isZero();
        assertThat(features.sameCategoryReportCount300m()).isZero();
        assertThat(features.activeReportCount300m()).isZero();
        assertThat(features.nearbyReportCount500m()).isZero();
        assertThat(features.reportsLast7Days500m()).isZero();
    }

    @Test void returnsUnavailableFeaturesForUnknownReport() {
        PrioritySpatialFeatures features = spatialFeatureService.featuresFor(UUID.randomUUID());
        assertThat(features.spatialFeaturesAvailable()).isFalse();
        assertThat(features.nearbyReportCount300m()).isZero();
        assertThat(features.sameCategoryReportCount300m()).isZero();
        assertThat(features.activeReportCount300m()).isZero();
        assertThat(features.nearbyReportCount500m()).isZero();
        assertThat(features.reportsLast7Days500m()).isZero();
    }

    private Report saveReport(String title, double latitude, double longitude, IssueCategory category, ReportStatus status, Instant createdAt) {
        Report report = new Report(title, "Spatial integration test", category, latitude, longitude, "Test address", null, false, citizen);
        applyStatus(report, status); report.setCreatedAt(createdAt); report.setUpdatedAt(createdAt);
        return reportRepository.saveAndFlush(report);
    }
    private static void applyStatus(Report report, ReportStatus status) {
        switch (status) { case SUBMITTED -> { } case IN_PROGRESS -> report.markInProgress(); case FIXED -> report.fix(); case CANCELLED -> report.cancel(); }
    }
}
