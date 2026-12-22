package com.smartcity.reports.task.review;

public record PhotoAssessment(String model, Criterion location, Criterion resolution, Criterion quality) {
    public enum Outcome { PASS, FAIL, INSUFFICIENT_EVIDENCE }

    public record Criterion(Outcome outcome, String reason) {
        public Criterion {
            if (outcome == null || reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("Incomplete assessment criterion");
            }
        }
    }

    public PhotoAssessment {
        if (model == null || model.isBlank() || location == null || resolution == null || quality == null) {
            throw new IllegalArgumentException("Incomplete photo assessment");
        }
    }

    public String reviewPriority() {
        return location.outcome() == Outcome.PASS && resolution.outcome() == Outcome.PASS
                && quality.outcome() == Outcome.PASS ? "LOW" : "HIGH";
    }
}
