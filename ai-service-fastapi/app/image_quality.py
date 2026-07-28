"""Explainable, CPU-only image quality checks for internal Spring Boot calls."""
from __future__ import annotations

import io
import math
import os
import uuid
from dataclasses import dataclass
from enum import Enum
from typing import Literal

import cv2
import numpy as np
from pillow_heif import register_heif_opener
from fastapi import APIRouter, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import JSONResponse, Response
from PIL import Image, ImageFile, ImageOps, UnidentifiedImageError
from pydantic import BaseModel, ConfigDict, Field

router = APIRouter(prefix="/internal/v1/image-quality", tags=["image-quality"])
MAX_BYTES = int(os.getenv("IMAGE_QUALITY_MAX_FILE_BYTES", str(10 * 1024 * 1024)))
INTERNAL_API_KEY = os.getenv("AI_INTERNAL_API_KEY", "")
register_heif_opener()
ALLOWED_FORMATS = {"JPEG", "PNG", "WEBP", "HEIF"}
MAX_PIXELS = 16_000_000
MAX_DIMENSION = 4096
Image.MAX_IMAGE_PIXELS = MAX_PIXELS


class Context(str, Enum):
    CITIZEN_BEFORE = "CITIZEN_BEFORE"
    STAFF_AFTER = "STAFF_AFTER"


class Decision(str, Enum):
    PASS = "PASS"
    WARNING = "WARNING"
    REJECT = "REJECT"


@dataclass(frozen=True)
class Thresholds:
    min_width: int
    min_height: int
    min_laplacian: float
    warning_laplacian: float
    min_entropy: float
    min_edge_density: float


THRESHOLDS = {
    Context.CITIZEN_BEFORE: Thresholds(640, 480, 35.0, 65.0, 3.0, 0.008),
    Context.STAFF_AFTER: Thresholds(800, 600, 55.0, 85.0, 3.5, 0.012),
}


class Issue(BaseModel):
    model_config = ConfigDict(populate_by_name=True)
    code: str
    severity: Literal["WARNING", "REJECT"]
    message: str


class QualityResponse(BaseModel):
    model_config = ConfigDict(populate_by_name=True)
    decision: Decision
    quality_score: float = Field(alias="qualityScore", ge=0, le=100)
    primary_issue: str | None = Field(alias="primaryIssue", default=None)
    message: str
    context: Context
    category: str | None = None
    issues: list[Issue]
    metrics: dict[str, float | int | bool | str] = Field(default_factory=dict)


class NormalizationMetadata(BaseModel):
    detectedFormat: str
    normalizedFormat: str = "JPEG"
    originalWidth: int
    originalHeight: int
    normalizedWidth: int
    normalizedHeight: int
    orientationCorrected: bool
    hadAlpha: bool


def _protect(key: str | None) -> None:
    if INTERNAL_API_KEY and key != INTERNAL_API_KEY:
        raise HTTPException(status_code=401, detail="Invalid internal API key")


@router.post("/analyze", response_model=QualityResponse)
async def analyze(
    file: UploadFile = File(...),
    context: Context = Form(...),
    category: str | None = Form(default=None),
    internal_api_key: str | None = Header(default=None, alias="X-Internal-Api-Key"),
) -> QualityResponse:
    _protect(internal_api_key)
    data = await file.read(MAX_BYTES + 1)
    return analyze_bytes(data, file.filename or "", file.content_type, context, category)


