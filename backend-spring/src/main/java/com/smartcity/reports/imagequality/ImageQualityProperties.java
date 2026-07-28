package com.smartcity.reports.imagequality;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.image-quality")
public record ImageQualityProperties(
        String baseUrl,
        boolean enabled,
        String internalApiKey,
        Duration connectTimeout,
        Duration readTimeout
) {
}
