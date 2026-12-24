package com.smartcity.reports.dev;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.report.domain.Report;
import com.smartcity.reports.report.persistence.ReportRepository;
import com.smartcity.reports.task.domain.Task;
import com.smartcity.reports.task.persistence.TaskRepository;
import com.smartcity.reports.user.domain.User;
import com.smartcity.reports.user.persistence.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DevSeedSafetyTest {
    @Test
    void localAndDevDoNotSeedByDefault() {
        for (String profile : List.of("local", "dev")) {
            new ApplicationContextRunner()
                    .withUserConfiguration(DevUserSeeder.class, DevDemoDataSeeder.class)
                    .withPropertyValues("spring.profiles.active=" + profile)
                    .run(context -> {
                        assertThat(context).doesNotHaveBean(DevUserSeeder.class);
                        assertThat(context).doesNotHaveBean(DevDemoDataSeeder.class);
                    });
        }
    }

    @Test
    void seedTemplatesCanBeIdentifiedWithoutWritingToADatabase() throws Exception {
        UserRepository users = mock(UserRepository.class);
        ReportRepository reports = mock(ReportRepository.class);
        TaskRepository tasks = mock(TaskRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        Map<String, User> userRows = new LinkedHashMap<>();
        Map<UUID, Report> reportRows = new LinkedHashMap<>();
        Map<UUID, Task> taskRows = new LinkedHashMap<>();
        when(encoder.encode(anyString())).thenReturn("test-encoded-password");
        when(users.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            userRows.put(user.getEmail(), user);
            return user;
        });
        new DevUserSeeder(users, encoder).seedUsers();
        when(users.findByEmailIgnoreCase(anyString())).thenAnswer(invocation ->
                java.util.Optional.ofNullable(userRows.get(invocation.getArgument(0))));
        when(reports.save(any(Report.class))).thenAnswer(invocation -> {
            Report report = invocation.getArgument(0);
            reportRows.put(report.getId(), report);
            return report;
        });
        when(reports.saveAll(any())).thenAnswer(invocation -> {
            Iterable<Report> batch = invocation.getArgument(0);
            List<Report> saved = new ArrayList<>();
            for (Report report : batch) {
                reportRows.put(report.getId(), report);
                saved.add(report);
            }
            return saved;
        });
        when(tasks.save(any(Task.class))).thenAnswer(invocation -> {
            Task task = invocation.getArgument(0);
            taskRows.put(task.getId(), task);
            return task;
        });
        new DevDemoDataSeeder(users, reports, tasks,
                Clock.fixed(Instant.parse("2026-08-05T01:32:13Z"), ZoneOffset.UTC))
                .seedDemoData();
        assertThat(userRows).hasSize(9);
        assertThat(reportRows).hasSize(106);
        assertThat(taskRows).hasSize(68);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("users", userRows.values().stream().map(user -> Map.of(
                "email", user.getEmail(), "full_name", user.getFullName(), "role", user.getRole().name()
        )).toList());
        manifest.put("reports", reportRows.values().stream().map(report -> {
            Map<String, Object> row = descriptor(report.getId(), report.getTitle(), report.getDescription(),
                    report.getCategory().name(), report.getLatitude(), report.getLongitude(), report.getAddressText());
            row.put("creator_email", report.getCreatedBy().getEmail());
            row.put("status", report.getStatus().name());
            row.put("upvote_count", report.getUpvoteCount());
            row.put("is_anonymous", report.isAnonymous());
            row.put("before_photo_url", report.getBeforePhotoUrl());
            row.put("after_photo_url", report.getAfterPhotoUrl());
            row.put("linked_task_seed_id", report.getLinkedTaskId());
            return row;
        }).toList());
        manifest.put("tasks", taskRows.values().stream().map(task -> {
            Map<String, Object> row = descriptor(task.getId(), task.getTitle(), task.getDescription(),
                    task.getCategory().name(), task.getLatitude(), task.getLongitude(), task.getAddressText());
            row.put("creator_email", task.getCreatedByOverseer().getEmail());
            row.put("staff_email", task.getAssignedStaff() == null ? null : task.getAssignedStaff().getEmail());
            row.put("status", task.getStatus().name());
            row.put("staff_note", task.getStaffNote());
            row.put("denial_reason", task.getDenialReason());
            row.put("started_after_seconds", offset(task.getCreatedAt(), task.getStartedAt()));
            row.put("submitted_after_seconds", offset(task.getCreatedAt(), task.getSubmittedAt()));
            row.put("reviewed_after_seconds", offset(task.getCreatedAt(), task.getReviewedAt()));
            row.put("closed_after_seconds", offset(task.getCreatedAt(), task.getClosedAt()));
            return row;
        }).toList());
        Path output = Path.of("target", "seed-cleanup", "seed-manifest.json");
        Files.createDirectories(output.getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(), manifest);
    }

    private Map<String, Object> descriptor(UUID id, String title, String description,
                                           String category, double latitude, double longitude, String address) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("seed_id", id);
        row.put("title", title);
        row.put("description", description);
        row.put("category", category);
        row.put("latitude", latitude);
        row.put("longitude", longitude);
        row.put("address_text", address);
        return row;
    }

    private Long offset(Instant created, Instant event) {
        return event == null ? null : java.time.Duration.between(created, event).getSeconds();
    }
}
