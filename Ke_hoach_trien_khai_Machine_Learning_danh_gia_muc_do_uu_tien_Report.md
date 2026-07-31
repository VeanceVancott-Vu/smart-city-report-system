# Machine Learning–Based Report Priority Scoring: Implementation Roadmap

> **Roadmap scope:** This document describes a staged path from the current
> rule-based priority service to a future machine learning (ML) capability. The
> current system must remain rule-based until the data, validation, safety, and
> operational gates in this roadmap have been completed. This document does not
> claim that a trained ML model is currently deployed.

## Implementation Status (as of 2026-07-31)

The status below is based on source-code inspection and targeted verification
on 2026-07-31. The complete FastAPI suite passed (30 tests), and the targeted
Spring priority-scoring suite passed (13 tests).

| Area | Status | Evidence-based summary |
|---|---|---|
| Current scoring engine | Rule-based | FastAPI runs `priority-lite-v2`; no trained ML model, training pipeline, or ML inference artifact exists. |
| Phase 1 / Work Package 1 | Complete, with follow-ups | Scoring has been removed from dashboard reads, centralized, triggered by primary business events, and scheduled. Recalculation triggers are still missing when an upvote is removed or a report moves to a terminal status. |
| Phase 2 / Work Package 2 | Substantially complete | Priority metadata, response details, and prediction history/audit storage are present. Future ML-only probability and feature-version fields are not yet present. |
| Phase 3 | Mostly complete | Database-derived spatial features, bounded batching, and Step 10 report-age scoring are present. Batch enrichment still executes one spatial query per report. |
| Phase 4 | Partial | Timeouts and retention of a previously stored score exist. The priority endpoint has no internal API-key protection, retries are not implemented, and Spring has no local rule fallback for a newly created report with no stored score. |
| Phase 5 / Work Package 4 | Complete | Overseer confirmation, override data, authorization, and the related workflow are implemented. |
| Phase 6 / Work Package 5 | Groundwork only | A JSON feature snapshot is stored. The dedicated Step 16 snapshot table, independent feature builder, dataset export, and dataset validation pipeline are not implemented. |
| Phases 7–20 | Not started | Dataset collection, model training/evaluation, ML inference, shadow mode, hybrid production, ML monitoring, and retraining remain future work. |

**Current position:** Phase 5, Step 15 is the furthest completed formal
milestone. Phase 6, Step 16 is next. Steps 11–12 and the missing recalculation
triggers remain in the backlog.

---

## 1. Overview

### 1.1 Objective

The long-term objective is to evolve the existing fixed-rule
`priority-lite-v2` scoring engine into a future ML-assisted priority system
that can:

- Predict a report's operational priority automatically.
- Return a `priorityScore` in the range 0–100.
- Classify a report into one of four ordered levels:
  - `LOW`
  - `MEDIUM`
  - `HIGH`
  - `CRITICAL`
- Return calibrated prediction confidence.
- Explain the primary factors that influenced a result.
- Allow an Overseer to accept or override a result.
- Retain confirmed outcomes as ground-truth labels for later retraining.
- Keep rule-based scoring as the baseline, fallback mechanism, and safety layer.

### 1.2 Current Architecture

```text
Flutter Web/Mobile
        |
        v
Spring Boot Backend --------------------+
        |                                |
        v                                v
PostgreSQL + PostGIS          FastAPI Priority Service
                              (priority-lite-v2 rules only)
```

Current behavior:

- `priorityScore` is stored in PostgreSQL.
- FastAPI calculates a rule-based score from upvotes, nearby-report density,
  crowded-location signals, category, urgent keywords, and report age.
- Spring Boot is the system of record.
- Flutter reads and displays stored priority data; it does not calculate it.
- If FastAPI fails and a stored score exists, the backend retains that score.
- The current score is **not** produced by machine learning.

### 1.3 Future Target Architecture

```text
Flutter Web/Mobile
        |
        v
Spring Boot Backend (system of record)
        |
        +--> PriorityFeatureBuilder --> PostgreSQL + PostGIS feature queries
        |              |
        |              v
        |      FastAPI ML Scoring Service --> Versioned ML Model
        |              |
        +<-------------+
        |
        v
Safety Rules + Confidence Policy + Fallback
        |
        v
Stored Result + Prediction History + Human Confirmation
```

This target is a future roadmap. Spring Boot remains responsible for business
state and the final decision; FastAPI must not write business records directly.

---

## 2. Implementation Principles

### 2.1 Do Not Replace the Rule Engine Prematurely

Machine learning becomes useful only when the project has:

- Sufficient historical data.
- Labels confirmed by an Overseer.
- Stable and versioned features.
- An audit trail.
- A repeatable evaluation process.
- A reliable fallback mechanism.

Training directly on the current `priorityScore` would merely teach a model to
reproduce the existing rules.

### 2.2 Spring Boot Remains the System of Record

Spring Boot is responsible for persisting reports, building business-domain
inputs, calculating PostGIS features, calling FastAPI, applying safety rules,
storing results and history, enforcing override permissions, and determining
the final operational priority. FastAPI must not directly modify business data.

### 2.3 Scoring Must Not Break Core Workflows

If the priority service fails:

- Citizens must still be able to create reports.
- Upvotes must still work.
- Dashboards must still load.
- The backend must retain the latest valid score or apply a local rule fallback.
- The system must record diagnostic information for later investigation.

### 2.4 Keep a Human in the Loop

For a `CRITICAL` report or a low-confidence prediction, an Overseer must review
the result. The system must not make a fully autonomous final decision.

---

## 3. Phase 1 — Stabilize the Existing Rule-Based System

### Objective

Remove architectural weaknesses from the current rule-based flow before any ML
work begins.

