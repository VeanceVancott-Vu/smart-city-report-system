package com.smartcity.reports.priority.application;

/** Counts exclude the scored report and closed (FIXED/CANCELLED) reports; timestamps are UTC. */
public record PrioritySpatialFeatures(int nearbyReportCount300m, int sameCategoryReportCount300m,
                                      int activeReportCount300m, int nearbyReportCount500m,
                                      int reportsLast7Days500m, boolean spatialFeaturesAvailable) {
    public static PrioritySpatialFeatures unavailable() { return new PrioritySpatialFeatures(0, 0, 0, 0, 0, false); }
}
