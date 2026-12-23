package com.smartcity.reports.task.api;

import jakarta.validation.constraints.Size;
import java.util.UUID;

public record CompleteTaskRequest(
        @Size(max = 4000, message = "Staff note must be 4000 characters or fewer")
        String staffNote,
        UUID workAttemptId,
        Long expectedMembershipRevision
) {
    public CompleteTaskRequest(String staffNote) { this(staffNote, null, null); }
    public CompleteTaskRequest(String staffNote, UUID workAttemptId) { this(staffNote, workAttemptId, null); }
}
