from datetime import datetime, timedelta, timezone

import pytest

import app.services as priority_services
from app.models import PriorityBatchRequest, PriorityReportItem, PriorityScoreResult
from app.services import calculate_priority_scores


SCORED_AT = datetime(2026, 7, 31, 12, 0, tzinfo=timezone.utc)


def _score(
    created_at: datetime | None,
    **overrides: object,
) -> PriorityScoreResult:
    values: dict[str, object] = {
        "report_id": "age-test-report",
        "title": "Routine maintenance issue",
        "description": "Standard service request.",
        "category": "OTHER",
        "status": "SUBMITTED",
        "latitude": 10.8,
        "longitude": 106.7,
        "upvote_count": 0,
        "created_at": created_at,
    }
    values.update(overrides)
    request = PriorityBatchRequest(reports=[PriorityReportItem(**values)])
    return calculate_priority_scores(request, scored_at=SCORED_AT).results[0]


@pytest.mark.parametrize(
    ("age_hours", "expected_age_score"),
    [
        (0, 0),
        (23.99, 0),
        (24, 4),
        (71.99, 4),
        (72, 8),
        (167.99, 8),
        (168, 12),
        (240, 12),
    ],
)
def test_age_score_uses_documented_bands(
    age_hours: float,
    expected_age_score: int,
) -> None:
    result = _score(SCORED_AT - timedelta(hours=age_hours))

    assert result.components.age_score == expected_age_score
    assert result.priority_score == 6 + expected_age_score


@pytest.mark.parametrize(
    "created_at",
    [
        None,
        SCORED_AT + timedelta(days=1),
    ],
)
def test_missing_or_future_created_at_contributes_zero(
    created_at: datetime | None,
) -> None:
    result = _score(created_at)

    assert result.components.age_score == 0
    assert result.priority_score == 6


def test_naive_created_at_is_treated_as_utc() -> None:
    created_at = (SCORED_AT - timedelta(days=8)).replace(tzinfo=None)

    result = _score(created_at)

    assert result.components.age_score == 12


def test_timezone_offset_is_normalized_to_utc() -> None:
    utc_created_at = SCORED_AT - timedelta(days=2)
    offset_created_at = utc_created_at.astimezone(timezone(timedelta(hours=7)))

    result = _score(offset_created_at)

    assert result.components.age_score == 4


def test_batch_captures_the_scoring_time_once(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    class CountingDateTime(datetime):
        calls = 0

        @classmethod
        def now(cls, tz: timezone | None = None) -> datetime:
            cls.calls += 1
            return SCORED_AT

    monkeypatch.setattr(priority_services, "datetime", CountingDateTime)
    created_at = SCORED_AT - timedelta(hours=23)
    request = PriorityBatchRequest(
        reports=[
            PriorityReportItem(
                report_id=f"batch-{index}",
                title="Routine issue",
                category="OTHER",
                status="SUBMITTED",
                latitude=10.8,
                longitude=106.7,
                created_at=created_at,
            )
            for index in range(2)
        ]
    )

    response = calculate_priority_scores(request)

    assert CountingDateTime.calls == 1
    assert [result.components.age_score for result in response.results] == [0, 0]


def test_age_score_uses_only_remaining_score_headroom() -> None:
    result = _score(
        SCORED_AT - timedelta(days=8),
        title="Fire at the market",
        description="Fire requires attention.",
        upvote_count=7,
        nearby_report_count_300m=7,
    )

    components = result.components
    assert components.upvote_score == 45
    assert components.crowd_score == 25
    assert components.urgency_score == 22
    assert components.age_score == 8
    assert result.priority_score == 100
    assert sum(
        (
            components.upvote_score,
            components.crowd_score,
            components.urgency_score,
            components.age_score,
        )
    ) == result.priority_score
    assert "eligible for 12 points; 8 were applied" in result.reasons[-1]


def test_closed_report_zeroes_age_and_all_other_components() -> None:
    result = _score(
        SCORED_AT - timedelta(days=8),
        status="FIXED",
        title="Fire at the market",
        description="Critical fire.",
        category="WATER_LEAK",
        upvote_count=50,
        nearby_report_count_300m=20,
    )

    assert result.priority_score == 0
    assert result.components.upvote_score == 0
    assert result.components.crowd_score == 0
    assert result.components.urgency_score == 0
    assert result.components.age_score == 0


def test_age_scoring_bumps_the_rule_model_version() -> None:
    response = calculate_priority_scores(
        PriorityBatchRequest(
            reports=[
                PriorityReportItem(
                    report_id="version-test",
                    title="Routine issue",
                    category="OTHER",
                    status="SUBMITTED",
                    latitude=10.8,
                    longitude=106.7,
                )
            ]
        ),
        scored_at=SCORED_AT,
    )

    assert response.model_version == "priority-lite-v2"
