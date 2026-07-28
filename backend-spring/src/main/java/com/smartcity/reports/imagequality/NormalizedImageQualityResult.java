package com.smartcity.reports.imagequality;

public record NormalizedImageQualityResult(ImageQualityResponse quality, byte[] normalizedImage, String normalizedMimeType, String normalizedFilename) {
    public boolean isRejected() { return "REJECT".equals(quality.decision()); }
}
