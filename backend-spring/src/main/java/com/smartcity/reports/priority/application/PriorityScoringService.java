package com.smartcity.reports.priority.application;

import java.util.List;
import java.util.UUID;

public interface PriorityScoringService {

    void recalculate(UUID reportId);

    void recalculateBatch(List<UUID> reportIds);
}