### Step 1. Remove Scoring from Dashboard Reads

#### Previous behavior

Spring Boot called FastAPI when an Overseer requested:

```http
GET /api/reports
```

#### Problems

- The dashboard had to wait for FastAPI.
- Citizen, Staff, and map views could display inconsistent scores.
- Sending more than 500 reports could fail.
- Dashboard filters could change the population used to calculate density.

#### Target behavior

The list endpoint must only read persisted data:

```text
GET /api/reports
    -> Query PostgreSQL
    -> ORDER BY priority_score DESC
    -> Return the response
```

#### Completion criteria

- `GET /api/reports` does not call FastAPI.
- The dashboard displays the latest stored score.
- Dashboard load time does not depend on the priority service.

---

### Step 2. Create a Central `PriorityScoringService`

#### Proposed structure

```text
backend-spring/
└── src/main/java/.../priority/
    ├── PriorityScoringService.java
    ├── PriorityScoringServiceImpl.java
    ├── PriorityScoringClient.java
    ├── PriorityFeatureBuilder.java
    ├── PriorityScoreUpdater.java
    ├── PriorityFallbackService.java
    ├── PrioritySafetyRuleService.java
    ├── PriorityScoringScheduler.java
    └── dto/
        ├── PriorityScoringRequest.java
        ├── PriorityScoringResponse.java
        ├── PriorityComponentDto.java
        ├── PriorityFactorDto.java
        └── PriorityReasonDto.java
```

#### Proposed interface

```java
public interface PriorityScoringService {

    void recalculate(Long reportId);

    void recalculateAsync(Long reportId);

    void recalculateBatch(List<Long> reportIds);
}
```

#### Completion criteria

- All priority logic passes through one application service.
- Controllers do not call FastAPI directly.
- The service has focused unit tests.

---

### Step 3. Recalculate in Response to Business Events

Events that can affect priority include:

```text
REPORT_CREATED
REPORT_UPDATED
REPORT_UPVOTED
REPORT_UPVOTE_REMOVED
REPORT_CATEGORY_CHANGED
REPORT_LOCATION_CHANGED
REPORT_STATUS_CHANGED
REPORT_MERGED                  # Future, if report merging is introduced
IMAGE_ANALYSIS_COMPLETED       # Future, if image analysis is introduced
```

```text
Business action
    -> Transaction commits
    -> Publish event
    -> PriorityScoringService.recalculateAsync(reportId)
    -> FastAPI priority service
    -> Persist result and history
```

Do not call FastAPI before the report transaction has committed.

#### Completion criteria

- Creating a report triggers scoring.
- Adding or removing an upvote triggers scoring.
- Editing priority-relevant report data triggers scoring.
- Opening a dashboard is not required to refresh a score.

---

### Step 4. Add Scheduled Recalculation

Some inputs change over time even when no new business event occurs:

- Report age.
- Backlog age.
- Nearby-report counts.
- Hotspot state.

```java
@Scheduled(cron = "0 0 * * * *")
public void recalculateActiveReports() {
    // Run once per hour.
}
```

Under the current report-status contract, recalculate only `SUBMITTED` reports.
Skip terminal report states `FIXED` and `CANCELLED`.

Task statuses such as `ASSIGNED` and `IN_PROGRESS` must not be mixed into the
report-status filter. If more active report states are introduced later, add
them explicitly to the report-status contract before using them here.

#### Completion criteria

- The job runs on a documented schedule.
- Work is processed in bounded batches.
- Closed reports are not recalculated.
- Logs include the number of processed and failed reports.

---

## 4. Phase 2 — Standardize Priority Data and Audit History

### Objective

Persist more than a single `priorityScore` so each result can be explained,
audited, compared, and eventually used for training.

### Step 5. Extend the `reports` Table

```sql
ALTER TABLE reports
ADD COLUMN priority_level VARCHAR(20),
ADD COLUMN priority_confidence DOUBLE PRECISION,
ADD COLUMN priority_model_version VARCHAR(100),
ADD COLUMN priority_source VARCHAR(30),
ADD COLUMN priority_calculated_at TIMESTAMP,
ADD COLUMN priority_requires_review BOOLEAN DEFAULT FALSE;
```

Allowed `priority_source` values:

```text
RULE
MACHINE_LEARNING
RULE_FALLBACK
MANUAL
HYBRID
```

`MACHINE_LEARNING` and `HYBRID` are reserved for future phases and must not be
written while a `priority-lite` rule engine is active.

#### Completion criteria

- A report stores score, level, confidence, source, and model/rule version.
- Existing Flutter contracts remain backward compatible unless intentionally versioned.
- Existing rows receive valid defaults or a documented migration value.

---

### Step 6. Create Canonical Prediction History

Use one canonical history table rather than adding an overlapping prediction-log
table during the monitoring phase:

```sql
CREATE TABLE report_priority_predictions (
    id BIGSERIAL PRIMARY KEY,
    report_id BIGINT NOT NULL,
    predicted_score DOUBLE PRECISION NOT NULL,
    predicted_level VARCHAR(20) NOT NULL,
    confidence DOUBLE PRECISION,
    probabilities JSONB,
    model_version VARCHAR(100) NOT NULL,
    feature_version VARCHAR(100),
    scoring_source VARCHAR(30) NOT NULL,
    component_scores JSONB,
    reasons JSONB,
    top_factors JSONB,
    feature_snapshot JSONB,
    requires_manual_review BOOLEAN DEFAULT FALSE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
```

Example `component_scores`:

```json
{
  "upvoteScore": 28,
  "crowdScore": 17,
  "urgencyScore": 24,
  "ageScore": 7
}
```

Example `reasons`:

```json
[
  "Report has 18 confirmations",
  "High density of nearby reports",
  "High-risk category",
  "Description contains urgent keywords"
]
```

