from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_health_returns_ok() -> None:
    response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {
        "status": "ok",
        "service": "ai-service-fastapi",
    }


def _image(color):
    import base64
    import io
    from PIL import Image

    output = io.BytesIO()
    Image.new("RGB", (64, 64), color).save(output, format="PNG")
    return base64.b64encode(output.getvalue()).decode("ascii")


def _request():
    return {
        "category": "GARBAGE",
        "description": "Waste near the curb",
        "beforeImage": _image("red"),
        "afterImage": _image("green"),
    }


def test_verify_before_after_sends_actual_image_content(monkeypatch):
    import httpx
    import json

    monkeypatch.setenv("AI_VISION_API_URL", "https://vision.example.test/chat/completions")
    monkeypatch.setenv("AI_VISION_MODEL", "test-model")
    monkeypatch.delenv("AI_INTERNAL_API_KEY", raising=False)
    statuses = {
        "location": {"outcome": "INSUFFICIENT_EVIDENCE", "reason": "No landmarks"},
        "resolution": {"outcome": "PASS", "reason": "Waste cleared"},
        "quality": {"outcome": "PASS", "reason": "Clear photos"},
    }

    def provider(url, **kwargs):
        content = kwargs["json"]["messages"][1]["content"]
        before = content[2]["image_url"]["url"]
        after = content[4]["image_url"]["url"]
        assert before.startswith("data:image/jpeg;base64,")
        assert after.startswith("data:image/jpeg;base64,")
        assert before != after
        return httpx.Response(200, json={"choices": [{"message": {"content": json.dumps(statuses)}}]},
                              request=httpx.Request("POST", url))

    monkeypatch.setattr(httpx, "post", provider)
    response = client.post("/ai/verify-before-after", json=_request())
    assert response.status_code == 200
    assert response.json() == {"model": "test-model", **statuses}


def test_verify_before_after_reports_unconfigured_service(monkeypatch):
    monkeypatch.delenv("AI_VISION_API_URL", raising=False)
    monkeypatch.delenv("AI_INTERNAL_API_KEY", raising=False)
    response = client.post("/ai/verify-before-after", json=_request())
    assert response.status_code == 503


def test_verify_before_after_rejects_invalid_image(monkeypatch):
    monkeypatch.setenv("AI_VISION_API_URL", "https://vision.example.test/chat/completions")
    monkeypatch.setenv("AI_VISION_MODEL", "test-model")
    monkeypatch.delenv("AI_INTERNAL_API_KEY", raising=False)
    request = _request()
    request["beforeImage"] = "invalid"
    assert client.post("/ai/verify-before-after", json=request).status_code == 422


def test_verify_before_after_requires_configured_internal_key(monkeypatch):
    monkeypatch.setenv("AI_INTERNAL_API_KEY", "test-only")
    assert client.post("/ai/verify-before-after", json=_request()).status_code == 403


def test_hotspots_returns_geojson_feature_collection() -> None:
    response = client.post(
        "/ai/hotspots",
        json={
            "reports": [
                {
                    "reportId": "R-1",
                    "category": "road",
                    "status": "resolved",
                    "latitude": 10.7769,
                    "longitude": 106.7009,
                    "severity": 4,
                },
                {
                    "reportId": "R-2",
                    "category": "lighting",
                    "status": "open",
                    "latitude": 10.823,
                    "longitude": 106.6296,
                    "severity": 2,
                },
            ]
        },
    )

    body = response.json()
    assert response.status_code == 200
    assert body["type"] == "FeatureCollection"
    assert len(body["features"]) == 2
    assert body["features"][0]["type"] == "Feature"
    assert body["features"][0]["geometry"]["type"] == "Point"
    assert body["features"][0]["properties"]["source"] == "mock"


def test_priorities_combines_upvotes_crowd_and_urgency() -> None:
    response = client.post(
        "/ai/priorities",
        json={
            "reports": [
                {
                    "reportId": "urgent-market-leak",
                    "title": "Dangerous water leak",
                    "description": "Vỡ ống gây ngập sâu, cần sửa khẩn cấp.",
                    "category": "WATER_LEAK",
                    "status": "SUBMITTED",
                    "latitude": 10.7769,
                    "longitude": 106.7009,
                    "addressText": "Chợ Bến Thành",
                    "upvoteCount": 7,
                    "createdAt": "2020-01-01T00:00:00Z",
                },
                {
                    "reportId": "nearby-light",
                    "title": "Street light is out",
                    "description": "One lamp is not working.",
                    "category": "STREET_LIGHT",
                    "status": "SUBMITTED",
                    "latitude": 10.7770,
                    "longitude": 106.7010,
                    "addressText": "Side street",
                    "upvoteCount": 0,
                },
            ]
        },
    )

    body = response.json()
    urgent = body["results"][0]
    nearby = body["results"][1]

    assert response.status_code == 200
    assert body["modelVersion"] == "priority-lite-v2"
    assert urgent["priorityScore"] > nearby["priorityScore"]
    assert urgent["priorityLevel"] == "critical"
    assert urgent["confidence"] == 1.0
    assert urgent["components"]["upvoteScore"] == 45
    assert urgent["components"]["crowdScore"] > 0
    assert urgent["components"]["urgencyScore"] > 15
    assert urgent["components"]["ageScore"] == 12
    assert len(urgent["reasons"]) == 4


def test_priorities_gives_more_upvotes_a_higher_score() -> None:
    common = {
        "title": "Street light is out",
        "description": "A lamp is not working.",
        "category": "STREET_LIGHT",
        "status": "SUBMITTED",
        "latitude": 10.8,
        "longitude": 106.7,
    }
    response = client.post(
        "/ai/priorities",
        json={
            "reports": [
                {"reportId": "no-votes", "upvoteCount": 0, **common},
                {
                    "reportId": "many-votes",
                    "upvoteCount": 5,
                    **{**common, "latitude": 11.0},
                },
            ]
        },
    )

    results = response.json()["results"]

    assert response.status_code == 200
    assert results[1]["priorityScore"] > results[0]["priorityScore"]


def test_priorities_zeroes_closed_reports() -> None:
    response = client.post(
        "/ai/priorities",
        json={
            "reports": [
                {
                    "reportId": "fixed-report",
                    "title": "Fixed sinkhole",
                    "description": "This urgent sinkhole was repaired.",
                    "category": "ROAD_DAMAGE",
                    "status": "FIXED",
                    "latitude": 10.8,
                    "longitude": 106.7,
                    "addressText": "Busy market",
                    "upvoteCount": 50,
                    "createdAt": "2020-01-01T00:00:00Z",
                }
            ]
        },
    )

    result = response.json()["results"][0]

    assert response.status_code == 200
    assert result["priorityScore"] == 0
    assert result["components"] == {
        "upvoteScore": 0,
        "crowdScore": 0,
        "urgencyScore": 0,
        "ageScore": 0,
    }


def test_priorities_rejects_negative_upvotes() -> None:
    response = client.post(
        "/ai/priorities",
        json={
            "reports": [
                {
                    "reportId": "invalid",
                    "title": "Invalid report",
                    "category": "OTHER",
                    "status": "SUBMITTED",
                    "latitude": 10.8,
                    "longitude": 106.7,
                    "upvoteCount": -1,
                }
            ]
        },
    )

    assert response.status_code == 422
