package com.smartcity.reports.priority.application;

import com.smartcity.reports.report.domain.Report;

import java.util.List;
import java.util.UUID;

public interface PriorityScoringClient {

    default boolean enabled() { return true; }

    List<PriorityPrediction> calculatePriorities(List<Report> reports);

    record PriorityPrediction(
            UUID reportId,
            int priorityScore,
            com.smartcity.reports.priority.domain.PriorityLevel priorityLevel,
            Double confidence,
            String modelVersion,
            java.util.Map<String, Integer> componentScores,
            List<String> reasons,
            java.util.Map<String, Object> featureSnapshot
    ) { }
}