#### Completion criteria

- Every valid scoring result appends one history row.
- Historical predictions are immutable.
- Authorized users can inspect earlier predictions.
- Monitoring reuses this history instead of duplicating it.

---

### Step 7. Persist the Complete FastAPI Response

Use one response vocabulary for rule-based and future ML scoring. ML-only fields
may be `null` or empty while the rule engine is active.

```java
public record PriorityScoringResponse(
    long reportId,
    double priorityScore,
    String priorityLevel,
    Double confidence,
    Map<String, Double> probabilities,
    String modelVersion,
    String featureVersion,
    String scoringSource,
    Map<String, Double> components,
    List<String> reasons,
    List<PriorityFactorDto> topFactors,
    boolean requiresManualReview
) {}
```

Spring Boot persists all applicable fields: `priorityScore`, `priorityLevel`,
`confidence`, `probabilities`, `modelVersion`, `featureVersion`, `scoringSource`,
`components`, `reasons`, `topFactors`, and `requiresManualReview`.

---

## 5. Phase 3 — Correct and Stabilize Feature Logic

### Objective

Ensure the same report produces stable inputs regardless of dashboard filters or
batch composition.

### Step 8. Stop Calculating Density from the FastAPI Batch

The rule service previously calculated density from whatever report list it
received. A category/status filter or a 500-row truncation could therefore change
the same report's score.

Spring Boot should calculate spatial inputs against the database with PostGIS:

```text
nearbyReportCount300m
sameCategoryCount300m
openReportCount300m
confirmedReportCount300m
reportsLast7Days500m
```

Illustrative query:

```sql
SELECT COUNT(*)
FROM reports nearby
WHERE nearby.id <> :reportId
  AND nearby.status NOT IN ('FIXED', 'CANCELLED')
  AND ST_DWithin(nearby.location, :reportLocation, 300);
```

Confirm the PostGIS column type and coordinate reference system so that `300`
means 300 metres rather than 300 coordinate units.

#### Completion criteria

- Dashboard filters do not affect priority.
- FastAPI receives precomputed spatial features.
- Spatial tests cover reports inside, outside, and on the radius boundary.

---

### Step 9. Remove the 500-Report Limit from the Main Flow

Use the canonical single-report endpoint for event-driven scoring:

```http
POST /internal/v1/priority/score
```

Use a batch endpoint only for scheduled work:

```http
POST /internal/v1/priority/score-batch
```

Recommended batch size:

```text
50–100 reports per request
```

#### Completion criteria

- The dashboard dataset is never sent to FastAPI for scoring.
- Scheduled batches are bounded and independently retryable.
- More than 500 stored reports does not prevent dashboard access.

---

### Step 10. Use `createdAt`

**Repository status (2026-07-31): Complete.** The implementation is versioned
as `priority-lite-v2`.

The service creates the temporal feature:

```text
reportAgeHours
```

The implemented UTC rule is:

```text
age < 24 hours          +0
24 <= age < 72 hours    +4
72 <= age < 168 hours   +8
age >= 168 hours        +12
```

One UTC reference time is captured for the entire batch. Missing or future
timestamps contribute zero. Timezone-naive values are treated as UTC for
backward compatibility. The applied `ageScore` uses only the remaining
headroom below 100, so component scores continue to sum to the final score.

#### Completion criteria

- `createdAt` contributes to `reportAgeHours` and scoring.
- Older unresolved reports can gain priority.
- The age weight is capped so it cannot dominate safety-related inputs.

---

## 6. Phase 4 — Security and Fault Tolerance

### Step 11. Protect the Internal FastAPI Endpoint

Send a service credential on internal requests:

```http
X-Internal-API-Key: <secret>
```

Configure it through an environment variable:

```env
PRIORITY_INTERNAL_API_KEY=...
```

FastAPI verification example:

```python
def verify_internal_api_key(
    x_internal_api_key: str = Header(...)
) -> None:
    if not secrets.compare_digest(
        x_internal_api_key,
        settings.internal_api_key,
    ):
        raise HTTPException(status_code=401)
```

#### Completion criteria

- The key is never hard-coded or logged.
- Missing or incorrect credentials are rejected.
- Tests cover `401` and an authenticated request.

---

### Step 12. Add Timeouts, Bounded Retry, and Fallback

Recommended starting values:

```text
Connection timeout: 2–3 seconds
Read timeout:       3–5 seconds
Retry:              at most 1–2 attempts for transient failures
```

Fallback policy:

```text
If a valid stored score exists:
    retain the latest valid score.

If no score exists:
    calculate a local Spring rule fallback and store
    priority_source = RULE_FALLBACK.
```

Retries must use backoff, apply only to safe/idempotent scoring calls, and never
run indefinitely.

#### Completion criteria

- Priority-service failure does not fail report creation or upvoting.
- Retry behavior is bounded and observable.
- A newly created report can receive a Spring fallback score.
- Logs identify fallback use without exposing secrets or sensitive report text.

---

## 7. Phase 5 — Create Ground-Truth Labels

### Objective

Create reliable labels confirmed by the operational process and the `OVERSEER`
role. These labels, not the current rule score, become the future ML target.

### Step 13. Add Confirmation Fields

```sql
ALTER TABLE reports
ADD COLUMN confirmed_priority_level VARCHAR(20),
ADD COLUMN priority_confirmed_by BIGINT,
ADD COLUMN priority_confirmed_at TIMESTAMP,
ADD COLUMN priority_override_reason TEXT,
ADD COLUMN priority_confirmation_status VARCHAR(20);
```

Allowed confirmation states:

```text
UNREVIEWED
ACCEPTED
OVERRIDDEN
```

