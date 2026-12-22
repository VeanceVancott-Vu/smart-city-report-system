ALTER TABLE tasks ADD COLUMN denial_reason TEXT;
ALTER TABLE tasks ADD COLUMN work_attempt_id UUID;
UPDATE tasks SET denial_reason=description WHERE status='DENIED';

CREATE TABLE task_submissions (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    round_number INTEGER NOT NULL,
    submitted_at TIMESTAMPTZ NOT NULL,
    staff_note TEXT,
    denial_reason TEXT,
    UNIQUE (task_id, round_number)
);

CREATE TABLE task_submission_photos (
    submission_id UUID NOT NULL REFERENCES task_submissions(id) ON DELETE CASCADE,
    report_id UUID NOT NULL,
    title VARCHAR(120) NOT NULL,
    category VARCHAR(40) NOT NULL,
    description TEXT NOT NULL,
    before_photo_url VARCHAR(2048),
    after_photo_url VARCHAR(2048) NOT NULL,
    ai_status VARCHAR(20) NOT NULL CHECK (ai_status IN
        ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'DISABLED')),
    review_priority VARCHAR(10) CHECK (review_priority IN ('HIGH', 'LOW')),
    assessment JSONB,
    error_message TEXT,
    attempts INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    lease_token UUID,
    PRIMARY KEY (submission_id, report_id)
);

CREATE INDEX idx_submission_photo_jobs ON task_submission_photos (ai_status, available_at);
CREATE INDEX idx_submission_photo_before ON task_submission_photos (before_photo_url);
CREATE INDEX idx_submission_photo_after ON task_submission_photos (after_photo_url);