@router.post("/normalize-and-check")
async def normalize_and_check(
    file: UploadFile = File(...), context: Context = Form(...), category: str | None = Form(default=None),
    declared_mime: str | None = Form(default=None), original_filename: str | None = Form(default=None),
    internal_api_key: str | None = Header(default=None, alias="X-Internal-Api-Key"),
) -> Response:
    _protect(internal_api_key)
    data = await file.read(MAX_BYTES + 1)
    name = original_filename or file.filename or "image"
    try:
        jpeg, metadata = normalize_to_jpeg(data)
    except ValueError as exc:
        return JSONResponse(status_code=422, content={"code": "IMAGE_DECODE_FAILED", "message": str(exc)})
    result = analyze_bytes(jpeg, "normalized.jpg", "image/jpeg", context, category)
    if result.is_rejected if hasattr(result, "is_rejected") else result.decision is Decision.REJECT:
        return JSONResponse(status_code=200, content=result.model_dump(by_alias=True))
    payload = result.model_dump(by_alias=True)
    payload["normalization"] = metadata.model_dump()
    boundary = f"smart-city-{uuid.uuid4().hex}"
    body = b"".join((
        f"--{boundary}\r\nContent-Type: application/json\r\nContent-Disposition: form-data; name=\"result\"\r\n\r\n".encode(),
        __import__("json").dumps(payload).encode(), b"\r\n",
        f"--{boundary}\r\nContent-Type: image/jpeg\r\nContent-Disposition: attachment; name=\"normalizedImage\"; filename=\"normalized.jpg\"\r\n\r\n".encode(),
        jpeg, f"\r\n--{boundary}--\r\n".encode(),
    ))
    return Response(content=body, media_type=f"multipart/mixed; boundary={boundary}")


def normalize_to_jpeg(data: bytes) -> tuple[bytes, NormalizationMetadata]:
    if not data or len(data) > MAX_BYTES:
        raise ValueError("Image is empty or exceeds the 10 MB limit.")
    try:
        with Image.open(io.BytesIO(data)) as source:
            source.load()
            if source.format not in ALLOWED_FORMATS:
                raise ValueError("Unsupported image format.")
            width, height, fmt, mode = source.width, source.height, source.format, source.mode
            if width > MAX_DIMENSION or height > MAX_DIMENSION or width * height > MAX_PIXELS:
                raise ValueError("Image dimensions exceed the safe limit.")
            corrected = ImageOps.exif_transpose(source)
            had_alpha = corrected.mode in {"RGBA", "LA"}
            if had_alpha:
                base = Image.new("RGB", corrected.size, "white"); rgba = corrected.convert("RGBA")
                base.paste(rgba, mask=rgba.getchannel("A")); corrected = base
            else: corrected = corrected.convert("RGB")
            output = io.BytesIO(); corrected.save(output, format="JPEG", quality=90, optimize=True)
            return output.getvalue(), NormalizationMetadata(detectedFormat=fmt, originalWidth=width, originalHeight=height, normalizedWidth=corrected.width, normalizedHeight=corrected.height, orientationCorrected=(corrected.size != (width, height)), hadAlpha=had_alpha)
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError) as exc:
        raise ValueError("The selected image could not be decoded.") from exc