Add foreign keys, enum/check constraints, and audit timestamps in the actual
migration as supported by the existing schema conventions.

---

### Step 14. Create the Confirmation API

```http
PUT /api/reports/{reportId}/priority/confirmation
```

Example request:

```json
{
  "confirmedLevel": "CRITICAL",
  "reason": "Missing manhole cover directly in front of a school gate"
}
```

Rules:

- Only a user with the `OVERSEER` role may confirm or override priority.
- `CITIZEN` and `STAFF` users may not override it.
- A reason is mandatory when the confirmed level differs from the system level.
- The API records the actor, timestamp, previous value, new value, and reason.

---

### Step 15. Build the Overseer Review Interface

Example presentation:

```text
System priority: HIGH — 74/100
Confidence: 67%

Reasons:
- 12 confirmations
- High-risk category
- Near a crowded area

Confirmed priority:
[LOW] [MEDIUM] [HIGH] [CRITICAL]

Override reason:
[................................]
```

#### Completion criteria

- An Overseer can accept or override the result.
- The confirmer and confirmation time are stored.
- Confirmation changes have an immutable audit history.

---

## 8. Phase 6 — Create Versioned Feature Snapshots

### Objective

Store the exact inputs available at prediction time to prevent data leakage,
reproduce a prediction, train consistently, and compare model versions.

### Step 16. Create the Snapshot Table

```sql
CREATE TABLE report_priority_feature_snapshots (
    id BIGSERIAL PRIMARY KEY,
    report_id BIGINT NOT NULL,
    category VARCHAR(100),
    report_age_hours DOUBLE PRECISION,
    upvote_count INTEGER,
    upvote_rate DOUBLE PRECISION,
    nearby_report_count_300m INTEGER,
    same_category_count_300m INTEGER,
    open_report_count_300m INTEGER,
    latitude DOUBLE PRECISION,
    longitude DOUBLE PRECISION,
    description_length INTEGER,
    urgent_keyword_count INTEGER,
    location_crowd_signal DOUBLE PRECISION,
    hour_of_day INTEGER,
    day_of_week INTEGER,
    is_weekend BOOLEAN,
    is_rush_hour BOOLEAN,
    feature_version VARCHAR(50) NOT NULL,
    data_source VARCHAR(30) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
```

Allowed `data_source` values:

```text
REAL
MANUAL_SCENARIO
SYNTHETIC
```

Once this table is introduced, link each prediction to its snapshot with a
foreign key such as `feature_snapshot_id`. Keep only one authoritative immutable
snapshot representation; do not silently diverge the relational and JSON copies.

---

### Step 17. Build `PriorityFeatureBuilder`

Inputs:

```text
Report entity
Upvote data
PostGIS queries
Time data
Text-derived data
Image-analysis result  # Future and optional; not part of the CRUD-first scope
```

Example output:

```json
{
  "category": "MISSING_MANHOLE_COVER",
  "reportAgeHours": 72,
  "upvoteCount": 14,
  "upvoteRate": 0.19,
  "nearbyReportCount300m": 4,
  "sameCategoryCount300m": 2,
  "descriptionLength": 78,
  "urgentKeywordCount": 3,
  "hourOfDay": 7,
  "dayOfWeek": 2,
  "isWeekend": false,
  "isRushHour": true
}
```

Define every feature precisely. For example, document the time window and
denominator used by `upvoteRate`, the distance unit used by spatial counts, and
the source of `locationCrowdSignal`.

#### Completion criteria

- Feature construction is independent from controllers and transport DTOs.
- Unit tests cover nulls, boundaries, time zones, and spatial edge cases.
- Every snapshot stores a `featureVersion`.
- The snapshot is created before or atomically with its prediction.

---

## 9. Phase 7 — Collect a Labeled Dataset (Future ML Roadmap)

### Step 18. Keep the Rule Engine as the Baseline

During data collection:

```text
Rule engine produces score
    -> Overseer accepts or overrides it
    -> Feature snapshot is stored
    -> Confirmed label is stored
```

Do not replace the rule engine during this phase. Store the rule result and the
human-confirmed result separately so their agreement can be measured.

---

### Step 19. Define Dataset-Size Targets

Technical demonstration target:

```text
300–500 confirmed reports
```

More useful initial target:

```text
1,000–3,000 confirmed reports
```

Illustrative minimum class distribution for a 500-row demonstration dataset:

```text
LOW:       100
MEDIUM:    200
HIGH:      150
CRITICAL:   50
```

Data quality matters more than the total row count. The dataset must have
consistent labels, useful representation in every class, controlled imbalance,
and no incident duplicates split across training and test data.

---

### Step 20. Handle Simulated Data Honestly

If real confirmed data is insufficient:

- Create manually reviewed scenarios.
- Generate controlled synthetic rows only for development experiments.
- Mark every row with `data_source`.
- Keep synthetic rows out of the final production test set.
- Never present synthetic-data accuracy as real operational accuracy.

---

## 10. Phase 8 — Export and Validate the Dataset (Future ML Roadmap)

### Step 21. Create a Dataset Export Service

Supported approaches:

1. Spring Boot exports CSV or Parquet.
2. FastAPI reads through an authenticated internal API.

For a capstone-scale first iteration, prefer a versioned CSV export:

```text
training-data/
└── priority_training_v1.csv
```

Minimum columns:

```text
report_id
category
report_age_hours
upvote_count
upvote_rate
nearby_report_count_300m
same_category_count_300m
description_length
urgent_keyword_count
hour_of_day
day_of_week
is_weekend
is_rush_hour
confirmed_priority_level
feature_version
data_source
created_at
```

The export process must be read-only, authorized, reproducible, and tied to an
explicit query/data version.

---

### Step 22. Validate the Dataset

