package com.smartcity.reports.files.application;

import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.domain.UserRole;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;

/** Metadata row locks serialize attachment and expiration; no network I/O here. */
@Service
public class FileAccessService {
    private final JdbcTemplate jdbc;
    private final FileStorageService storage;
    public FileAccessService(JdbcTemplate jdbc, FileStorageService storage) { this.jdbc = jdbc; this.storage=storage; }

    public void validateBefore(String url, User user) {
        var row = lock(url);
        if (!url.startsWith("/uploads/report-before/") || !user.getId().equals(row.get("uploaded_by_user_id")))
            throw new AccessDeniedException("Use a before photo you uploaded yourself");
        storage.load(url);
    }

    public void validateAfter(String url, User user, Instant started, UUID task, UUID report) {
        var row = lock(url);
        Object created = row.get("created_at");
        Instant uploaded = created instanceof java.sql.Timestamp timestamp ? timestamp.toInstant()
            : ((java.time.OffsetDateTime) created).toInstant();
        var links = jdbc.query("SELECT linked_at FROM task_report_assignments WHERE task_id=? AND report_id=? AND ended_at IS NULL",
                (rs,n) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(), task, report);
        Instant linked = links.isEmpty() ? null : links.get(0);
        if (!url.startsWith("/uploads/report-after/") || !user.getId().equals(row.get("uploaded_by_user_id"))
                || started == null || uploaded.isBefore(started) || (linked != null && uploaded.isBefore(linked)))
            throw new IllegalArgumentException("Upload a new after photo after this work attempt and report assignment");
        storage.load(url);
    }

    private java.util.Map<String,Object> lock(String url) {
        if (url == null || !url.startsWith("/uploads/")) throw new IllegalArgumentException("Uploaded photo required");
        var rows = jdbc.queryForList("SELECT * FROM file_metadata WHERE storage_key=? FOR UPDATE", url.substring(9));
        if (rows.isEmpty()) throw new IllegalArgumentException("Photo expired or unavailable; upload again");
        return rows.get(0);
    }

    @Transactional(readOnly=true)
    public void requireReadable(String url, User user) {
        if (user == null) throw new AccessDeniedException("Authentication required");
        boolean overseer = user.getRole() == UserRole.OVERSEER;
        boolean allowed = Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT
              EXISTS(SELECT 1 FROM reports r LEFT JOIN tasks t ON t.id=r.linked_task_id
                WHERE (r.before_photo_url=? OR r.after_photo_url=?) AND
                (r.created_by_user_id=? OR ? OR t.assigned_staff_id=? OR
                  ((r.before_photo_url=? OR r.status='FIXED') AND
                    (r.status IN ('SUBMITTED','IN_PROGRESS') OR
                     EXISTS(SELECT 1 FROM report_upvotes v WHERE v.report_id=r.id AND v.user_id=?)))))
              OR EXISTS(SELECT 1 FROM task_submission_photos p JOIN task_submissions s ON s.id=p.submission_id
                JOIN tasks t ON t.id=s.task_id WHERE (p.before_photo_url=? OR p.after_photo_url=?)
                AND (? OR t.assigned_staff_id=? OR EXISTS(SELECT 1 FROM reports r WHERE r.id=p.report_id AND r.created_by_user_id=?)))
              OR EXISTS(SELECT 1 FROM task_report_assignments a JOIN tasks t ON t.id=a.task_id
                WHERE (a.before_photo_url=? OR a.after_photo_url=?) AND (? OR t.assigned_staff_id=?))
              OR EXISTS(SELECT 1 FROM file_metadata f WHERE f.storage_key=? AND f.uploaded_by_user_id=?
                AND NOT EXISTS(SELECT 1 FROM task_submission_photos p WHERE p.before_photo_url=? OR p.after_photo_url=?)
                AND NOT EXISTS(SELECT 1 FROM task_report_assignments a WHERE a.before_photo_url=? OR a.after_photo_url=?))
            """, Boolean.class, url,url,user.getId(),overseer,user.getId(),url,user.getId(),
                url,url,overseer,user.getId(),user.getId(),url,url,overseer,user.getId(),url.substring(9),user.getId(),url,url,url,url));
        if (!allowed) throw new AccessDeniedException("Photo is not visible to this user");
    }

    public boolean referenced(String url) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM reports WHERE before_photo_url=? OR after_photo_url=?)
            OR EXISTS(SELECT 1 FROM task_submission_photos WHERE before_photo_url=? OR after_photo_url=?)
            OR EXISTS(SELECT 1 FROM task_report_assignments WHERE before_photo_url=? OR after_photo_url=?)
            OR EXISTS(SELECT 1 FROM duplicate_checks WHERE before_photo_url=? AND expires_at>NOW())
            """, Boolean.class,url,url,url,url,url,url,url));
    }
}
