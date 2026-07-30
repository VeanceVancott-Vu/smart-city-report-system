package com.smartcity.reports.priority.application;

import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.persistence.ReportRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

@Service
public class DefaultPriorityScoringService implements PriorityScoringService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultPriorityScoringService.class);
    private static final int MAX_FAST_API_BATCH_SIZE = 500;

    private final ReportRepository reportRepository;
    private final PriorityScoringClient priorityScoringClient;
    private final PriorityPredictionPersistenceService persistenceService;

    public DefaultPriorityScoringService(
            ReportRepository reportRepository,
            PriorityScoringClient priorityScoringClient,
            PriorityPredictionPersistenceService persistenceService
    ) {
        this.reportRepository = reportRepository;
        this.priorityScoringClient = priorityScoringClient;
        this.persistenceService = persistenceService;
    }

    @Override
    public void recalculate(UUID reportId) {
        recalculateBatch(List.of(reportId));
    }

    @Override
    public void recalculateBatch(List<UUID> reportIds) {
        if (reportIds == null || reportIds.isEmpty()) {
            return;
        }

        List<UUID> distinctIds = new LinkedHashSet<>(reportIds).stream().toList();
        for (int start = 0; start < distinctIds.size(); start += MAX_FAST_API_BATCH_SIZE) {
            List<UUID> batchIds = distinctIds.subList(start, Math.min(start + MAX_FAST_API_BATCH_SIZE, distinctIds.size()));
            recalculateSingleBatch(batchIds);
        }
    }

    private void recalculateSingleBatch(List<UUID> reportIds) {
        List<Report> reports = reportRepository.findAllById(reportIds);
        if (reports.isEmpty()) {
            return;
        }

        try {
            priorityScoringClient.calculatePriorities(List.copyOf(reports)).stream()
                    .filter(prediction -> prediction.priorityScore() >= 0 && prediction.priorityScore() <= 100
                            && prediction.priorityLevel() != null
                            && prediction.modelVersion() != null && !prediction.modelVersion().isBlank())
                    .forEach(persistenceService::persist);
        } catch (RuntimeException exception) {
            LOGGER.warn("Priority recalculation failed for {} report(s); keeping stored scores", reports.size(), exception);
        }
    }

}