Validate at least:

- Missing targets.
- Duplicate reports or incident groups.
- Invalid negative feature values.
- Negative distances or upvote counts.
- Class distribution.
- Mixed or unsupported feature versions.
- Data that became available only after prediction time.
- Timestamp ordering and time-zone consistency.

Do not use outcome information unavailable when a new report was scored:

```text
actual_resolution_time
task_completion_status
after_photo_score
number_of_days_to_close
final_damage_cost
```

Using those fields for creation-time prediction would cause target/data leakage.

---

## 11. Phase 9 — Build the Training Pipeline (Future ML Roadmap)

Proposed structure:

```text
ai-service-fastapi/
├── app/
│   └── priority/
├── training/
│   ├── load_dataset.py
│   ├── validate_dataset.py
│   ├── prepare_features.py
│   ├── train_logistic.py
│   ├── train_random_forest.py
│   ├── train_gradient_boosting.py
│   ├── evaluate_models.py
│   └── export_model.py
├── models/
│   └── priority/
│       ├── priority-logistic-v1/
│       ├── priority-rf-v1/
│       └── priority-gb-v1/
└── tests/
```

Training code must remain separate from the FastAPI request path.

### Step 23. Define the Prediction Problem

Use four-class classification as the primary task:

```text
LOW
MEDIUM
HIGH
CRITICAL
```

Convert calibrated class probabilities into a 0–100 score with documented
ordinal anchors:

```text
LOW      =   0
MEDIUM   =  40
HIGH     =  70
CRITICAL = 100
```

```text
priorityScore =
    P(LOW)      × 0
  + P(MEDIUM)   × 40
  + P(HIGH)     × 70
  + P(CRITICAL) × 100
```

Clamp the final value to `[0, 100]`. Treat these anchors as a versioned policy
and validate them with domain stakeholders. Define `confidence` as the maximum
**calibrated** class probability, not an arbitrary model-specific value.

---

### Step 24. Preprocess Features Consistently

Numeric features:

- Median imputation fitted on the training set only.
- Explicit null handling.
- Invalid-range checks.
- Outlier review and, where justified, bounded transforms.

Categorical features:

```python
OneHotEncoder(handle_unknown="ignore")
```

Boolean features:

```text
false -> 0
true  -> 1
```

Use scikit-learn `ColumnTransformer` and `Pipeline` so training and inference
apply the same fitted preprocessing and feature order.

---

### Step 25. Train Baselines and Candidate Models

Evaluate at least:

```text
1. Rule-based priority-lite-v2
2. Logistic Regression
3. Random Forest
4. Gradient Boosting
```

Random Forest is a practical first candidate for tabular data and modest dataset
sizes, and it is straightforward to deploy with scikit-learn. It is not assumed
to be the winner; selection must be metric-driven. Treat impurity-based feature
importance cautiously and supplement it with permutation importance or local
explanations where appropriate.

---

### Step 26. Split Data by Time and Incident Group

Do not rely on a fully random split. Use a temporal split such as:

```text
Oldest 70% -> Training
Next 15%   -> Validation
Newest 15% -> Test
```

If several reports describe the same incident, keep the entire group in one
partition. Possible group keys include:

```text
duplicate_group_id
master_task_id
incident_cluster_id
```

Complex duplicate detection is not required in the current project scope; use
only reliable grouping data that already exists or is manually curated.

---

### Step 27. Handle Class Imbalance

Start with class weights:

```python
class_weight="balanced"
```

Apply any oversampling only to the training partition, never before the split or
to validation/test data.

A safety-oriented candidate policy may use:

```text
If P(CRITICAL) >= 0.45:
    mark the result as a CRITICAL candidate
    set requiresManualReview = true
```

Tune this threshold on validation data and freeze it before final testing. Do not
silently alternate between automatic `CRITICAL` classification and review-only
behavior.

---

## 12. Phase 10 — Evaluate Candidate Models (Future ML Roadmap)

### Step 28. Track Safety-Relevant Metrics

Track at least:

```text
Macro F1
Weighted F1
Per-class precision
Per-class recall
Critical Precision
Critical Recall
High-or-Critical Recall
Confusion matrix
Probability calibration
```

The primary safety metric is:

```text
Critical Recall
```

Missing a genuinely urgent report is generally more harmful than sending an
additional report for review. This does not eliminate the need to monitor
precision, workload, calibration, and false alarms.

---

### Step 29. Compare Every Candidate with the Rule Baseline

| Model | Macro F1 | Critical Recall | Override Rate | Interpretability |
|---|---:|---:|---:|---|
| `priority-lite-v2` | ... | ... | ... | High |
| Logistic Regression | ... | ... | ... | High |
| Random Forest | ... | ... | ... | Medium |
| Gradient Boosting | ... | ... | ... | Medium |

A candidate may advance only when:

- Macro F1 improves over the rule baseline.
- Critical Recall is not lower than the rule baseline.
- No material category or geographic bias is observed.
- The model does not depend excessively on upvotes.
- Probabilities are acceptably calibrated.
- Inference latency and failure rates meet operational targets.

Record all thresholds before evaluating the untouched test partition.

---

## 13. Phase 11 — Version Model Artifacts (Future ML Roadmap)

### Step 30. Store a Reproducible Model Artifact

```text
models/priority/priority-rf-v1/
├── model.joblib
├── metadata.json
├── metrics.json
├── feature_schema.json
└── training_config.json
```

Example `metadata.json`:

```json
{
  "modelVersion": "priority-rf-v1",
  "algorithm": "RandomForestClassifier",
  "featureVersion": "priority-feature-v1",
  "trainingRows": 2850,
  "classes": ["LOW", "MEDIUM", "HIGH", "CRITICAL"],
  "macroF1": 0.79,
  "criticalRecall": 0.91
}
```

