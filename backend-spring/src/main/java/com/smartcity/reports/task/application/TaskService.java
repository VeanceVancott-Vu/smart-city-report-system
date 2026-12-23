package com.smartcity.reports.task.application;

import com.smartcity.reports.common.ResourceNotFoundException;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.task.api.AssignTaskRequest;
import com.smartcity.reports.task.api.CompleteTaskRequest;
import com.smartcity.reports.task.api.CreateTaskRequest;
import com.smartcity.reports.task.api.DenyTaskRequest;
import com.smartcity.reports.task.api.TaskListResponse;
import com.smartcity.reports.task.api.TaskResponse;
import com.smartcity.reports.task.api.UpdateTaskRequest;
import com.smartcity.reports.task.domain.Task;
import com.smartcity.reports.task.domain.TaskStatus;
import com.smartcity.reports.task.persistence.TaskRepository;
import com.smartcity.reports.task.review.TaskSubmissionStore;
import com.smartcity.reports.files.application.FileReferenceCleanupService;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import com.smartcity.reports.user.persistence.UserRepository;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class TaskService {

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartcity.reports.files.application.FileAccessService fileAccess;

    private void requireMembership(Task task, Long expected) {
        if (expected == null || expected != task.getMembershipRevision())
            throw new com.smartcity.reports.common.WorkflowConflictException("Task scope changed or client needs updating. Reload the task.");
    }

    @Transactional
    public TaskResponse addReports(UUID id, java.util.List<UUID> ids, Long revision, User user) {
        requireOverseer(user);
        Task task = getTaskForUpdate(id);
        requireMembership(task, revision);
        if (task.getStatus() != TaskStatus.NEW && task.getStatus() != TaskStatus.ASSIGNED && task.getStatus() != TaskStatus.IN_PROGRESS)
            throw new com.smartcity.reports.common.WorkflowConflictException("Task cannot accept reports. Keep the report separate for additional work.");
        if (ids == null || ids.isEmpty() || ids.size() > 100) throw new IllegalArgumentException("Select 1-100 reports");
        var wanted = new LinkedHashSet<UUID>();
        task.getReports().forEach(r -> wanted.add(r.getId()));
        wanted.addAll(ids);
        syncReports(task, wanted, user);
        taskRepository.flush();
        return taskMapper.toResponse(task);
    }

    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entityManager;
    private final TaskRepository taskRepository;
    private final ReportRepository reportRepository;
    private final UserRepository userRepository;
    private final TaskMapper taskMapper;
    private final Clock clock;
    private final TaskSubmissionStore submissions;
    private final FileReferenceCleanupService cleanup;

    public TaskService(
            TaskRepository taskRepository,
            ReportRepository reportRepository,
            UserRepository userRepository,
            TaskMapper taskMapper,
            Clock clock,
            TaskSubmissionStore submissions,
            FileReferenceCleanupService cleanup
    ) {
        this.taskRepository = taskRepository;
        this.reportRepository = reportRepository;
        this.userRepository = userRepository;
        this.taskMapper = taskMapper;
        this.clock = clock;
        this.submissions = submissions;
        this.cleanup = cleanup;
    }

    @Transactional
    public TaskResponse createTask(CreateTaskRequest request, User currentUser) {
        requireOverseer(currentUser);
        User assignedStaff = resolveStaff(request.assignedStaffId());
        User overseer = userRepository.getReferenceById(currentUser.getId());

        Task task = new Task(
                request.title(),
                request.description(),
                request.category(),
                request.latitude(),
                request.longitude(),
                request.addressText(),
                request.priorityScoreOrZero(),
                assignedStaff,
                overseer
        );

        Task savedTask = taskRepository.saveAndFlush(task);
        syncReports(savedTask, request.reportIds(), currentUser);
        return taskMapper.toResponse(savedTask);
    }

    @Transactional(readOnly = true)
    public TaskListResponse getTasks(User currentUser) {
        requireAuthenticated(currentUser);
        if (currentUser.getRole() == UserRole.CITIZEN) {
            throw new AccessDeniedException("Citizens cannot access tasks");
        }

        List<Task> tasks = currentUser.getRole() == UserRole.OVERSEER
                ? taskRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt"))
                : taskRepository.findByAssignedStaff_IdOrderByCreatedAtDesc(currentUser.getId());

        var histories = submissions.histories(tasks.stream().map(Task::getId).toList(), true);
        var historicalIds = submissions.historicalTaskIds(tasks.stream().map(Task::getId).toList());
        return new TaskListResponse(tasks.stream()
                .map(task -> taskMapper.toResponse(task, histories.getOrDefault(task.getId(), List.of()), false, historicalIds.contains(task.getId())))
                .toList());
    }

    @Transactional(readOnly = true)
    public TaskResponse getTask(UUID id, User currentUser) {
        requireAuthenticated(currentUser);
        Task task = getTaskEntity(id);
        ensureCanView(task, currentUser);
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse updateTask(UUID id, UpdateTaskRequest request, User currentUser) {
        requireOverseer(currentUser);
        Task task = getTaskForUpdate(id);
        if (!canEdit(task.getStatus())) {
            throw new IllegalArgumentException("Only new or assigned tasks can be edited");
        }
        task.updateDetails(
                request.title(),
                request.description(),
                request.category(),
                request.latitude(),
                request.longitude(),
                request.addressText(),
                request.priorityScore(),
                request.staffNote()
        );

        if (request.reportIds() != null) {
            requireMembership(task, request.expectedMembershipRevision());
            syncReports(task, request.reportIds(), currentUser);
        }
        taskRepository.flush();
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse assignTask(UUID id, AssignTaskRequest request, User currentUser) {
        requireOverseer(currentUser);
        Task task = getTaskForUpdate(id);
        if (task.getStatus() != TaskStatus.NEW) {
            throw new IllegalArgumentException("Only new tasks can be assigned");
        }
        task.assign(resolveStaff(request.assignedStaffId()));
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse startTask(UUID id, User currentUser) {
        requireStaff(currentUser);
        Task task = getTaskForUpdate(id);
        lockCurrentReports(task);
        ensureAssignedStaff(task, currentUser);
        if (task.getStatus() != TaskStatus.ASSIGNED && task.getStatus() != TaskStatus.DENIED) {
            throw new IllegalArgumentException("Only assigned or denied tasks can be started");
        }

        if (task.getStatus() == TaskStatus.DENIED || task.getStatus() == TaskStatus.ASSIGNED) {
            for (Report report : task.getReports()) {
                String oldPhoto = report.getAfterPhotoUrl();
                report.updateAfterPhoto(null);
                reportRepository.flush();
                cleanup.deleteIfUnused(oldPhoto, report.getId());
            }
        }
        task.start(Instant.now(clock));
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse completeTask(UUID id, CompleteTaskRequest request, User currentUser) {
        requireStaff(currentUser);
        Task task = getTaskForUpdate(id);
        lockCurrentReports(task);
        ensureAssignedStaff(task, currentUser);
        UUID expectedAttempt = request == null ? null : request.workAttemptId();
        requireMembership(task, request == null ? null : request.expectedMembershipRevision());
        UUID previousSubmission = submissions.latestId(id);
        if (expectedAttempt != null && !Objects.equals(expectedAttempt, task.getWorkAttemptId())) {
            throw new IllegalArgumentException("Work attempt changed. Reload the task.");
        }
        if (previousSubmission != null && task.getStatus() == TaskStatus.DONE) {
            return taskMapper.toResponse(task);
        }
        if (task.getStatus() != TaskStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("Only in-progress tasks can be completed");
        }
        if (previousSubmission != null && expectedAttempt == null) {
            throw new IllegalArgumentException("Work attempt is required. Reload the task.");
        }

        if (!task.getReports().isEmpty()) {
            ensureAllReportsHaveAfterPhotos(task);
        }
        task.complete(Instant.now(clock), request == null ? null : request.staffNote());
        submissions.submit(task, task.getSubmittedAt());
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse approveTask(UUID id, UUID submissionId, User currentUser) {
        requireOverseer(currentUser);
        Task task = getTaskForUpdate(id);
        if (task.getStatus() != TaskStatus.DONE && task.getStatus() != TaskStatus.PENDING_REVIEW) {
            throw new IllegalArgumentException("Only done or pending-review tasks can be approved");
        }
        ensureCurrentSubmission(id, submissionId);
        lockCurrentReports(task);
        Instant now = Instant.now(clock);
        submissions.recordDecision(submissionId, id, "APPROVED", currentUser.getId(), now, null);
        task.approve(now);
        task.getReports().stream().filter(r -> id.equals(r.getLinkedTaskId()) && r.getStatus() == ReportStatus.IN_PROGRESS).forEach(Report::fix);
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse denyTask(UUID id, DenyTaskRequest request, UUID submissionId, User currentUser) {
        requireOverseer(currentUser);
        Task task = getTaskForUpdate(id);
        if (task.getStatus() != TaskStatus.DONE && task.getStatus() != TaskStatus.PENDING_REVIEW) {
            throw new IllegalArgumentException("Only done or pending-review tasks can be denied");
        }
        ensureCurrentSubmission(id, submissionId);
        Instant now = Instant.now(clock);
        task.deny(now, request.note());
        submissions.recordDecision(submissionId, id, "DENIED", currentUser.getId(), now, task.getDenialReason());
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse closeTask(UUID id, User currentUser) {
        requireOverseer(currentUser);
        Task task = getTaskForUpdate(id);
        if (task.getStatus() != TaskStatus.APPROVED) {
            throw new IllegalArgumentException("Only approved tasks can be closed");
        }
        task.close(Instant.now(clock));
        return taskMapper.toResponse(task);
    }

    @Transactional
    public TaskResponse cancelTask(UUID id, User currentUser) {
        requireOverseer(currentUser);
        Task task = getTaskForUpdate(id);
        if (task.getStatus() == TaskStatus.CANCELLED) return taskMapper.toResponse(task);
        if (!(task.getStatus() == TaskStatus.NEW || task.getStatus() == TaskStatus.ASSIGNED ||
              task.getStatus() == TaskStatus.IN_PROGRESS || task.getStatus() == TaskStatus.DENIED))
            throw new IllegalArgumentException("Only new, assigned, in-progress or denied tasks can be cancelled");
        lockCurrentReports(task);
        for (Report report : List.copyOf(task.getReports())) {
            submissions.unlinked(id, report.getId(), currentUser.getId(), "TASK_CANCELLED", Instant.now(clock));
            task.unlinkReport(report);
            if (id.equals(report.getLinkedTaskId())) report.unlinkFromTask(id);
        }
        task.membershipChanged();
        task.cancel();
        return taskMapper.toResponse(task);
    }

    @Transactional
    public void deleteTask(UUID id, User currentUser) {
        requireOverseer(currentUser);
        Task task = getTaskForUpdate(id);
        if (!canDelete(task.getStatus())) {
            throw new IllegalArgumentException("Only new, assigned, or in-progress tasks can be deleted");
        }
        if (submissions.hasHistory(id) || task.getStartedAt() != null || !task.getReports().isEmpty())
            throw new IllegalArgumentException("Task history must be preserved; cancel the task instead");
        List<Report> linkedReports = List.copyOf(task.getReports());
        for (Report report : linkedReports) {
            task.unlinkReport(report);
            report.unlinkFromTask(task.getId());
        }
        taskRepository.delete(task);
        taskRepository.flush();
    }

    private void syncReports(Task task, Collection<UUID> reportIds, User currentUser) {
        if (reportIds != null && reportIds.stream().anyMatch(Objects::isNull))
            throw new IllegalArgumentException("Report IDs must not contain null");
        Set<UUID> desiredIds = reportIds == null ? Set.of() : new LinkedHashSet<>(reportIds);

        // All workflow locks follow Task -> Report UUID order. Single-report flows never lock a Task afterwards.
        var idsToLock = new java.util.TreeSet<UUID>(desiredIds);
        task.getReports().forEach(r -> idsToLock.add(r.getId()));
        if (!idsToLock.isEmpty()) refreshLocked(reportRepository.findAllByIdForUpdate(idsToLock));
        List<Report> currentReports = List.copyOf(task.getReports());
        boolean changed = !desiredIds.equals(currentReports.stream().map(Report::getId).collect(java.util.stream.Collectors.toSet()));
        for (Report report : currentReports) {
            if (!desiredIds.contains(report.getId())) {
                submissions.unlinked(task.getId(), report.getId(), currentUser.getId(), "UNLINKED", Instant.now(clock));
                task.unlinkReport(report);
                report.unlinkFromTask(task.getId());
            }
        }

        List<Report> desiredReports = loadReports(desiredIds);
        for (Report report : desiredReports) {
            ensureReportCanLinkToTask(report, task.getId());
            if (report.getLinkedTaskId() == null) {
                // A photo from a previous assignment is never evidence for this assignment.
                report.updateAfterPhoto(null);
                reportRepository.flush();
                submissions.linked(task.getId(),report.getId(),Instant.now(clock));
            }
            task.linkReport(report);
            report.linkToTask(task.getId());
        }
        if (changed) task.membershipChanged();
    }

    private void lockCurrentReports(Task task) {
        if (!task.getReports().isEmpty()) refreshLocked(reportRepository.findAllByIdForUpdate(task.getReports().stream().map(Report::getId).sorted().toList()));
    }

    private void refreshLocked(List<Report> reports) {
        if (entityManager != null) for (Report report : reports) entityManager.refresh(report, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
    }
    private List<Report> loadReports(Set<UUID> reportIds) {
        if (reportIds.isEmpty()) {
            return List.of();
        }

        List<Report> reports = reportRepository.findAllById(reportIds);
        if (reports.size() != reportIds.size()) {
            throw new ResourceNotFoundException("One or more reports were not found");
        }
        return reports;
    }

    private void ensureReportCanLinkToTask(Report report, UUID taskId) {
        UUID linkedTaskId = report.getLinkedTaskId();
        if (linkedTaskId != null && !linkedTaskId.equals(taskId)) {
            throw new IllegalArgumentException("Report is already linked to another task: " + report.getId());
        }
        if (linkedTaskId == null && report.getStatus() != ReportStatus.SUBMITTED) {
            throw new IllegalArgumentException("Only submitted reports can be linked to a task: " + report.getId());
        }
    }

    private void ensureAllReportsHaveAfterPhotos(Task task) {
        boolean missingAfterPhoto = task.getReports().stream()
                .anyMatch(report -> report.getAfterPhotoUrl() == null || report.getAfterPhotoUrl().isBlank());
        if (missingAfterPhoto) {
            throw new IllegalArgumentException(
                    "Every linked report must have an after photo before completing the task"
            );
        }
        if (fileAccess != null) for (Report report : task.getReports())
            fileAccess.validateAfter(report.getAfterPhotoUrl(), task.getAssignedStaff(), task.getStartedAt(), task.getId(), report.getId());
    }

    private User resolveStaff(UUID staffId) {
        if (staffId == null) {
            return null;
        }

        User staff = userRepository.findById(staffId)
                .filter(User::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Staff user not found: " + staffId));
        if (staff.getRole() != UserRole.STAFF) {
            throw new IllegalArgumentException("Assigned user must have STAFF role");
        }
        return staff;
    }

    private Task getTaskEntity(UUID id) {
        return taskRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + id));
    }

    private Task getTaskForUpdate(UUID id) {
        return taskRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + id));
    }

    private void ensureCurrentSubmission(UUID id, UUID submissionId) {
        if (!Objects.equals(submissions.latestId(id), submissionId)) {
            throw new IllegalArgumentException("Submission changed. Reload the task before reviewing.");
        }
    }

    private void ensureCanView(Task task, User currentUser) {
        if (currentUser.getRole() == UserRole.OVERSEER) {
            return;
        }
        if (currentUser.getRole() == UserRole.STAFF && isAssignedTo(task, currentUser)) {
            return;
        }
        throw new AccessDeniedException("Task is not visible to this user");
    }

    private void ensureAssignedStaff(Task task, User currentUser) {
        if (!isAssignedTo(task, currentUser)) {
            throw new AccessDeniedException("Task is not assigned to this staff user");
        }
    }

    private boolean isAssignedTo(Task task, User currentUser) {
        return task.getAssignedStaff() != null
                && task.getAssignedStaff().getId().equals(currentUser.getId());
    }

    private boolean canEdit(TaskStatus status) {
        return status == TaskStatus.NEW || status == TaskStatus.ASSIGNED;
    }

    private boolean canDelete(TaskStatus status) {
        return status == TaskStatus.NEW
                || status == TaskStatus.ASSIGNED
                || status == TaskStatus.IN_PROGRESS;
    }

    private void requireOverseer(User currentUser) {
        requireAuthenticated(currentUser);
        if (currentUser.getRole() != UserRole.OVERSEER) {
            throw new AccessDeniedException("Only overseers can manage tasks");
        }
    }

    private void requireStaff(User currentUser) {
        requireAuthenticated(currentUser);
        if (currentUser.getRole() != UserRole.STAFF) {
            throw new AccessDeniedException("Only staff can update assigned task progress");
        }
    }

    private void requireAuthenticated(User currentUser) {
        if (currentUser == null) {
            throw new AccessDeniedException("Authentication required");
        }
    }
}
