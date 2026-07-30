ALTER TABLE reports
    ADD COLUMN IF NOT EXISTS priority_level VARCHAR(16) NOT NULL DEFAULT 'LOW',
    ADD COLUMN IF NOT EXISTS priority_confidence NUMERIC(5,4),
    ADD COLUMN IF NOT EXISTS priority_model_version VARCHAR(100),
    ADD COLUMN IF NOT EXISTS priority_source VARCHAR(32) NOT NULL DEFAULT 'BACKFILL',
    ADD COLUMN IF NOT EXISTS priority_calculated_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS priority_requires_review BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE reports
    DROP CONSTRAINT IF EXISTS reports_priority_level_check,
    ADD CONSTRAINT reports_priority_level_check CHECK (priority_level IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL'));

UPDATE reports
SET priority_level = CASE
        WHEN priority_score >= 75 THEN 'CRITICAL'
        WHEN priority_score >= 50 THEN 'HIGH'
        WHEN priority_score >= 25 THEN 'MEDIUM'
        ELSE 'LOW'
    END,
    priority_source = 'BACKFILL',
    priority_model_version = COALESCE(priority_model_version, 'priority-lite-v1'),
    priority_calculated_at = COALESCE(priority_calculated_at, updated_at, created_at),
    priority_requires_review = FALSE;

CREATE TABLE IF NOT EXISTS report_priority_predictions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    report_id UUID NOT NULL REFERENCES reports(id) ON DELETE CASCADE,
    priority_score INTEGER NOT NULL CHECK (priority_score BETWEEN 0 AND 100),
    priority_level VARCHAR(16) NOT NULL CHECK (priority_level IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    priority_confidence NUMERIC(5,4),
    model_version VARCHAR(100) NOT NULL,
    source VARCHAR(32) NOT NULL,
    component_scores JSONB NOT NULL DEFAULT '{}'::jsonb,
    reasons JSONB NOT NULL DEFAULT '[]'::jsonb,
    feature_snapshot JSONB NOT NULL DEFAULT '{}'::jsonb,
    requires_manual_review BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_report_priority_predictions_report_created_at
    ON report_priority_predictions(report_id, created_at DESC);

INSERT INTO report_priority_predictions (
    report_id, priority_score, priority_level, priority_confidence, model_version, source,
    component_scores, reasons, feature_snapshot, requires_manual_review, created_at
)
SELECT id, priority_score, priority_level, priority_confidence,
       COALESCE(priority_model_version, 'priority-lite-v1'), priority_source,
       '{}'::jsonb, '["Backfilled existing priority score."]'::jsonb, '{}'::jsonb,
       priority_requires_review, COALESCE(priority_calculated_at, updated_at, created_at, NOW())
FROM reports
WHERE NOT EXISTS (
    SELECT 1 FROM report_priority_predictions prediction WHERE prediction.report_id = reports.id
);