Also record the source-data version, code revision, dependency versions, random
seed, score anchors, class thresholds, and artifact checksum.

---

### Step 31. Create a Model Registry

```sql
CREATE TABLE ai_model_versions (
    id BIGSERIAL PRIMARY KEY,
    model_name VARCHAR(100) NOT NULL,
    model_version VARCHAR(100) UNIQUE NOT NULL,
    feature_version VARCHAR(100) NOT NULL,
    algorithm VARCHAR(100) NOT NULL,
    metrics_json JSONB NOT NULL,
    trained_at TIMESTAMP NOT NULL,
    activated_at TIMESTAMP,
    active BOOLEAN DEFAULT FALSE
);
```

Spring Boot should own activation metadata. FastAPI loads only an explicitly
configured, approved artifact and must not activate models by writing business
tables directly.

#### Completion criteria

- At most one model is active for the priority capability.
- The previous approved model can be restored.
- Every prediction stores its model and feature versions.
- Activation is an explicit reviewed action, not a side effect of training.

---

## 14. Phase 12 — Add FastAPI ML Inference (Future ML Roadmap)

### Step 32. Implement the ML-Backed Scoring Endpoint

Keep the provider-neutral endpoint established in Step 9:

```http
POST /internal/v1/priority/score
```

Example request:

```json
{
  "reportId": 125,
  "category": "MISSING_MANHOLE_COVER",
  "reportAgeHours": 72,
  "upvoteCount": 14,
  "upvoteRate": 0.19,
  "nearbyReportCount300m": 4,
  "sameCategoryCount300m": 2,
  "descriptionLength": 78,
  "urgentKeywordCount": 3,
  "hourOfDay": 7,
  "dayOfWeek": 2,
  "isWeekend": false,
  "isRushHour": true,
  "featureVersion": "priority-feature-v1"
}
```

Example future ML response using the canonical Step 7 contract:

```json
{
  "reportId": 125,
  "priorityScore": 91.2,
  "priorityLevel": "CRITICAL",
  "confidence": 0.77,
  "probabilities": {
    "LOW": 0.01,
    "MEDIUM": 0.04,
    "HIGH": 0.18,
    "CRITICAL": 0.77
  },
  "modelVersion": "priority-rf-v1",
  "featureVersion": "priority-feature-v1",
  "scoringSource": "MACHINE_LEARNING",
  "components": {},
  "reasons": [
    "High-risk category",
    "Multiple nearby reports",
    "Rapid confirmation activity"
  ],
  "topFactors": [
    {"feature": "category", "impact": 0.24},
    {"feature": "nearbyReportCount300m", "impact": 0.18},
    {"feature": "upvoteCount", "impact": 0.13}
  ],
  "requiresManualReview": false
}
```

Validate the request against the stored feature schema and reject incompatible
feature versions explicitly.

---

### Step 33. Load the Approved Model at Startup

FastAPI must:

- Load the model once at process startup.
- Fail readiness/startup if the configured artifact is missing or corrupt.
- Never reload the model for every request.
- Validate the feature schema and model metadata.
- Verify the artifact checksum when available.
- Return a generic external error when model output is malformed while logging a safe diagnostic internally.

---

## 15. Phase 13 — Integrate Spring Boot with ML (Future ML Roadmap)

### Step 34. Make `PriorityScoringClient` ML-Capable

The client must support:

- The internal API key.
- Connection and read timeouts.
- Bounded retry for transient failures.
- Safe parsing and range validation.
- Canonical request/response fields from Steps 7 and 32.
- No secret logging.
- Minimal logging of sensitive report content.

If an existing class is named `PriorityAiClient`, either adapt it or rename it
through a focused refactor; do not maintain two competing clients.

---

### Step 35. Implement the Complete Prediction Flow

```text
Report is created, updated, or upvoted
    -> Spring builds versioned features
    -> Spring stores the feature snapshot
    -> Spring calls the FastAPI scoring endpoint
    -> Spring validates probabilities, confidence, and versions
    -> Spring applies safety rules and the confidence policy
    -> Spring stores current report priority
    -> Spring appends prediction history
    -> Dashboard reads the stored result
```

Use an idempotency/concurrency strategy so an older asynchronous result cannot
overwrite a newer calculation for the same report.

---

## 16. Phase 14 — Run in Shadow Mode (Future ML Roadmap)

### Objective

Evaluate ML in production-like conditions without allowing it to change the
operational result.

### Step 36. Run Rule and ML Scoring in Parallel

```text
Rule-based result:
score = 76
level = HIGH

ML shadow result:
score = 89
level = CRITICAL
confidence = 0.72
```

During shadow mode:

- The rule-based result remains authoritative.
- The ML result is stored only as a shadow prediction.
- An Overseer confirms the appropriate level independently.
- Evaluation compares both predictions with the confirmed label.
- Users are not told that the shadow result is operationally active.

---

### Step 37. Define Shadow-Mode Exit Criteria

Do not leave shadow mode until:

- There are enough confirmed shadow predictions for every class.
- ML outperforms rules on the held-out test data and shadow data.
- Critical Recall does not decrease.
- No material category, area, or user-group bias is observed.
- There are no significant inference/reliability defects.
- Confidence is acceptably calibrated.
- Operational owners approve the transition and rollback plan.

---

## 17. Phase 15 — Use a Hybrid Production Policy (Future ML Roadmap)

### Step 38. Apply Mandatory Safety Rules

Examples:

```text
If category = ELECTRICAL_HAZARD
and the description reports a broken live wire:
    final level must be at least HIGH.
```

```text
If a missing manhole cover is near a school entrance:
    final level must be at least HIGH.
```

