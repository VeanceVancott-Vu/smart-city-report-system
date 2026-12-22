package com.smartcity.reports.priority.application;
import com.smartcity.reports.report.persistence.ReportRepository;
import org.springframework.stereotype.Service;
import java.util.*;
@Service public class PrioritySpatialFeatureService {
 private final ReportRepository reports;
 public PrioritySpatialFeatureService(ReportRepository reports) { this.reports = reports; }
 public PrioritySpatialFeatures featuresFor(UUID id) { return featuresFor(List.of(id)).getOrDefault(id,PrioritySpatialFeatures.unavailable()); }
 public Map<UUID,PrioritySpatialFeatures> featuresFor(List<UUID> ids) {
  Map<UUID,PrioritySpatialFeatures> result = new HashMap<>();
  if (!ids.isEmpty()) for (var f : reports.findPrioritySpatialFeaturesBatch(ids))
   result.put(f.getReportId(),new PrioritySpatialFeatures(f.getNearbyReportCount300m(),f.getSameCategoryReportCount300m(),
    f.getNearbyReportCount300m(),f.getNearbyReportCount500m(),f.getReportsLast7Days500m(),true));
  return result;
 }
}
