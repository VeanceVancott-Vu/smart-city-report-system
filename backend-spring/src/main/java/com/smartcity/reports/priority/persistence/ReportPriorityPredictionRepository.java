package com.smartcity.reports.priority.persistence;

import com.smartcity.reports.priority.domain.ReportPriorityPrediction;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ReportPriorityPredictionRepository extends JpaRepository<ReportPriorityPrediction, UUID> {
    List<ReportPriorityPrediction> findByReport_IdOrderByCreatedAtDesc(UUID reportId);
}