Define an explicit order:

```text
LOW < MEDIUM < HIGH < CRITICAL
```

Then calculate:

```text
finalPriorityLevel = maxByOrder(
    mlPriorityLevel,
    mandatorySafetyPriorityLevel
)
```

Safety rules may raise a level but must not silently lower an ML or manually
confirmed level.

---

### Step 39. Apply a Confidence Policy

Initial policy for validation:

```text
confidence >= 0.75
    -> ML may be used, subject to safety rules.

0.55 <= confidence < 0.75
    -> Warn and require Overseer confirmation.

confidence < 0.55
    -> Use the rule fallback and require manual review where appropriate.
```

Thresholds are versioned policy values. Tune them on validation data, measure
their review workload, and never infer them from the final test set.

---

## 18. Phase 16 — Explain Results (Future ML Roadmap)

### Step 40. Present Understandable Reasons

Example:

```text
Priority score: 91/100
Level: CRITICAL
Confidence: 81%

Main factors:
- High-risk category.
- 18 confirmations in a short period.
- Multiple nearby reports.
- Report is near a crowded location.
```

First iteration:

- Global/permutation feature importance for model analysis.
- Rule-based explanations for safety-rule contributions.
- Controlled templates that convert feature evidence into plain language.

Advanced future iteration:

- SHAP values.
- Validated local feature contributions.

Explanations must identify contributing evidence without implying causality or
revealing enough internal detail to make manipulation easy.

---

## 19. Phase 17 — Update Dashboards and Role-Specific UI

### Overseer

- Sort and filter by priority level.
- Display score, confidence, reasons, source, and model version.
- Accept or override a result with a reason.
- Review the AI/ML queue.
- Inspect prediction and confirmation history.

### Staff

- Sort the task inbox by stored priority.
- Display `HIGH` and `CRITICAL` badges.
- Avoid exposing unnecessary model internals.

### Citizen

Show only a simple public-facing label, for example:

```text
Normal
Priority
Urgent
```

Do not expose the complete scoring logic or sensitive features, which could
encourage manipulation and confuse the operational meaning of priority.

---

## 20. Phase 18 — Monitor Predictions (Future ML Roadmap)

### Step 41. Establish Prediction Logging

Use `report_priority_predictions` from Step 6 as the durable prediction log.
After Step 16, add a `feature_snapshot_id` foreign key rather than creating a
second table with overlapping data.

The canonical record must provide:

```text
report_id
model_version
feature_version
predicted_score
predicted_level
confidence
probabilities
scoring_source
component_scores
reasons
top_factors
feature_snapshot_id or immutable feature_snapshot
requires_manual_review
created_at
```

Application logs and metrics may reference the prediction ID, but must not copy
full sensitive report text into general-purpose telemetry.

---

### Step 42. Monitor Operational and Quality Metrics

```text
Prediction count
Average and percentile inference latency
FastAPI error rate
Fallback rate
Override rate
Critical Recall on confirmed outcomes
Prediction distribution
Bias by category
Bias by area
Feature/data drift
```

Calculate override rate as:

```text
Override Rate =
    confirmed predictions changed by an Overseer
    ------------------------------------------------
    total predictions reviewed by an Overseer
```

Report the observation window, sample size, and model version with every metric.

---

## 21. Phase 19 — Retrain Safely (Future ML Roadmap)

### Step 43. Define Retraining Triggers

Consider retraining when any reviewed trigger occurs:

- At least 500 additional confirmed examples are available.
- A scheduled monthly review finds enough new representative data.
- Override rate increases materially.
- Critical Recall decreases below its approved threshold.
- Feature/data drift exceeds a predefined threshold.

A trigger starts evaluation; it does not automatically authorize deployment.

---

### Step 44. Use a Controlled Retraining Process

```text
1. Export a versioned dataset.
2. Validate data and labels.
3. Split train/validation/test data by time and incident group.
4. Train candidate models reproducibly.
5. Compare candidates with the current champion.
6. Run the selected candidate in shadow mode.
7. Activate it only after approval and gate completion.
8. Retain the previous artifact and rollback procedure.
```

Never activate a newly trained model automatically merely because training
completed successfully.

---

## 22. Phase 20 — Testing Strategy

### FastAPI tests

- Valid request.
- Missing optional feature.
- Previously unseen category.
- Missing or corrupt model artifact.
- Malformed model output.
- Incorrect internal API key.
- Low-confidence result.
- Feature-schema/version mismatch.
- Score, probability, and confidence range validation.

### Spring Boot tests

- Report creation triggers scoring.
- Adding and removing an upvote triggers scoring.
- Priority-relevant updates trigger scoring.
- FastAPI timeout and `5xx` response.
- Malformed response.
- Retry is bounded.
- Stored-score retention works.
- Local fallback works for a new report.
- A safety rule raises the minimum level.
- Prediction history is appended.
- Dashboard reads do not call FastAPI.
- `CITIZEN` and `STAFF` cannot override priority.

### Integration tests

```text
Create report
    -> Build feature set
    -> Save snapshot
    -> Call FastAPI
    -> Save current priority and history
    -> Read report detail
    -> Overseer confirms or overrides
    -> Confirmed training row becomes exportable
```

### ML pipeline tests

- No null target labels.
- No report/incident group appears in both training and test data.
- All four classes are represented where required.
- No post-outcome leakage features are present.
- Critical Recall meets the approved threshold.
- Training and inference use the same feature schema and preprocessing artifact.
- Evaluation is reproducible from the recorded dataset and configuration.

---

## 23. Recommended Delivery Sequence

### Work Package 1 — Stabilize Scoring Architecture

