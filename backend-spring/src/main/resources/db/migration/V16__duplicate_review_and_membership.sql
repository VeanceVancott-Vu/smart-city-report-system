ALTER TABLE tasks ADD COLUMN membership_revision BIGINT NOT NULL DEFAULT 0;
CREATE TABLE file_deletion_jobs (storage_key VARCHAR(512) PRIMARY KEY, created_at TIMESTAMPTZ NOT NULL DEFAULT NOW());
CREATE INDEX idx_reports_open_geography ON reports USING GIST ((location::geography))
    WHERE status IN ('SUBMITTED','IN_PROGRESS');

CREATE TABLE duplicate_checks (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    draft JSONB NOT NULL,
    draft_revision BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    truncated BOOLEAN NOT NULL DEFAULT FALSE,
    result JSONB NOT NULL DEFAULT '{}',
    before_photo_url VARCHAR(2048) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_duplicate_check_expiry ON duplicate_checks(expires_at);
CREATE TABLE report_duplicate_audits (
    report_id UUID PRIMARY KEY REFERENCES reports(id),
    check_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES users(id),
    checked_at TIMESTAMPTZ NOT NULL,
    draft_revision BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    truncated BOOLEAN NOT NULL,
    result JSONB NOT NULL
);
CREATE TABLE report_creation_requests (
    user_id UUID NOT NULL REFERENCES users(id),
    request_key UUID NOT NULL,
    draft JSONB NOT NULL,
    report_id UUID REFERENCES reports(id),
    PRIMARY KEY(user_id, request_key)
);
CREATE TABLE report_relations (
    id UUID PRIMARY KEY,
    report_id UUID NOT NULL REFERENCES reports(id),
    candidate_id UUID NOT NULL REFERENCES reports(id),
    ai_evidence JSONB NOT NULL DEFAULT '{}',
    citizen_continued BOOLEAN NOT NULL DEFAULT TRUE,
    decision VARCHAR(32) NOT NULL DEFAULT 'UNREVIEWED'
        CHECK(decision IN ('UNREVIEWED','SAME_INCIDENT','DIFFERENT_INCIDENT','RECURRENCE','GROUPED_WORK')),
    revision BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK(report_id <> candidate_id),
    UNIQUE(report_id,candidate_id)
);
CREATE TABLE report_relation_decisions (
    id UUID PRIMARY KEY,
    relation_id UUID NOT NULL REFERENCES report_relations(id),
    revision BIGINT NOT NULL,
    decision VARCHAR(32) NOT NULL,
    actor_id UUID NOT NULL REFERENCES users(id),
    decided_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    reason TEXT NOT NULL,
    UNIQUE(relation_id, revision)
);
CREATE UNIQUE INDEX idx_relation_unordered_pair ON report_relations
    (LEAST(report_id,candidate_id), GREATEST(report_id,candidate_id));