def analyze_bytes(
    data: bytes, filename: str, content_type: str | None, context: Context,
    category: str | None = None,
) -> QualityResponse:
    issues: list[Issue] = []
    if not data:
        return _reject(context, category, "EMPTY_IMAGE_FILE", "The selected image is empty.")
    if len(data) > MAX_BYTES:
        return _reject(context, category, "IMAGE_FILE_TOO_LARGE", "The image exceeds the 10 MB limit.")
    try:
        with Image.open(io.BytesIO(data)) as source:
            image_format = source.format
            if image_format not in ALLOWED_FORMATS:
                return _reject(context, category, "UNSUPPORTED_IMAGE_FORMAT", "Use JPEG, PNG, WEBP, HEIC, or HEIF images.")
            if source.width > MAX_DIMENSION or source.height > MAX_DIMENSION or source.width * source.height > MAX_PIXELS:
                return _reject(context, category, "IMAGE_DIMENSIONS_TOO_LARGE", "Image dimensions exceed the safe limit.")
            source.verify()
        with Image.open(io.BytesIO(data)) as source:
            normalized = ImageOps.exif_transpose(source)
            if normalized.mode in {"RGBA", "LA"}:
                background = Image.new("RGB", normalized.size, "white")
                background.paste(normalized.convert("RGBA"), mask=normalized.convert("RGBA").getchannel("A"))
                normalized = background
            else:
                normalized = normalized.convert("RGB")
            rgb = np.asarray(normalized)
    except (UnidentifiedImageError, OSError, ValueError):
        return _reject(context, category, "CORRUPTED_IMAGE_FILE", "The selected image cannot be decoded.")

    height, width = rgb.shape[:2]
    ratio = max(width / height, height / width)
    thresholds = THRESHOLDS[context]
    metrics: dict[str, float | int | bool | str] = {
        "width": width, "height": height, "totalPixels": width * height,
        "aspectRatio": round(ratio, 3), "fileSizeBytes": len(data), "format": image_format,
    }
    if width < thresholds.min_width or height < thresholds.min_height:
        issues.append(Issue(code="IMAGE_RESOLUTION_TOO_LOW", severity="REJECT", message="Image resolution is too low."))
    if ratio > 4.0:
        issues.append(Issue(code="IMAGE_ASPECT_RATIO_INVALID", severity="REJECT", message="Image aspect ratio is not supported."))

    analysis = _resize(rgb)
    gray = cv2.cvtColor(analysis, cv2.COLOR_RGB2GRAY)
    histogram = np.bincount(gray.ravel(), minlength=256).astype(float)
    probabilities = histogram / max(histogram.sum(), 1)
    entropy = float(-np.sum(probabilities[probabilities > 0] * np.log2(probabilities[probabilities > 0])))
    laplacian = float(cv2.Laplacian(gray, cv2.CV_64F).var())
    edges = cv2.Canny(gray, 80, 160)
    edge_density = float(np.mean(edges > 0))
    mean = float(np.mean(gray)); median = float(np.median(gray))
    dark = float(np.mean(gray < 30)); bright = float(np.mean(gray > 225))
    std = float(np.std(gray)); percentile_contrast = float(np.percentile(gray, 95) - np.percentile(gray, 5))
    dominant = _dominant_ratio(analysis)
    metrics.update({
        "laplacianVariance": round(laplacian, 2), "sharpnessScore": _score(laplacian, 0, 150),
        "meanBrightness": round(mean, 2), "medianBrightness": round(median, 2),
        "darkPixelRatio": round(dark, 4), "brightPixelRatio": round(bright, 4),
        "contrastStdDev": round(std, 2), "percentileContrast": round(percentile_contrast, 2),
        "dominantColorRatio": round(dominant, 4), "colorVariance": round(float(np.var(analysis)), 2),
        "entropy": round(entropy, 3), "entropyScore": _score(entropy, 0, 8),
        "edgeDensity": round(edge_density, 5), "detailScore": _score(edge_density, 0, 0.08),
    })
    if laplacian < thresholds.min_laplacian:
        issues.append(Issue(code="IMAGE_TOO_BLURRY", severity="REJECT", message="Image is too blurry to verify."))
    elif laplacian < thresholds.warning_laplacian:
        issues.append(Issue(code="IMAGE_TOO_BLURRY", severity="WARNING", message="Image may be blurry."))
    if (mean < 45 and dark > .55) or (mean < 28 and dark > .8):
        issues.append(Issue(code="IMAGE_TOO_DARK", severity="REJECT", message="Image is too dark to verify."))
    if (mean > 220 and bright > .55):
        issues.append(Issue(code="IMAGE_TOO_BRIGHT", severity="REJECT", message="Image is too bright to verify."))
    elif bright > .45:
        issues.append(Issue(code="IMAGE_OVEREXPOSED", severity="WARNING", message="Image contains large overexposed areas."))
    if std < 18 and percentile_contrast < 45:
        issues.append(Issue(code="IMAGE_LOW_CONTRAST", severity="WARNING", message="Image has low contrast."))
    nearly_uniform = dominant > .88 and entropy < 2.5 and edge_density < .005 and percentile_contrast < 30
    if nearly_uniform:
        issues.append(Issue(code="IMAGE_BLANK_OR_EMPTY", severity="REJECT", message="Image appears blank or nearly uniform."))
    elif dominant > .75 and entropy < thresholds.min_entropy:
        issues.append(Issue(code="IMAGE_NEARLY_UNIFORM", severity="WARNING", message="Image has very little visual variation."))
    if entropy < thresholds.min_entropy:
        issues.append(Issue(code="IMAGE_LOW_INFORMATION", severity="WARNING", message="Image contains little visual information."))
    if edge_density < thresholds.min_edge_density:
        issues.append(Issue(code="IMAGE_TOO_FEW_DETAILS", severity="WARNING", message="Image contains few visible details."))
    occlusion = _occlusion_risk(gray, laplacian)
    metrics["occlusionRiskScore"] = round(occlusion, 3); metrics["possibleOcclusion"] = occlusion >= .55
    if occlusion >= .7:
        issues.append(Issue(code="POSSIBLE_CAMERA_OCCLUSION", severity="WARNING", message="Image may be partially obscured."))
    screenshot, signals = _screenshot_risk(filename, gray, edges)
    metrics["screenshotRiskScore"] = round(screenshot, 3); metrics["possibleScreenshot"] = screenshot >= .55
    metrics["screenshotSignals"] = ",".join(signals)
    if screenshot >= (.55 if context is Context.CITIZEN_BEFORE else .45):
        issues.append(Issue(code="POSSIBLE_SCREENSHOT", severity="REJECT" if context is Context.STAFF_AFTER and screenshot >= .7 else "WARNING", message="Image may be a screenshot."))
    clarity = max(0.0, min(1.0, (.25 * _score(laplacian, 0, 150) + .15 * _score(std, 0, 64) + .2 * _score(entropy, 0, 8) + .2 * _score(edge_density, 0, .08) + .2 * (1 - max(occlusion, screenshot)))))
    metrics["contentClarityScore"] = round(clarity, 3)
    if clarity < .28 and not any(item.severity == "REJECT" for item in issues):
        issues.append(Issue(code="IMAGE_CONTENT_UNCLEAR", severity="WARNING", message="Image content is not sufficiently clear."))
    reject = [item for item in issues if item.severity == "REJECT"]
    decision = Decision.REJECT if reject else Decision.WARNING if issues else Decision.PASS
    quality = round(max(0, min(100, clarity * 100 - len(reject) * 12 - sum(i.severity == "WARNING" for i in issues) * 3)), 1)
    primary = (reject or issues)[0].code if issues else None
    message = "Image quality passed." if decision is Decision.PASS else (reject or issues)[0].message
    return QualityResponse(decision=decision, qualityScore=quality, primaryIssue=primary, message=message, context=context, category=category, issues=issues, metrics=metrics)


