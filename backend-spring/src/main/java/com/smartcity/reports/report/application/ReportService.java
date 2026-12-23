package com.smartcity.reports.report.application;

import com.smartcity.reports.common.ResourceNotFoundException;
import com.smartcity.reports.files.api.FileUploadResponse;
import com.smartcity.reports.files.application.FileReferenceCleanupService;
import com.smartcity.reports.files.application.FileStorageService;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.priority.application.PriorityScoringRequestedEvent;
import com.smartcity.reports.report.api.CreateReportRequest;
import com.smartcity.reports.report.api.ReportListResponse;
import com.smartcity.reports.report.api.ReportMapPinResponse;
import com.smartcity.reports.report.api.ReportResponse;
import com.smartcity.reports.report.api.ReportUpvoteResponse;
import com.smartcity.reports.report.api.UpdateReportAfterPhotoRequest;
import com.smartcity.reports.report.api.UpdateReportRequest;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.report.persistence.ReportUpvoteRepository;
import com.smartcity.reports.task.domain.Task;
import com.smartcity.reports.task.domain.TaskStatus;
import com.smartcity.reports.task.persistence.TaskRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class ReportService {

    @Autowired private com.smartcity.reports.files.application.FileAccessService fileAccess;
    @Autowired private com.smartcity.reports.duplicates.DuplicateService duplicates;

    private final ReportRepository reportRepository;
    private final ReportUpvoteRepository reportUpvoteRepository;
    private final ReportMapper reportMapper;
    private final FileReferenceCleanupService fileReferenceCleanupService;
    private final TaskRepository taskRepository;
    private final FileStorageService fileStorageService;
    private final ApplicationEventPublisher eventPublisher;

    public ReportService(
            ReportRepository reportRepository,
            ReportUpvoteRepository reportUpvoteRepository,
            ReportMapper reportMapper,
            FileReferenceCleanupService fileReferenceCleanupService
    ) {
        this(
                reportRepository,
                reportUpvoteRepository,
                reportMapper,
                fileReferenceCleanupService,
                null,
                null,
                null
        );
    }

    public ReportService(
            ReportRepository reportRepository,
            ReportUpvoteRepository reportUpvoteRepository,
            ReportMapper reportMapper,
            FileReferenceCleanupService fileReferenceCleanupService,
            TaskRepository taskRepository,
            FileStorageService fileStorageService
    ) {
        this(
                reportRepository,
                reportUpvoteRepository,
                reportMapper,
                fileReferenceCleanupService,
                taskRepository,
                fileStorageService,
                null
        );
    }

    @Autowired
    public ReportService(
            ReportRepository reportRepository,
            ReportUpvoteRepository reportUpvoteRepository,
            ReportMapper reportMapper,
            FileReferenceCleanupService fileReferenceCleanupService,
            TaskRepository taskRepository,
            FileStorageService fileStorageService,
            ApplicationEventPublisher eventPublisher
    ) {
        this.reportRepository = reportRepository;
        this.reportUpvoteRepository = reportUpvoteRepository;
        this.reportMapper = reportMapper;
        this.fileReferenceCleanupService = fileReferenceCleanupService;
        this.taskRepository = taskRepository;
        this.fileStorageService = fileStorageService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public ReportResponse createReport(CreateReportRequest request, User currentUser) {
        requireAuthenticated(currentUser);
        if (currentUser.getRole() != UserRole.CITIZEN) {
            throw new AccessDeniedException("Only citizens can create reports");
        }

        UUID existing = duplicates == null ? null : duplicates.reserve(request, currentUser);
        if (existing != null) return toResponse(getReportEntity(existing), currentUser);
        if (fileAccess != null) fileAccess.validateBefore(request.beforePhotoUrl(), currentUser);
        Report report = new Report(
                request.title(),
                request.description(),
                request.category(),
                request.latitude(),
                request.longitude(),
                request.addressText(),
                request.beforePhotoUrl(),
                request.isAnonymous(),
                currentUser
        );

        Report savedReport = reportRepository.save(report);
        if (duplicates != null) {
            reportRepository.flush();
            duplicates.created(request, savedReport.getId(), currentUser);
        }
        savedReport.requestPriorityRecalculation();
        publishPriorityRecalculation(savedReport.getId());
        return toResponse(savedReport, currentUser);
    }

    @Transactional
    public ReportListResponse getReports(
            User currentUser,
            boolean mine,
            ReportStatus status,
            IssueCategory category
    ) {
        requireAuthenticated(currentUser);
        Specification<Report> filters = buildFilters(currentUser, mine, status, category);
        List<Report> reports = new ArrayList<>(reportRepository
                .findAll(filters, Sort.by(Sort.Direction.DESC, "createdAt")));
        if (currentUser.getRole() == UserRole.OVERSEER) {
            reports.sort(java.util.Comparator.comparingInt(Report::getPriorityScore)
                    .reversed()
                    .thenComparing(
                            Report::getCreatedAt,
                            java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())
                    ));
        }
        List<ReportResponse> responses = reports
                .stream()
                .map(report -> toResponse(report, currentUser))
                .toList();
        return new ReportListResponse(responses);
    }

    @Transactional(readOnly = true)
    public ReportResponse getReport(UUID id, User currentUser) {
        requireAuthenticated(currentUser);
        Report report = getReportEntity(id);
        ensureCanView(report, currentUser);
        return toResponse(report, currentUser);
    }

    @Transactional
    public ReportResponse updateReport(UUID id, UpdateReportRequest request, User currentUser) {
        requireAuthenticated(currentUser);
        Report report = getLockedReport(id);
        ensureCanEdit(report, currentUser);
        String previousBeforePhotoUrl = report.getBeforePhotoUrl();
        ensureBeforePhotoCanBeReplaced(report, request.beforePhotoUrl());
        if (fileAccess != null && !Objects.equals(previousBeforePhotoUrl, request.beforePhotoUrl()))
            fileAccess.validateBefore(request.beforePhotoUrl(), currentUser);

        report.updateDetails(
                request.title(),
                request.description(),
                request.category(),
                request.latitude(),
                request.longitude(),
                request.addressText(),
                request.beforePhotoUrl()
        );
        if (!Objects.equals(previousBeforePhotoUrl, request.beforePhotoUrl())) {
            reportRepository.flush();
            fileReferenceCleanupService.deleteIfUnused(previousBeforePhotoUrl, report.getId());
        }
        report.requestPriorityRecalculation();
        publishPriorityRecalculation(report.getId());
        return toResponse(report, currentUser);
    }

    @Transactional
    public ReportResponse updateAfterPhoto(
            UUID id,
            UpdateReportAfterPhotoRequest request,
            User currentUser
    ) {
        requireAuthenticated(currentUser);
        requireStaff(currentUser);

        Task task = lockStaffPhotoTask(id, currentUser);
        Report report = getLockedReport(id);
        ensureLinkedToTask(report, task);
        fileStorageService.validateReportAfter(request.afterPhotoUrl().trim(), currentUser, task.getStartedAt());
        if (fileAccess != null) fileAccess.validateAfter(request.afterPhotoUrl().trim(), currentUser, task.getStartedAt(), task.getId(), id);
        return replaceAfterPhoto(report, request.afterPhotoUrl().trim(), currentUser);
    }

    private ReportResponse replaceAfterPhoto(Report report, String url, User currentUser) {
        String previousAfterPhotoUrl = report.getAfterPhotoUrl();
        report.updateAfterPhoto(url);
        if (!Objects.equals(previousAfterPhotoUrl, report.getAfterPhotoUrl())) {
            reportRepository.flush();
            fileReferenceCleanupService.deleteIfUnused(previousAfterPhotoUrl, report.getId());
        }
        return toResponse(report, currentUser);
    }
    @Transactional
    public ReportResponse uploadAfterPhoto(
            UUID id,
            MultipartFile file,
            User currentUser
    ) {
        requireAuthenticated(currentUser);
        requireStaff(currentUser);

        Task task = lockStaffPhotoTask(id, currentUser);
        Report report = getLockedReport(id);
        ensureLinkedToTask(report, task);
        if (fileStorageService == null) {
            throw new IllegalStateException("File storage is not configured");
        }

        FileUploadResponse uploaded = fileStorageService.uploadReportAfter(file, currentUser);
        try {
            return replaceAfterPhoto(report, uploaded.fileUrl(), currentUser);
        } catch (RuntimeException exception) {
            try {
                fileStorageService.delete(uploaded.fileUrl());
            } catch (RuntimeException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
    }


    @Transactional
    public ReportResponse cancelReport(UUID id, User currentUser) { return cancelReport(id, null, currentUser); }

    @Transactional
    public ReportResponse cancelReport(UUID id, String reason, User currentUser) {
        requireAuthenticated(currentUser);
        Report report = getLockedReport(id);
        ensureCanCancel(report, currentUser);
        report.cancel(currentUser, reason, java.time.Instant.now());
        return toResponse(report, currentUser);
    }

    @Transactional
    public ReportResponse fixReport(UUID id, User currentUser) {
        requireAuthenticated(currentUser);
        if (currentUser.getRole() != UserRole.OVERSEER) {
            throw new AccessDeniedException("Only overseers can fix reports");
        }

        Report report = getLockedReport(id);
        if (report.getLinkedTaskId() != null) throw new IllegalArgumentException("Review the current task instead of fixing its report directly");
        if (report.getStatus() == ReportStatus.CANCELLED) throw new IllegalArgumentException("Cancelled reports cannot be fixed");
        report.fix();
        return toResponse(report, currentUser);
    }

    @Transactional
    public ReportUpvoteResponse upvoteReport(UUID id, User currentUser) {
        requireAuthenticated(currentUser);
        requireCitizen(currentUser, "Only citizens can upvote reports");
        Report report = getLockedReport(id);
        ensureCanReceiveUpvote(report);
        if (isOwner(report, currentUser)) {
            throw new IllegalArgumentException("Creators cannot upvote their own reports");
        }

        int inserted = reportUpvoteRepository.insertIfAbsent(id, currentUser.getId());
        if (inserted == 1) {
            report.requestPriorityRecalculation();
            publishPriorityRecalculation(report.getId());
        }
        return syncUpvoteSummary(report, true);
    }

    @Transactional
    public ReportUpvoteResponse removeUpvote(UUID id, User currentUser) {
        requireAuthenticated(currentUser);
        requireCitizen(currentUser, "Only citizens can remove report upvotes");
        Report report = getLockedReport(id);
        ensureCanReceiveUpvote(report);
        if (reportUpvoteRepository.deleteByReport_IdAndUser_Id(id, currentUser.getId()) > 0) {
            report.requestPriorityRecalculation();
            publishPriorityRecalculation(report.getId());
        }
        return syncUpvoteSummary(report, false);
    }

    @Transactional(readOnly = true)
    public List<ReportMapPinResponse> getReportsForMap(
            double minLat,
            double minLng,
            double maxLat,
            double maxLng,
            User currentUser
    ) {
        requireAuthenticated(currentUser);
        validateBounds(minLat, minLng, maxLat, maxLng);
        List<Report> reports;
        if (currentUser.getRole() == UserRole.CITIZEN) {
            reports = reportRepository.findSubmittedWithinBounds(minLat, minLng, maxLat, maxLng);
        } else {
            reports = reportRepository.findWithinBounds(minLat, minLng, maxLat, maxLng);
        }
        return reports.stream()
                .map(report -> reportMapper.toMapPinResponse(report, currentUser))
                .toList();
    }

    private Specification<Report> buildFilters(
            User currentUser,
            boolean mine,
            ReportStatus status,
            IssueCategory category
    ) {
        return (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (mine || currentUser.getRole() == UserRole.CITIZEN) {
                predicates.add(criteriaBuilder.equal(root.get("createdBy").get("id"), currentUser.getId()));
            }
            if (status != null) {
                predicates.add(criteriaBuilder.equal(root.get("status"), status));
            }
            if (category != null) {
                predicates.add(criteriaBuilder.equal(root.get("category"), category));
            }

            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    private Report getLockedReport(UUID id) {
        return reportRepository.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Report not found: " + id));
    }

    private Report getReportEntity(UUID id) {
        return reportRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Report not found: " + id));
    }

    private ReportResponse toResponse(Report report, User currentUser) {
        User assignedStaff = null;
        UUID linkedTaskId = report.getLinkedTaskId();
        if (taskRepository != null && linkedTaskId != null) {
            assignedStaff = taskRepository.findById(linkedTaskId)
                    .map(Task::getAssignedStaff)
                    .orElse(null);
        }
        return reportMapper.toResponse(report, assignedStaff, currentUser);
    }

    private ReportUpvoteResponse syncUpvoteSummary(Report report, boolean hasUpvoted) {
        int upvoteCount = Math.toIntExact(reportUpvoteRepository.countByReport_Id(report.getId()));
        report.updateUpvoteCount(upvoteCount);
        return reportMapper.toUpvoteResponse(report, hasUpvoted);
    }

    private void publishPriorityRecalculation(UUID reportId) {
        if (eventPublisher != null && reportId != null) {
            eventPublisher.publishEvent(new PriorityScoringRequestedEvent(reportId));
        }
    }

    private void ensureCanReceiveUpvote(Report report) {
        if (report.getStatus() != ReportStatus.SUBMITTED && report.getStatus() != ReportStatus.IN_PROGRESS) {
            throw new com.smartcity.reports.common.WorkflowConflictException("Report is no longer open. Reload suggestions or submit a new incident.");
        }
    }

    private void ensureCanView(Report report, User currentUser) {
        if (!canView(report, currentUser)) {
            throw new AccessDeniedException("Report is not visible to this user");
        }
    }

    private boolean canView(Report report, User currentUser) {
        return currentUser.getRole() == UserRole.OVERSEER
                || currentUser.getRole() == UserRole.STAFF
                || isOwner(report, currentUser)
                || (currentUser.getRole() == UserRole.CITIZEN
                        && report.getStatus() == ReportStatus.SUBMITTED);
    }

    private void ensureCanEdit(Report report, User currentUser) {
        if (report.getStatus() == ReportStatus.CANCELLED) throw new IllegalArgumentException("Cancelled reports cannot be edited");
        if (currentUser.getRole() == UserRole.OVERSEER) {
            return;
        }
        if (currentUser.getRole() == UserRole.CITIZEN
                && isOwner(report, currentUser)
                && report.getStatus() == ReportStatus.SUBMITTED) {
            return;
        }
        throw new AccessDeniedException("Report cannot be edited by this user");
    }

    private void ensureBeforePhotoCanBeReplaced(Report report, String requestedBeforePhotoUrl) {
        if (Objects.equals(report.getBeforePhotoUrl(), requestedBeforePhotoUrl)) {
            return;
        }
        if (report.getStatus() != ReportStatus.SUBMITTED) {
            throw new IllegalArgumentException("Before photo can only be replaced while report is SUBMITTED");
        }
    }

    private Task lockStaffPhotoTask(UUID reportId, User currentUser) {
        UUID linkedTaskId = reportRepository.findLinkedTaskId(reportId).orElse(null);
        if (linkedTaskId == null || taskRepository == null) {
            throw new AccessDeniedException("Only staff assigned to the linked task can upload report after photos");
        }

        Task task = taskRepository.findByIdForUpdate(linkedTaskId)
                .orElseThrow(() -> new ResourceNotFoundException("Linked task not found: " + linkedTaskId));
        if (task.getAssignedStaff() == null
                || !task.getAssignedStaff().getId().equals(currentUser.getId())) {
            throw new AccessDeniedException("Only staff assigned to the linked task can upload report after photos");
        }
        if (task.getStatus() != TaskStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("After photos can only be uploaded while the task is in progress");
        }
        return task;
    }

    private void ensureLinkedToTask(Report report, Task task) {
        if (!Objects.equals(report.getLinkedTaskId(), task.getId())) {
            throw new IllegalArgumentException("Report is no longer linked to this task");
        }
    }

    private void ensureCanCancel(Report report, User currentUser) {
        if (currentUser.getRole() != UserRole.OVERSEER &&
            !(currentUser.getRole() == UserRole.CITIZEN && isOwner(report, currentUser)))
            throw new AccessDeniedException("Report cannot be cancelled by this user");
        if (report.getStatus() != ReportStatus.CANCELLED &&
            (report.getStatus() != ReportStatus.SUBMITTED || report.getLinkedTaskId() != null))
            throw new IllegalArgumentException("Only unassigned submitted reports can be cancelled");
    }

    private boolean isOwner(Report report, User currentUser) {
        return report.getCreatedBy().getId().equals(currentUser.getId());
    }

    private void requireAuthenticated(User currentUser) {
        if (currentUser == null) {
            throw new AccessDeniedException("Authentication required");
        }
    }

    private void requireStaff(User currentUser) {
        if (currentUser.getRole() != UserRole.STAFF) {
            throw new AccessDeniedException("Only staff can upload report after photos");
        }
    }

    private void requireCitizen(User currentUser, String message) {
        if (currentUser.getRole() != UserRole.CITIZEN) {
            throw new AccessDeniedException(message);
        }
    }

    private void validateBounds(double minLat, double minLng, double maxLat, double maxLng) {
        if (minLat > maxLat) {
            throw new IllegalArgumentException("minLat must be less than or equal to maxLat");
        }
        if (minLng > maxLng) {
            throw new IllegalArgumentException("minLng must be less than or equal to maxLng");
        }
    }
}
