package com.smartcity.reports.priority.application;
import com.smartcity.reports.report.persistence.ReportRepository;
import org.springframework.stereotype.Service;
import java.util.UUID;
@Service public class PrioritySpatialFeatureService {
 private final ReportRepository reports;
 public PrioritySpatialFeatureService(ReportRepository reports) { this.reports = reports; }
 public PrioritySpatialFeatures featuresFor(UUID reportId) {
  return reports.findPrioritySpatialFeatures(reportId).map(f -> new PrioritySpatialFeatures(
   f.getNearbyReportCount300m(), f.getSameCategoryReportCount300m(), f.getActiveReportCount300m(),
   f.getNearbyReportCount500m(), f.getReportsLast7Days500m(), true)).orElse(PrioritySpatialFeatures.unavailable());
 }
}
