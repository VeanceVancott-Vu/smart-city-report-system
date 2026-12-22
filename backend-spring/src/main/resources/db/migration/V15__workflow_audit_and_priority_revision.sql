ALTER TABLE reports
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD COLUMN cancelled_by UUID REFERENCES users(id),
    ADD COLUMN cancel_reason TEXT,
    ADD COLUMN priority_revision BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN priority_applied_revision BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN priority_calculation_status VARCHAR(16) NOT NULL DEFAULT 'STALE'
        CHECK (priority_calculation_status IN ('CURRENT','PENDING','FAILED','DISABLED','STALE'));

ALTER TABLE task_submissions
    ADD COLUMN review_decision VARCHAR(16) CHECK (review_decision IN ('APPROVED','DENIED')),
    ADD COLUMN reviewed_by UUID REFERENCES users(id),
    ADD COLUMN reviewed_at TIMESTAMPTZ;

-- Existing links are observed at migration time; their original start time is unknown.
CREATE TABLE task_report_assignments (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES tasks(id),
    report_id UUID NOT NULL REFERENCES reports(id),
    linked_at TIMESTAMPTZ,
    observed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    ended_at TIMESTAMPTZ,
    ended_by UUID REFERENCES users(id),
    end_reason VARCHAR(32),
    title VARCHAR(120),
    before_photo_url VARCHAR(2048),
    after_photo_url VARCHAR(2048)
);
CREATE UNIQUE INDEX idx_current_report_assignment ON task_report_assignments(report_id) WHERE ended_at IS NULL;
CREATE INDEX idx_assignment_task ON task_report_assignments(task_id);
INSERT INTO task_report_assignments(id,task_id,report_id,title,before_photo_url,after_photo_url)
SELECT gen_random_uuid(), linked_task_id, id,title,before_photo_url,after_photo_url FROM reports WHERE linked_task_id IS NOT NULL;

ALTER TABLE reports ADD COLUMN priority_claim_token UUID,
    ADD COLUMN priority_claim_revision BIGINT,
    ADD COLUMN priority_claim_until TIMESTAMPTZ;