def _reject(context: Context, category: str | None, code: str, message: str) -> QualityResponse:
    return QualityResponse(decision=Decision.REJECT, qualityScore=0, primaryIssue=code, message=message, context=context, category=category, issues=[Issue(code=code, severity="REJECT", message=message)])


def _resize(rgb: np.ndarray) -> np.ndarray:
    height, width = rgb.shape[:2]
    if width <= 1024:
        return rgb
    ratio = 1024 / width
    return cv2.resize(rgb, (1024, max(1, round(height * ratio))), interpolation=cv2.INTER_AREA)


def _score(value: float, low: float, high: float) -> float:
    return round(max(0.0, min(1.0, (value - low) / (high - low))), 3)


def _dominant_ratio(rgb: np.ndarray) -> float:
    bins = (rgb // 32).reshape(-1, 3)
    _, counts = np.unique(bins, axis=0, return_counts=True)
    return float(counts.max() / bins.shape[0])


def _occlusion_risk(gray: np.ndarray, laplacian: float) -> float:
    rows = np.array_split(gray, 3, axis=0)
    cells = [cell for row in rows for cell in np.array_split(row, 3, axis=1)]
    flat = sum(float(np.std(cell)) < 12 and float(np.mean(cv2.Canny(cell, 80, 160) > 0)) < .008 for cell in cells) / 9
    return min(1.0, .65 * flat + .35 * (1 - _score(laplacian, 0, 100)))


def _screenshot_risk(filename: str, gray: np.ndarray, edges: np.ndarray) -> tuple[float, list[str]]:
    signals: list[str] = []
    lower = filename.casefold()
    if any(word in lower for word in ("screenshot", "screen shot", "capture", "screencap")):
        signals.append("filename")
    lines = cv2.HoughLinesP(edges, 1, np.pi / 180, threshold=80, minLineLength=max(40, gray.shape[1] // 3), maxLineGap=8)
    if lines is not None and len(lines) >= 8:
        signals.append("longStraightLines")
    border = np.concatenate((gray[: max(1, gray.shape[0] // 12)].ravel(), gray[-max(1, gray.shape[0] // 12):].ravel()))
    if float(np.std(border)) < 18:
        signals.append("flatTopBottomBars")
    return min(1.0, len(signals) * .28), signals
