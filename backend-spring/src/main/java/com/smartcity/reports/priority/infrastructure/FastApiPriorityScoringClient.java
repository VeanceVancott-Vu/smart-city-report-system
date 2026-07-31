package com.smartcity.reports.priority.infrastructure;

import com.smartcity.reports.priority.application.PriorityScoringClient;
import com.smartcity.reports.priority.application.PrioritySpatialFeatureService;
import com.smartcity.reports.priority.application.PrioritySpatialFeatures;
import com.smartcity.reports.priority.config.PriorityAiProperties;
import com.smartcity.reports.priority.domain.PriorityLevel;
import com.smartcity.reports.report.domain.Report;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class FastApiPriorityScoringClient implements PriorityScoringClient {

    private static final Logger LOGGER = LoggerFactory.getLogger(FastApiPriorityScoringClient.class);

    private final RestClient restClient;
    private final boolean enabled;
    private final PrioritySpatialFeatureService spatialFeatureService;

    @Autowired
    public FastApiPriorityScoringClient(
            RestClient.Builder restClientBuilder,
            PriorityAiProperties properties,
            PrioritySpatialFeatureService spatialFeatureService
    ) {
        this(createRestClient(restClientBuilder, properties), properties.enabled(), spatialFeatureService);
    }

    FastApiPriorityScoringClient(RestClient restClient, boolean enabled) {
        this(restClient, enabled, null);
    }

    FastApiPriorityScoringClient(
            RestClient restClient,
            boolean enabled,
            PrioritySpatialFeatureService spatialFeatureService
    ) {
        this.restClient = restClient;
        this.enabled = enabled;
        this.spatialFeatureService = spatialFeatureService;
    }

    @Override
    public List<PriorityPrediction> calculatePriorities(List<Report> reports) {
        if (!enabled || reports.isEmpty()) {
            return List.of();
        }

        List<PriorityReportRequest> reportRequests = reports.stream()
                .map(report -> PriorityReportRequest.from(report, featuresFor(report.getId())))
                .toList();
        PriorityBatchRequest request = new PriorityBatchRequest(reportRequests);

        try {
            PriorityBatchResponse response = restClient.post()
                    .uri("/ai/priorities")
                    .body(request)
                    .retrieve()
                    .body(PriorityBatchResponse.class);
            return validScores(response, request);
        } catch (RestClientException exception) {
            LOGGER.warn(
                    "Priority AI service is unavailable; keeping stored report scores: {}",
                    exception.getMessage()
            );
            return List.of();
        }
    }

    private PrioritySpatialFeatures featuresFor(UUID reportId) {
        if (spatialFeatureService == null) {
            return PrioritySpatialFeatures.unavailable();
        }
        PrioritySpatialFeatures features = spatialFeatureService.featuresFor(reportId);
        return features == null ? PrioritySpatialFeatures.unavailable() : features;
    }

    private static RestClient createRestClient(
            RestClient.Builder builder,
            PriorityAiProperties properties
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        return builder
                .baseUrl(stripTrailingSlash(properties.baseUrl()))
                .requestFactory(requestFactory)
                .build();
    }

    private static List<PriorityPrediction> validScores(
            PriorityBatchResponse response,
            PriorityBatchRequest request
    ) {
        if (response == null
                || response.results() == null
                || response.modelVersion() == null
                || response.modelVersion().isBlank()) {
            return List.of();
        }

        Map<UUID, PriorityReportRequest> requestedReports = request.reports().stream()
                .collect(Collectors.toMap(
                        PriorityReportRequest::reportId,
                        Function.identity(),
                        (first, ignored) -> first,
                        LinkedHashMap::new
                ));
        Set<UUID> requestedIds = requestedReports.keySet();
        Map<UUID, PriorityPrediction> predictions = new LinkedHashMap<>();

        for (PriorityScoreResult result : response.results()) {
            if (result == null
                    || result.reportId() == null
                    || result.priorityScore() == null
                    || result.priorityLevel() == null
                    || !requestedIds.contains(result.reportId())) {
                continue;
            }

            try {
                int score = result.priorityScore();
                if (score < 0 || score > 100) {
                    continue;
                }

                PriorityReportRequest sourceRequest = requestedReports.get(result.reportId());
                predictions.put(result.reportId(), new PriorityPrediction(
                        result.reportId(),
                        score,
                        PriorityLevel.valueOf(result.priorityLevel().toUpperCase(Locale.ROOT)),
                        result.confidence(),
                        response.modelVersion(),
                        result.components() == null ? Map.of() : result.components().toMap(),
                        result.reasons() == null ? List.of() : List.copyOf(result.reasons()),
                        sourceRequest == null ? Map.of() : sourceRequest.toFeatureSnapshot()
                ));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed enum values from the external service.
            }
        }

        return List.copyOf(predictions.values());
    }

    private static String stripTrailingSlash(String value) {
        if (value.endsWith("/")) {
            return value.substring(0, value.length() - 1);
        }
        return value;
    }

    private record PriorityBatchRequest(List<PriorityReportRequest> reports) {
    }

    private record PriorityReportRequest(
            UUID reportId,
            String title,
            String description,
            String category,
            String status,
            double latitude,
            double longitude,
            String addressText,
            int upvoteCount,
            String createdAt,
            int nearbyReportCount300m,
            int sameCategoryReportCount300m,
            int activeReportCount300m,
            int nearbyReportCount500m,
            int reportsLast7Days500m,
            boolean spatialFeaturesAvailable
    ) {
        private static PriorityReportRequest from(Report report, PrioritySpatialFeatures features) {
            return new PriorityReportRequest(
                    report.getId(),
                    report.getTitle(),
                    report.getDescription(),
                    report.getCategory().name(),
                    report.getStatus().name(),
                    report.getLatitude(),
                    report.getLongitude(),
                    report.getAddressText(),
                    report.getUpvoteCount(),
                    report.getCreatedAt() == null ? null : report.getCreatedAt().toString(),
                    features.nearbyReportCount300m(),
                    features.sameCategoryReportCount300m(),
                    features.activeReportCount300m(),
                    features.nearbyReportCount500m(),
                    features.reportsLast7Days500m(),
                    features.spatialFeaturesAvailable()
            );
        }

        private Map<String, Object> toFeatureSnapshot() {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("nearbyReportCount300m", nearbyReportCount300m);
            snapshot.put("sameCategoryReportCount300m", sameCategoryReportCount300m);
            snapshot.put("activeReportCount300m", activeReportCount300m);
            snapshot.put("nearbyReportCount500m", nearbyReportCount500m);
            snapshot.put("reportsLast7Days500m", reportsLast7Days500m);
            snapshot.put("spatialFeaturesAvailable", spatialFeaturesAvailable);
            return Map.copyOf(snapshot);
        }
    }

    private record PriorityBatchResponse(
            String modelVersion,
            List<PriorityScoreResult> results
    ) {
    }

    private record PriorityScoreResult(
            UUID reportId,
            Integer priorityScore,
            String priorityLevel,
            Double confidence,
            PriorityComponents components,
            List<String> reasons
    ) {
    }

    private record PriorityComponents(
            Integer upvoteScore,
            Integer crowdScore,
            Integer urgencyScore,
            Integer ageScore
    ) {
        private Map<String, Integer> toMap() {
            Map<String, Integer> result = new LinkedHashMap<>();
            if (upvoteScore != null) {
                result.put("upvoteScore", upvoteScore);
            }
            if (crowdScore != null) {
                result.put("crowdScore", crowdScore);
            }
            if (urgencyScore != null) {
                result.put("urgencyScore", urgencyScore);
            }
            if (ageScore != null) {
                result.put("ageScore", ageScore);
            }
            return Map.copyOf(result);
        }
    }
}
