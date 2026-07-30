package com.smartcity.reports.priority.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.priority-scoring.schedule")
public record PrioritySchedulingProperties(long fixedDelayMs, int batchSize) {
}
