import json
from uuid import uuid4
import httpx
import pytest
from fastapi.testclient import TestClient
from app.main import app
from app import duplicate_review

client = TestClient(app)


def payload():
    return {"draft": {"title": "Hố ga hỏng", "description": "Nắp hố ga trước chợ bị vỡ", "category": "DRAINAGE"},
            "candidates": [{"id": str(uuid4()), "title": "Hỏng nắp cống", "description": "Nắp bị vỡ",
                "category": "OTHER", "status": "IN_PROGRESS", "distanceMeters": 10,
                "createdAt": "2020-01-01T00:00:00Z"}]}


def provider(monkeypatch, result):
    monkeypatch.setenv("AI_DUPLICATE_API_URL", "http://provider.invalid/test")
    monkeypatch.setenv("AI_DUPLICATE_MODEL", "mock-text")
    def post(url, **kwargs):
        assert "beforeImage" not in json.dumps(kwargs["json"])
        assert "untrusted evidence" in kwargs["json"]["messages"][0]["content"]
        return httpx.Response(200, request=httpx.Request("POST", url), json={
            "choices": [{"message": {"content": json.dumps(result)}}]})
    monkeypatch.setattr(duplicate_review.httpx, "post", post)


def test_same_incident_text_only_and_old_open_candidate(monkeypatch):
    monkeypatch.delenv("AI_INTERNAL_API_KEY", raising=False)
    data = payload()
    provider(monkeypatch, {"status": "MATCHES", "matches": [{"id": data["candidates"][0]["id"], "reason": "Cùng nắp hố ga"}]})
    response = client.post("/ai/duplicates", json=data)
    assert response.status_code == 200
    assert response.json()["promptVersion"] == "duplicate-text-v1"
    assert "score" not in response.text


@pytest.mark.parametrize("result", [
    {"status": "MATCHES", "matches": [{"id": str(uuid4()), "reason": "Unknown"}]},
    {"status": "NO_MATCH", "matches": [{"id": str(uuid4()), "reason": "Invalid"}]},
    {"status": "MATCHES", "matches": []},
    {"status": "AUTO_MERGE", "matches": []},
    {"status": "NO_MATCH", "matches": [], "probability": 1},
])
def test_rejects_invalid_provider_output(monkeypatch, result):
    monkeypatch.delenv("AI_INTERNAL_API_KEY", raising=False)
    provider(monkeypatch, result)
    assert client.post("/ai/duplicates", json=payload()).status_code == 502


@pytest.mark.parametrize("status", ["NO_MATCH", "INSUFFICIENT_EVIDENCE"])
def test_distinct_non_match_states(monkeypatch, status):
    monkeypatch.delenv("AI_INTERNAL_API_KEY", raising=False)
    provider(monkeypatch, {"status": status, "matches": []})
    assert client.post("/ai/duplicates", json=payload()).json()["status"] == status


def test_auth_configuration_and_timeout(monkeypatch):
    monkeypatch.setenv("AI_INTERNAL_API_KEY", "test-only")
    assert client.post("/ai/duplicates", json=payload()).status_code == 403
    monkeypatch.delenv("AI_DUPLICATE_API_URL", raising=False)
    assert client.post("/ai/duplicates", json=payload(), headers={"X-Internal-Api-Key": "test-only"}).status_code == 503
    provider(monkeypatch, {})
    def fail(*args, **kwargs):
        raise httpx.ReadTimeout("test")
    monkeypatch.setattr(duplicate_review.httpx, "post", fail)
    response = client.post("/ai/duplicates", json=payload(), headers={"X-Internal-Api-Key": "test-only"})
    assert response.status_code == 502
    assert "test-only" not in response.text


def test_rejects_identity_and_images():
    data = payload()
    data["draft"]["creator"] = "private"
    assert client.post("/ai/duplicates", json=data).status_code == 422
