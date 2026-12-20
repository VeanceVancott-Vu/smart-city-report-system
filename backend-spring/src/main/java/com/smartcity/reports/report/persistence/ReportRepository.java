package com.smartcity.reports.report.persistence;

import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReportRepository extends JpaRepository<Report, UUID>, JpaSpecificationExecutor<Report> {

    @Query("SELECT r.linkedTaskId FROM Report r WHERE r.id = :id")
    Optional<UUID> findLinkedTaskId(@Param("id") UUID id);

    boolean existsByBeforePhotoUrl(String beforePhotoUrl);

    boolean existsByBeforePhotoUrlAndIdNot(String beforePhotoUrl, UUID id);

    boolean existsByAfterPhotoUrl(String afterPhotoUrl);

    boolean existsByAfterPhotoUrlAndIdNot(String afterPhotoUrl, UUID id);

    Optional<Report> findFirstByTitleAndCreatedBy_EmailIgnoreCase(String title, String creatorEmail);

    Page<Report> findByStatus(ReportStatus status, Pageable pageable);

    @Query(value = """
      SELECT COUNT(*) FILTER (WHERE ST_DWithin(n.location::geography,c.location::geography,300)) AS nearbyReportCount300m,
       COUNT(*) FILTER (WHERE n.category=c.category AND ST_DWithin(n.location::geography,c.location::geography,300)) AS sameCategoryReportCount300m,
       COUNT(*) FILTER (WHERE ST_DWithin(n.location::geography,c.location::geography,300)) AS activeReportCount300m,
       COUNT(*) FILTER (WHERE ST_DWithin(n.location::geography,c.location::geography,500)) AS nearbyReportCount500m,
       COUNT(*) FILTER (WHERE n.created_at >= NOW() AT TIME ZONE 'UTC' - INTERVAL '7 days' AND ST_DWithin(n.location::geography,c.location::geography,500)) AS reportsLast7Days500m
      FROM reports c LEFT JOIN reports n ON n.id<>c.id AND n.status='SUBMITTED'
      WHERE c.id=:reportId GROUP BY c.id,c.location,c.category
      """, nativeQuery = true)
    Optional<PrioritySpatialFeaturesProjection> findPrioritySpatialFeatures(@Param("reportId") UUID reportId);

    @Query("""
            SELECT report.status AS status, COUNT(report) AS count
            FROM Report report
            WHERE report.createdBy.id = :creatorId
            GROUP BY report.status
            """)
    List<ReportStatusCount> countByCreatorGroupedByStatus(@Param("creatorId") UUID creatorId);

    @Query(value = """
            SELECT *
            FROM reports
            WHERE status = 'SUBMITTED'
              AND ST_Intersects(
                location,
                ST_MakeEnvelope(:minLng, :minLat, :maxLng, :maxLat, 4326)
            )
            ORDER BY priority_score DESC, upvote_count DESC, created_at DESC
            """, nativeQuery = true)
    List<Report> findSubmittedWithinBounds(
            @Param("minLat") double minLat,
            @Param("minLng") double minLng,
            @Param("maxLat") double maxLat,
            @Param("maxLng") double maxLng
    );

    @Query(value = """
            SELECT *
            FROM reports
            WHERE ST_Intersects(
                location,
                ST_MakeEnvelope(:minLng, :minLat, :maxLng, :maxLat, 4326)
            )
            ORDER BY priority_score DESC, upvote_count DESC, created_at DESC
            """, nativeQuery = true)
    List<Report> findWithinBounds(
            @Param("minLat") double minLat,
            @Param("minLng") double minLng,
            @Param("maxLat") double maxLat,
            @Param("maxLng") double maxLng
    );

    interface ReportStatusCount {
        ReportStatus getStatus();

        long getCount();
    }
    interface PrioritySpatialFeaturesProjection { int getNearbyReportCount300m(); int getSameCategoryReportCount300m(); int getActiveReportCount300m(); int getNearbyReportCount500m(); int getReportsLast7Days500m(); }
}
