package com.smartcity.reports.priority.application;

import com.smartcity.reports.priority.config.PrioritySchedulingProperties;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.report.persistence.ReportRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class PriorityRecalculationScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(PriorityRecalculationScheduler.class);

    private final ReportRepository reportRepository;
    private final PriorityScoringService priorityScoringService;
    private final PrioritySchedulingProperties properties;

    public PriorityRecalculationScheduler(
            ReportRepository reportRepository,
            PriorityScoringService priorityScoringService,
            PrioritySchedulingProperties properties
    ) {
        this.reportRepository = reportRepository;
        this.priorityScoringService = priorityScoringService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${app.priority-scoring.schedule.fixed-delay-ms}")
    public void recalculateActiveReports() {
        int pageNumber = 0;
        int successCount = 0;
        int failureCount = 0;
        int batchSize = Math.min(500, Math.max(1, properties.batchSize()));
        Page<Report> page;
        do {
            page = reportRepository.findByStatus(
                    ReportStatus.SUBMITTED,
                    PageRequest.of(pageNumber++, batchSize, Sort.by("id"))
            );
            List<UUID> reportIds = page.getContent().stream().map(Report::getId).toList();
            if (!reportIds.isEmpty()) {
                try {
                    priorityScoringService.recalculateBatch(reportIds);
                    successCount += reportIds.size();
                } catch (RuntimeException exception) {
                    failureCount += reportIds.size();
                    LOGGER.warn("Scheduled priority recalculation failed for batch of {} report(s)", reportIds.size(), exception);
                }
            }
        } while (page.hasNext());
        LOGGER.info("Scheduled priority recalculation completed: successes={}, failures={}", successCount, failureCount);
    }
}
