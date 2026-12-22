package com.smartcity.reports.task.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.task.domain.Task;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TaskSubmissionStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final boolean enabled;

    public TaskSubmissionStore(JdbcTemplate jdbc, ObjectMapper json,
                               @Value("${app.photo-review.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.json = json;
        this.enabled = enabled;
    }

    // Called inside the task transaction, with the task row locked.
    public void submit(Task task, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO task_submissions(id, task_id, round_number, submitted_at, staff_note)
                SELECT ?, ?, COALESCE(MAX(round_number), 0) + 1, ?, ?
                FROM task_submissions WHERE task_id = ?
                """, id, task.getId(), Timestamp.from(now), task.getStaffNote(), task.getId());
        for (Report report : task.getReports()) {
            Boolean reused = jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM task_submission_photos p
                    JOIN task_submissions s ON s.id=p.submission_id
                    WHERE s.task_id=? AND p.report_id=? AND p.after_photo_url=?)
                    """, Boolean.class, task.getId(), report.getId(), report.getAfterPhotoUrl());
            if (Boolean.TRUE.equals(reused)) {
                throw new IllegalArgumentException("Upload a new after photo for report " + report.getId());
            }
            jdbc.update("""
                    INSERT INTO task_submission_photos(submission_id, report_id, title, category,
                        description, before_photo_url, after_photo_url, ai_status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, report.getId(), report.getTitle(), report.getCategory().name(),
                    report.getDescription(), report.getBeforePhotoUrl(), report.getAfterPhotoUrl(),
                    enabled ? "PENDING" : "DISABLED");
        }
    }

    public List<TaskSubmission> history(UUID taskId) { return histories(List.of(taskId), false).getOrDefault(taskId, List.of()); }

    // Two queries for the whole list, rather than a query per task and per round.
    public java.util.Map<UUID,List<TaskSubmission>> histories(List<UUID> taskIds, boolean latestOnly) {
        if (taskIds.isEmpty()) return java.util.Map.of();
        var named = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
        var params = java.util.Map.of("ids", taskIds);
        String select = latestOnly ? "SELECT DISTINCT ON (task_id) * FROM task_submissions WHERE task_id IN (:ids) ORDER BY task_id,round_number DESC"
            : "SELECT * FROM task_submissions WHERE task_id IN (:ids) ORDER BY task_id,round_number DESC";
        var rows = named.queryForList(select, params);
        if (rows.isEmpty()) return java.util.Map.of();
        var pairs = new java.util.HashMap<UUID,List<TaskSubmission.PhotoPair>>();
        named.query("SELECT * FROM task_submission_photos WHERE submission_id IN (:ids) ORDER BY report_id",
            java.util.Map.of("ids", rows.stream().map(r -> r.get("id")).toList()), rs -> {
                UUID id = rs.getObject("submission_id",UUID.class);
                pairs.computeIfAbsent(id, k -> new java.util.ArrayList<>()).add(photo(rs));
            });
        var result = new java.util.HashMap<UUID,List<TaskSubmission>>();
        for (var r : rows) {
            UUID id = (UUID)r.get("id");
            result.computeIfAbsent((UUID)r.get("task_id"), k -> new java.util.ArrayList<>()).add(
                new TaskSubmission(id, ((Number)r.get("round_number")).intValue(), instant(r.get("submitted_at")),
                    (String)r.get("staff_note"), (String)r.get("denial_reason"), pairs.getOrDefault(id,List.of()),
                    (String)r.get("review_decision"), (UUID)r.get("reviewed_by"), instant(r.get("reviewed_at"))));
        }
        return result;
    }
    private Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof java.time.OffsetDateTime v) return v.toInstant();
        return ((Timestamp)value).toInstant();
    }

    public record Assignment(UUID reportId, Instant linkedAt, Instant observedAt, Instant endedAt, UUID endedBy, String endReason, String title, String beforePhotoUrl, String afterPhotoUrl) {}
    public List<Assignment> assignments(UUID taskId) {
        return jdbc.query("SELECT * FROM task_report_assignments WHERE task_id=? ORDER BY observed_at,id", (rs,n) ->
            new Assignment(rs.getObject("report_id",UUID.class), instant(rs.getObject("linked_at")),
                instant(rs.getObject("observed_at")), instant(rs.getObject("ended_at")), rs.getObject("ended_by",UUID.class), rs.getString("end_reason"), rs.getString("title"), rs.getString("before_photo_url"), rs.getString("after_photo_url")), taskId);
    }
    public java.util.Set<UUID> historicalTaskIds(List<UUID> ids) {
        if (ids.isEmpty()) return java.util.Set.of();
        var named=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
        return new java.util.HashSet<>(named.query("SELECT task_id FROM task_submissions WHERE task_id IN (:ids) UNION SELECT task_id FROM task_report_assignments WHERE task_id IN (:ids)",java.util.Map.of("ids",ids),(rs,n)->rs.getObject("task_id",UUID.class)));
    }
    public boolean hasHistory(UUID taskId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM task_submissions WHERE task_id=?) OR EXISTS(SELECT 1 FROM task_report_assignments WHERE task_id=?)", Boolean.class, taskId, taskId));
    }
    public void linked(UUID taskId, UUID reportId, Instant now) {
        jdbc.update("INSERT INTO task_report_assignments(id,task_id,report_id,linked_at,title,before_photo_url,after_photo_url) SELECT ?,?,?,?,title,before_photo_url,after_photo_url FROM reports WHERE id=? ON CONFLICT (report_id) WHERE ended_at IS NULL DO NOTHING",
            UUID.randomUUID(),taskId,reportId,Timestamp.from(now),reportId);
    }
    public void unlinked(UUID taskId, UUID reportId, UUID actor, String reason, Instant now) {
        jdbc.update("UPDATE task_report_assignments a SET ended_at=?,ended_by=?,end_reason=?,title=r.title,before_photo_url=r.before_photo_url,after_photo_url=r.after_photo_url FROM reports r WHERE a.task_id=? AND a.report_id=? AND a.ended_at IS NULL AND r.id=a.report_id",
            Timestamp.from(now),actor,reason,taskId,reportId);
    }
    public void recordDecision(UUID submissionId, UUID taskId, String decision, UUID actor, Instant now, String reason) {
        // Legacy tasks without any submission retain unknown historical decision data.
        if (submissionId == null) return;
        int changed = jdbc.update("UPDATE task_submissions SET review_decision=?,reviewed_by=?,reviewed_at=?,denial_reason=? WHERE id=? AND task_id=? AND review_decision IS NULL",
            decision,actor,Timestamp.from(now),reason,submissionId,taskId);
        if (changed != 1) throw new IllegalArgumentException("Submission was already reviewed");
    }

    public UUID latestId(UUID taskId) {
        return jdbc.query("""
                SELECT id FROM task_submissions WHERE task_id=? ORDER BY round_number DESC LIMIT 1
                """, (rs, row) -> rs.getObject("id", UUID.class), taskId).stream().findFirst().orElse(null);
    }

    public boolean referencesPhoto(String url) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM task_submission_photos
                WHERE before_photo_url=? OR after_photo_url=?) OR EXISTS(SELECT 1 FROM task_report_assignments WHERE before_photo_url=? OR after_photo_url=?)
                """, Boolean.class, url, url, url, url));
    }

    private List<TaskSubmission.PhotoPair> photos(UUID submissionId) {
        return jdbc.query("""
                SELECT * FROM task_submission_photos WHERE submission_id=? ORDER BY report_id
                """, (rs, row) -> photo(rs), submissionId);
    }

    private TaskSubmission.PhotoPair photo(ResultSet rs) throws SQLException {
        String assessment = rs.getString("assessment");
        String status = rs.getString("ai_status");
        if (!enabled && (status.equals("PENDING") || status.equals("RUNNING"))) {
            status = "DISABLED";
        }
        return new TaskSubmission.PhotoPair(rs.getObject("report_id", UUID.class), rs.getString("title"),
                rs.getString("category"), rs.getString("description"), rs.getString("before_photo_url"),
                rs.getString("after_photo_url"), status, rs.getString("review_priority"),
                assessment == null ? null : decode(assessment), rs.getString("error_message"));
    }

    public record Job(UUID submissionId, UUID reportId, UUID token, int attempts,
                      String category, String description, String beforeUrl, String afterUrl) {}

    // The database atomically assigns one pair to one worker. An expired lease can be reclaimed.
    public Optional<Job> claim() {
        jdbc.update("""
                UPDATE task_submission_photos SET ai_status='FAILED', error_message='Retry limit reached',
                    lease_token=NULL
                WHERE ai_status IN ('PENDING','RUNNING') AND attempts>=3 AND available_at<=NOW()
                """);
        UUID token = UUID.randomUUID();
        return jdbc.query("""
                WITH candidate AS (
                    SELECT ph.submission_id, ph.report_id FROM tasks t
                    JOIN task_submissions s ON s.task_id=t.id
                    JOIN task_submission_photos ph ON ph.submission_id=s.id
                    WHERE t.status<>'CANCELLED' AND ph.ai_status IN ('PENDING','RUNNING')
                      AND ph.available_at<=NOW() AND ph.attempts<3
                    ORDER BY ph.available_at, ph.submission_id, ph.report_id LIMIT 1
                    FOR UPDATE OF t, ph SKIP LOCKED
                )
                UPDATE task_submission_photos p SET ai_status='RUNNING', attempts=p.attempts+1,
                    lease_token=?, available_at=NOW()+INTERVAL '5 minutes', error_message=NULL
                FROM candidate c WHERE p.submission_id=c.submission_id AND p.report_id=c.report_id
                RETURNING p.*
                """, (rs, row) -> new Job(rs.getObject("submission_id", UUID.class),
                rs.getObject("report_id", UUID.class), token, rs.getInt("attempts"),
                rs.getString("category"), rs.getString("description"), rs.getString("before_photo_url"),
                rs.getString("after_photo_url")), token).stream().findFirst();
    }

    public void complete(Job job, PhotoAssessment assessment) {
        jdbc.update("""
                UPDATE task_submission_photos SET ai_status='COMPLETED', review_priority=?,
                    assessment=CAST(? AS jsonb), lease_token=NULL, error_message=NULL
                WHERE submission_id=? AND report_id=? AND lease_token=?
                """, assessment.reviewPriority(), encode(assessment), job.submissionId(), job.reportId(), job.token());
    }

    public void fail(Job job, boolean retry, String message) {
        jdbc.update("""
                UPDATE task_submission_photos SET ai_status=?, error_message=?, lease_token=NULL,
                    available_at=NOW()+INTERVAL '15 seconds'
                WHERE submission_id=? AND report_id=? AND lease_token=?
                """, retry && job.attempts() < 3 ? "PENDING" : "FAILED", message,
                job.submissionId(), job.reportId(), job.token());
    }

    private String encode(PhotoAssessment value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot encode assessment", e); }
    }

    private PhotoAssessment decode(String value) {
        try { return json.readValue(value, PhotoAssessment.class); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot decode assessment", e); }
    }
}
