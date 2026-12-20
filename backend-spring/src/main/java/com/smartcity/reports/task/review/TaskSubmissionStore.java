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

    public List<TaskSubmission> history(UUID taskId) {
        return jdbc.query("""
                SELECT * FROM task_submissions WHERE task_id=? ORDER BY round_number DESC
                """, (rs, row) -> new TaskSubmission(rs.getObject("id", UUID.class),
                rs.getInt("round_number"), rs.getTimestamp("submitted_at").toInstant(),
                rs.getString("staff_note"), rs.getString("denial_reason"),
                photos(rs.getObject("id", UUID.class))), taskId);
    }

    public UUID latestId(UUID taskId) {
        return jdbc.query("""
                SELECT id FROM task_submissions WHERE task_id=? ORDER BY round_number DESC LIMIT 1
                """, (rs, row) -> rs.getObject("id", UUID.class), taskId).stream().findFirst().orElse(null);
    }

    public void recordDenial(UUID submissionId, String reason) {
        if (submissionId != null) {
            jdbc.update("UPDATE task_submissions SET denial_reason=? WHERE id=?", reason, submissionId);
        }
    }

    public boolean referencesPhoto(String url) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM task_submission_photos
                WHERE before_photo_url=? OR after_photo_url=?)
                """, Boolean.class, url, url));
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
                    SELECT submission_id, report_id FROM task_submission_photos
                    WHERE ai_status IN ('PENDING','RUNNING') AND available_at<=NOW() AND attempts<3
                    ORDER BY available_at, submission_id, report_id LIMIT 1 FOR UPDATE SKIP LOCKED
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
