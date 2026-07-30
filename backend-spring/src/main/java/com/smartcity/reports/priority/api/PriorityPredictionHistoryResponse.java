package com.smartcity.reports.priority.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcity.reports.priority.domain.PriorityLevel;
import com.smartcity.reports.priority.domain.PrioritySource;
import java.time.Instant;
import java.util.UUID;

public record PriorityPredictionHistoryResponse(
        UUID id, int priorityScore, PriorityLevel priorityLevel, Double priorityConfidence,
        String modelVersion, PrioritySource source, JsonNode componentScores, JsonNode reasons,
        JsonNode featureSnapshot, boolean requiresManualReview, Instant createdAt
) { }
