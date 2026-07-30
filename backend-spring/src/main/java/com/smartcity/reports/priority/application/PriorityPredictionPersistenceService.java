package com.smartcity.reports.priority.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.priority.domain.PrioritySource;
import com.smartcity.reports.priority.domain.ReportPriorityPrediction;
import com.smartcity.reports.priority.persistence.ReportPriorityPredictionRepository;
import com.smartcity.reports.report.persistence.ReportRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;

@Service
public class PriorityPredictionPersistenceService {
    private final ReportRepository reportRepository;
    private final ReportPriorityPredictionRepository predictionRepository;
    private final ObjectMapper objectMapper;

    public PriorityPredictionPersistenceService(ReportRepository reportRepository,
                                                ReportPriorityPredictionRepository predictionRepository,
                                                ObjectMapper objectMapper) {
        this.reportRepository = reportRepository;
        this.predictionRepository = predictionRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void persist(PriorityScoringClient.PriorityPrediction prediction) {
        reportRepository.findById(prediction.reportId()).ifPresent(report -> {
            Instant calculatedAt = Instant.now();
            report.updatePriorityMetadata(prediction.priorityScore(), prediction.priorityLevel(), prediction.confidence(),
                    prediction.modelVersion(), PrioritySource.RULE_BASED, calculatedAt, false);
            reportRepository.save(report);
            predictionRepository.save(new ReportPriorityPrediction(
                    report, prediction.priorityScore(), prediction.priorityLevel(), prediction.confidence(),
                    prediction.modelVersion(), PrioritySource.RULE_BASED, json(prediction.componentScores()),
                    json(prediction.reasons()), json(prediction.featureSnapshot()), false, calculatedAt
            ));
        });
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize priority prediction metadata", exception);
        }
    }
}
