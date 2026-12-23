package com.smartcity.reports.files.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Duration;

@Component
public class DraftFileCleanup {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final FileAccessService access;
    private final FileStorageService storage;
    private final Duration ttl;
    public DraftFileCleanup(JdbcTemplate jdbc, org.springframework.transaction.PlatformTransactionManager manager,
            FileAccessService access, FileStorageService storage, @Value("${app.duplicates.draft-ttl:24h}") Duration ttl) {
        this.jdbc=jdbc; this.tx=new TransactionTemplate(manager); this.access=access; this.storage=storage; this.ttl=ttl;
    }
    @Scheduled(fixedDelayString="${app.duplicates.cleanup-ms:3600000}")
    public void clean() {
        tx.executeWithoutResult(s -> jdbc.update("DELETE FROM duplicate_checks WHERE expires_at < NOW()"));
        // Each small transaction locks metadata before rechecking all references.
        var keys=jdbc.queryForList("SELECT storage_key FROM file_metadata WHERE created_at < NOW() - (? * INTERVAL '1 second') ORDER BY created_at LIMIT 100",String.class,ttl.toSeconds());
        for (String key:keys) tx.executeWithoutResult(s -> {
            var rows=jdbc.queryForList("SELECT id FROM file_metadata WHERE storage_key=? FOR UPDATE SKIP LOCKED",key);
            String url="/uploads/"+key;
            if (rows.isEmpty() || access.referenced(url)) return;
            jdbc.update("INSERT INTO file_deletion_jobs(storage_key) VALUES(?) ON CONFLICT DO NOTHING",key);
            jdbc.update("DELETE FROM file_metadata WHERE storage_key=?",key);
        });
        // Bytes are removed only after the reference/metadata transaction commits.
        // A failed disk deletion remains queued for the next collection.
        for(String key:jdbc.queryForList("SELECT storage_key FROM file_deletion_jobs ORDER BY created_at LIMIT 100",String.class)) {
            try { storage.deleteBytes("/uploads/"+key); jdbc.update("DELETE FROM file_deletion_jobs WHERE storage_key=?",key); }
            catch(FileStorageException ignored) { /* retain durable deletion job */ }
        }
    }
}
