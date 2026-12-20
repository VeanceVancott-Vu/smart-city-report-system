from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field


class CamelModel(BaseModel):
    model_config = ConfigDict(populate_by_name=True)


class HealthResponse(CamelModel):
    status: str
    service: str


class VerifyBeforeAfterRequest(CamelModel):
    category: str = Field(min_length=1, max_length=40)
    description: str = Field(max_length=10000)
    before_image: str = Field(alias="beforeImage", min_length=1, max_length=28_000_000)
    after_image: str = Field(alias="afterImage", min_length=1, max_length=28_000_000)


class AssessmentCriterion(CamelModel):
    outcome: Literal["PASS", "FAIL", "INSUFFICIENT_EVIDENCE"]
    reason: str = Field(min_length=1, max_length=1000)


class ImageAssessment(CamelModel):
    location: AssessmentCriterion
    resolution: AssessmentCriterion
    quality: AssessmentCriterion


class VerifyBeforeAfterResponse(ImageAssessment):
    model: str


class ReportHistoryItem(CamelModel):
    report_id: str | None = Field(default=None, alias="reportId")
    category: str | None = None
    status: str | None = None
    latitude: float = Field(..., ge=-90.0, le=90.0)
    longitude: float = Field(..., ge=-180.0, le=180.0)
    created_at: datetime | None = Field(default=None, alias="createdAt")
    severity: int | None = Field(default=None, ge=1, le=5)


class HotspotRequest(CamelModel):
    reports: list[ReportHistoryItem] = Field(default_factory=list)


class GeoJSONPointGeometry(CamelModel):
    type: Literal["Point"] = "Point"
    coordinates: tuple[float, float]


class GeoJSONFeature(CamelModel):
    type: Literal["Feature"] = "Feature"
    geometry: GeoJSONPointGeometry
    properties: dict[str, Any]


class GeoJSONFeatureCollection(CamelModel):
    type: Literal["FeatureCollection"] = "FeatureCollection"
    features: list[GeoJSONFeature]


class PriorityReportItem(CamelModel):
    report_id: str = Field(..., alias="reportId", min_length=1)
    title: str = Field(..., min_length=1)
    description: str = Field(default="")
    category: str = Field(..., min_length=1)
    status: str = Field(..., min_length=1)
    latitude: float = Field(..., ge=-90.0, le=90.0)
    longitude: float = Field(..., ge=-180.0, le=180.0)
    address_text: str | None = Field(default=None, alias="addressText")
    upvote_count: int = Field(default=0, alias="upvoteCount", ge=0)
    created_at: datetime | None = Field(default=None, alias="createdAt")
    nearby_report_count_300m: int = Field(default=0, alias="nearbyReportCount300m", ge=0)
    same_category_report_count_300m: int = Field(default=0, alias="sameCategoryReportCount300m", ge=0)
    active_report_count_300m: int = Field(default=0, alias="activeReportCount300m", ge=0)
    nearby_report_count_500m: int = Field(default=0, alias="nearbyReportCount500m", ge=0)
    reports_last_7_days_500m: int = Field(default=0, alias="reportsLast7Days500m", ge=0)
    spatial_features_available: bool = Field(default=False, alias="spatialFeaturesAvailable")


class PriorityBatchRequest(CamelModel):
    reports: list[PriorityReportItem] = Field(default_factory=list, max_length=500)


class PriorityScoreComponents(CamelModel):
    upvote_score: int = Field(..., alias="upvoteScore", ge=0, le=45)
    crowd_score: int = Field(..., alias="crowdScore", ge=0, le=25)
    urgency_score: int = Field(..., alias="urgencyScore", ge=0, le=30)
    age_score: int = Field(..., alias="ageScore", ge=0, le=12)


class PriorityScoreResult(CamelModel):
    report_id: str = Field(..., alias="reportId")
    priority_score: int = Field(..., alias="priorityScore", ge=0, le=100)
    priority_level: Literal["low", "medium", "high", "critical"] = Field(
        ...,
        alias="priorityLevel",
    )
    confidence: float | None = Field(default=None, ge=0.0, le=1.0)
    components: PriorityScoreComponents
    reasons: list[str]


class PriorityBatchResponse(CamelModel):
    model_version: str = Field(..., alias="modelVersion")
    results: list[PriorityScoreResult]