1. Remove scoring from `GET /api/reports`.
2. Centralize orchestration in `PriorityScoringService`.
3. Trigger recalculation after create, update, upvote, and upvote removal.
4. Add scheduled recalculation.
5. Retain the previous valid score on service failure.
6. Add regression tests.

### Work Package 2 — Add Audit Data and Metadata

1. Store `modelVersion` or rule version.
2. Store priority level, confidence, source, and review requirement.
3. Create canonical prediction history.
4. Store components, reasons, and available probabilities/factors.
5. Add a backward-compatible migration.
6. Add persistence and API-contract tests.

### Work Package 3 — Stabilize PostGIS and Time Features

1. Calculate nearby-report features from PostgreSQL/PostGIS.
2. Remove dashboard-filter dependence.
3. Use `createdAt` to calculate report age.
4. Add basic, explainable text-derived features.
5. Add spatial and temporal tests.

### Work Package 4 — Collect Human Labels

1. Add `confirmedPriorityLevel` and confirmation status.
2. Add `overrideReason` and audit metadata.
3. Create the confirmation API.
4. Create the Overseer review UI.
5. Retain confirmation history.
6. Verify role authorization.

### Work Package 5 — Create Feature Snapshots and Exportable Data

1. Create the feature-snapshot table.
2. Build an independent `PriorityFeatureBuilder`.
3. Link each prediction to one immutable snapshot.
4. Create a versioned export process.
5. Validate the exported dataset.
6. Distinguish real, manual-scenario, and synthetic rows.

### Work Package 6 — Build the Future Training Pipeline

1. Establish Logistic Regression as an ML baseline.
2. Train a Random Forest candidate.
3. Train a Gradient Boosting candidate.
4. Split data by time and incident group.
5. Evaluate all approved metrics and calibration.
6. Export reproducible, checksummed artifacts.

### Work Package 7 — Add Future ML Inference

1. Implement the ML-backed canonical scoring endpoint.
2. Load one approved model at startup.
3. Validate the request and feature version.
4. Return calibrated probabilities and confidence.
5. Return model/feature versions and explanations.
6. Test normal and failure paths.

### Work Package 8 — Validate in Shadow Mode

1. Run rule and ML scoring in parallel.
2. Store both results without changing the rule-based operational result.
3. Collect independent Overseer confirmations.
4. Compare rule and ML performance.
5. Monitor reliability, bias, calibration, and override rate.
6. Obtain explicit approval before promotion.

### Work Package 9 — Operate a Hybrid Production Policy

1. Activate the approved ML model explicitly.
2. Retain mandatory safety rules.
3. Retain rule fallback and stored-score retention.
4. Apply the versioned confidence policy.
5. Enable operational and quality monitoring.
6. Maintain and test rollback.

---

## 24. Definition of Done for the Complete Future Capability

The complete rule-plus-ML capability is done only when:

1. A new report receives an automatic priority result.
2. Opening a dashboard does not call the scoring service.
3. Score, level, confidence, source, and model/rule version are stored.
4. Every prediction has a versioned feature snapshot.
5. Immutable prediction history is available.
6. A local rule fallback exists for reports with no stored score.
7. Mandatory safety rules are implemented and tested.
8. Overseer confirmation is available and authorized.
9. Overrides are retained as audited ground-truth labels.
10. The training pipeline is reproducible.
11. Logistic Regression is evaluated as an ML baseline.
12. Random Forest and/or Gradient Boosting is evaluated as a candidate.
13. Macro F1, Critical Recall, calibration, and class-level metrics are recorded.
14. Shadow mode is completed against confirmed outcomes.
15. A model registry and explicit activation process exist.
16. Operational, quality, bias, and drift monitoring are active.
17. A controlled retraining process is documented and tested.
18. Model rollback is available and rehearsed.
19. A priority-service failure does not fail the core business workflow.
20. Relevant Spring Boot, FastAPI, integration, and ML pipeline tests pass.

This definition describes the end state of the future roadmap; it is not the
definition of done for the current CRUD-first milestone.

---

## 25. Recommended Capstone Scope

After the core CRUD system and the prerequisite phases are stable, a defensible
capstone implementation should include:

- The rule-based baseline.
- Create/update/upvote/upvote-removal triggers.
- Scheduled recalculation.
- Stable PostGIS and age features.
- Human confirmation.
- Versioned feature snapshots.
- Dataset export and leakage validation.
- Logistic Regression.
- Random Forest.
- FastAPI inference.
- Shadow-mode evaluation.
- Safety rules and fallback.
- Priority-aware dashboards.
- Metrics and a confusion matrix.

The following should remain optional future extensions:

- Deep learning for images.
- Transformer-based natural-language processing.
- Real-time traffic APIs.
- Online learning.
- Automatic model deployment.
- Multimodal text-and-image models.
- An advanced SHAP dashboard.

These extensions must not expand the current CRUD-first scope unless the project
explicitly reprioritizes them.

---

## 26. Difficulty Assessment

| Component | Estimated difficulty |
|---|---:|
| Stabilize scoring architecture | 6/10 |
| Audit data and prediction history | 5/10 |
| PostGIS features | 6/10 |
| Human labeling | 6/10 |
| Dataset design | 8/10 |
| Random Forest training | 5/10 |
| FastAPI ML inference | 5/10 |
| Shadow mode | 7/10 |
| Monitoring and retraining | 8/10 |
| Complete capability | 8/10 |

The most difficult work is not fitting a Random Forest. The main risks are:

- Designing reliable labels.
- Collecting enough representative data.
- Preventing data leakage.
- Keeping training and inference features consistent.
- Integrating a model without weakening core reliability.
- Evaluating the `CRITICAL` class correctly.
- Monitoring bias and operational review workload over time.

The project should therefore treat data quality, safety, auditability, and
rollback as first-class deliverables rather than supporting details.
