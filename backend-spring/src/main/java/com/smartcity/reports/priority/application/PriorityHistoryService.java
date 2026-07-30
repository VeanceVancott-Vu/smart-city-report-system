package com.smartcity.reports.priority.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.common.ResourceNotFoundException;
import com.smartcity.reports.priority.api.PriorityPredictionHistoryResponse;
import com.smartcity.reports.priority.persistence.ReportPriorityPredictionRepository;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class PriorityHistoryService {
    private final ReportRepository reportRepository;
    private final ReportPriorityPredictionRepository predictionRepository;
    private final ObjectMapper objectMapper;

    public PriorityHistoryService(ReportRepository reportRepository,
                                  ReportPriorityPredictionRepository predictionRepository,
                                  ObjectMapper objectMapper) {
        this.reportRepository = reportRepository;
        this.predictionRepository = predictionRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<PriorityPredictionHistoryResponse> getHistory(UUID reportId, User currentUser) {
        if (currentUser == null) throw new AccessDeniedException("Authentication required");
        if (currentUser.getRole() != UserRole.OVERSEER) {
            throw new AccessDeniedException("Only overseers can view priority history");
        }
        if (!reportRepository.existsById(reportId)) {
            throw new ResourceNotFoundException("Report not found: " + reportId);
        }
        return predictionRepository.findByReport_IdOrderByCreatedAtDesc(reportId).stream()
                .map(prediction -> new PriorityPredictionHistoryResponse(
                        prediction.getId(), prediction.getPriorityScore(), prediction.getPriorityLevel(),
                        prediction.getPriorityConfidence(), prediction.getModelVersion(), prediction.getSource(),
                        readTree(prediction.getComponentScores()), readTree(prediction.getReasons()),
                        readTree(prediction.getFeatureSnapshot()), prediction.isRequiresManualReview(),
                        prediction.getCreatedAt()))
                .toList();
    }

    private com.fasterxml.jackson.databind.JsonNode readTree(String value) {
        try { return objectMapper.readTree(value); }
        catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("Stored priority history contains invalid JSON", exception);
        }
    }
}
