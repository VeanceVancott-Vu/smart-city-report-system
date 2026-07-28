package com.smartcity.reports.imagequality;

import java.util.List;
import java.util.Map;

public record ImageQualityResponse(
        String decision,
        double qualityScore,
        String primaryIssue,
        String message,
        ImageQualityContext context,
        String category,
        List<ImageQualityIssue> issues,
        Map<String, Object> metrics
) {
    public boolean isRejected() {
        return "REJECT".equals(decision);
    }

    public record ImageQualityIssue(String code, String severity, String message) {
    }
}
