from fastapi import FastAPI, Header

from app.models import (
    HealthResponse,
    HotspotRequest,
    GeoJSONFeatureCollection,
    PriorityBatchRequest,
    PriorityBatchResponse,
    VerifyBeforeAfterRequest,
    VerifyBeforeAfterResponse,
)
from app.services import (
    build_mock_hotspots,
    calculate_priority_scores,
)
from app.image_quality import normalize_and_check, router as image_quality_router
from app.photo_review import assess_photos
from app.duplicate_review import DuplicateRequest, compare

app = FastAPI(
    title="Smart City AI Service",
    description="Lightweight AI endpoints for smart-city report analysis.",
    version="0.2.0",
)
app.include_router(image_quality_router)

@app.post("/ai/duplicates")
def duplicates(request: DuplicateRequest, internal_api_key: str | None = Header(default=None, alias="X-Internal-Api-Key")):
    return compare(request, internal_api_key)
app.add_api_route("/internal/v1/images/normalize-and-check", normalize_and_check, methods=["POST"])


@app.get("/health", response_model=HealthResponse)
def health() -> HealthResponse:
    return HealthResponse(status="ok", service="ai-service-fastapi")


@app.post("/ai/verify-before-after", response_model=VerifyBeforeAfterResponse)
def verify_before_after(
    request: VerifyBeforeAfterRequest,
    internal_api_key: str | None = Header(default=None, alias="X-Internal-Api-Key"),
) -> VerifyBeforeAfterResponse:
    return assess_photos(request, internal_api_key)


@app.post("/ai/hotspots", response_model=GeoJSONFeatureCollection)
def hotspots(request: HotspotRequest) -> GeoJSONFeatureCollection:
    return build_mock_hotspots(request)


@app.post("/ai/priorities", response_model=PriorityBatchResponse)
def priorities(request: PriorityBatchRequest) -> PriorityBatchResponse:
    return calculate_priority_scores(request)
