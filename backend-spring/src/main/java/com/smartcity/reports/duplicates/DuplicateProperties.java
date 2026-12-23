package com.smartcity.reports.duplicates;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import java.time.Duration;

@ConfigurationProperties("app.duplicates")
public record DuplicateProperties(@DefaultValue("false") boolean enabled,
    @DefaultValue("200") double radiusMeters, @DefaultValue("20") int maxCandidates,
    @DefaultValue("3") int displayLimit, @DefaultValue("10s") Duration deadline,
    @DefaultValue("15m") Duration sessionTtl, @DefaultValue("http://127.0.0.1:8000") String baseUrl,
    @DefaultValue("") String internalApiKey) {
    public DuplicateProperties {
        if(radiusMeters<=0 || maxCandidates<1 || maxCandidates>100 || displayLimit<1 || displayLimit>maxCandidates
            || deadline.isNegative() || deadline.isZero() || deadline.compareTo(Duration.ofSeconds(10))>0
            || sessionTtl.isNegative() || sessionTtl.isZero()) throw new IllegalArgumentException("Invalid duplicate configuration");
    }
}
