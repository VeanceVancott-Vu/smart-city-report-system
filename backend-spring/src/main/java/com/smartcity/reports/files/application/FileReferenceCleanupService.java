package com.smartcity.reports.files.application;

import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.task.review.TaskSubmissionStore;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class FileReferenceCleanupService {

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FileAccessService access;

    private final FileStorageService fileStorageService;
    private final ReportRepository reportRepository;
    private final TaskSubmissionStore submissions;

    public FileReferenceCleanupService(
            FileStorageService fileStorageService,
            ReportRepository reportRepository,
            TaskSubmissionStore submissions
    ) {
        this.fileStorageService = fileStorageService;
        this.reportRepository = reportRepository;
        this.submissions = submissions;
    }

    public void deleteIfUnused(
            String fileUrl,
            UUID excludedReportId
    ) {
        // Runtime removal is deferred to the metadata-locked TTL collector. This
        // also protects live duplicate sessions and attachments in other transactions.
        if (access != null) return;
        if (fileUrl == null || !fileUrl.startsWith("/uploads/")) {
            return;
        }

        boolean usedByReportBefore = excludedReportId == null
                ? reportRepository.existsByBeforePhotoUrl(fileUrl)
                : reportRepository.existsByBeforePhotoUrlAndIdNot(fileUrl, excludedReportId);
        boolean usedByReportAfter = excludedReportId == null
                ? reportRepository.existsByAfterPhotoUrl(fileUrl)
                : reportRepository.existsByAfterPhotoUrlAndIdNot(fileUrl, excludedReportId);

        if (!usedByReportBefore && !usedByReportAfter && !submissions.referencesPhoto(fileUrl)) {
            fileStorageService.delete(fileUrl);
        }
    }
}
