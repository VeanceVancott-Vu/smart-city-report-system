# Smart City AI Service

FastAPI service for AI-only features in the smart city report system. This service does not connect directly to PostgreSQL or the Spring Boot database. The Spring Boot backend calls these endpoints over HTTP.

## Endpoints

- `GET /health`
- `POST /ai/priorities`
- `POST /ai/verify-before-after`
- `POST /ai/hotspots`
- `POST /internal/v1/image-quality/analyze` (internal only)

## Image quality check

Spring Boot is the only caller of this multipart endpoint. It accepts `file`,
`context` (`CITIZEN_BEFORE` or `STAFF_AFTER`) and optional `category`, then
returns `PASS`, `WARNING`, or `REJECT`, a 0-100 score, metrics and issue codes.
The default maximum file size is 10 MB (`IMAGE_QUALITY_MAX_FILE_BYTES`).

Set `AI_INTERNAL_API_KEY` in both Spring Boot and this service to require the
`X-Internal-Api-Key` header. In production, expose this service only on the
internal network even when the key is configured.

The checks are CPU-only heuristics: decode/format, resolution, blur,
brightness, contrast, histogram entropy, edge density, near-uniform images,
possible occlusion, possible screenshots and aggregate content clarity.
Occlusion and screenshot results are risk scores, not absolute probabilities.
They are not object detection, OCR, ML classification, or before-after
verification.

## Priority model

`POST /ai/priorities` uses the CPU-only `priority-lite-v2` rule model. It has no
downloaded weights, GPU requirement, or paid API dependency. A batch is scored
from four explainable components:

- upvotes: 0-45 points with logarithmic scaling;
- crowded location: 0-25 points from nearby report density and crowded-place
  language in the report/address;
- urgency: 0-30 points from the issue category and urgent hazard language.
- report age: 0-12 points from `createdAt` using the following UTC bands:
  less than 24 hours = 0, 24-72 hours = 4, 72-168 hours = 8, and at least
  168 hours = 12.

The endpoint returns a 0-100 score, a priority level, component scores, and
short reasons. Fixed and cancelled reports return zero. Spring Boot remains the
system of record and decides when to persist returned scores.

The service captures one UTC scoring time for the entire batch. Missing or
future `createdAt` values contribute zero age points. The applied `ageScore`
uses only the remaining headroom below 100, so returned components always add
up to the final score.

## Local Setup

Create and activate a virtual environment:

```bash
python -m venv .venv
.venv\Scripts\activate
```

Install dependencies:

```bash
pip install -r requirements.txt
```

Run the service:

```bash
uvicorn app.main:app --reload --host 127.0.0.1 --port 8000 --env-file ../.env
```

Open the API docs at:

```text
http://127.0.0.1:8000/docs
```

## Example Requests

Verify before and after photos using `POST /ai/verify-before-after`.
Spring sends JSON with `category`, `description`, `beforeImage` and
`afterImage`. Each image field contains base64-encoded image bytes.
The service decodes and resizes the images, then supplies them to the configured
vision model. Set `AI_VISION_API_URL` to the full Chat Completions endpoint,
`AI_VISION_MODEL` to an available vision-capable model supporting JSON mode,
and `AI_VISION_API_KEY` if the provider requires authentication.
The response contains `model` and three criteria (`location`, `resolution`,
`quality`), each with an `outcome` of PASS, FAIL or INSUFFICIENT_EVIDENCE and a
short `reason`. The endpoint returns an error if the provider is unavailable
or unconfigured. Spring applies its own review-priority rules and workflow.

Generate mock hotspots:

```bash
curl -X POST http://127.0.0.1:8000/ai/hotspots ^
  -H "Content-Type: application/json" ^
  -d "{\"reports\":[{\"reportId\":\"R-1\",\"category\":\"road\",\"status\":\"open\",\"latitude\":10.7769,\"longitude\":106.7009,\"severity\":4}]}"
```

Calculate priorities by posting a batch to `POST /ai/priorities`:

```json
{
  "reports": [
    {
      "reportId": "R-1",
      "title": "Flooded road",
      "description": "Urgent flooding near the school",
      "category": "DRAINAGE",
      "status": "SUBMITTED",
      "latitude": 10.7769,
      "longitude": 106.7009,
      "addressText": "City school",
      "upvoteCount": 4,
      "createdAt": "2026-07-20T08:00:00Z"
    }
  ]
}
```

## Tests

Run tests from this directory:

```bash
pytest
```
