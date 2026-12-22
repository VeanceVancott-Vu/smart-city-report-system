package com.smartcity.reports.task.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.files.application.FileDownload;
import com.smartcity.reports.files.application.FileStorageService;
import com.smartcity.reports.task.review.PhotoAssessment;
import com.smartcity.reports.task.review.PhotoReviewClient;
import com.smartcity.reports.task.review.TaskSubmissionStore;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PhotoReviewClientTest {
    @Test
    void sendsStoredImageBytesAndReadsStructuredAssessment() throws Exception {
        var storage = mock(FileStorageService.class);
        var before = "/uploads/report-before/example.jpg";
        var after = "/uploads/report-after/example.jpg";
        when(storage.load(before)).thenReturn(download(new byte[]{1, 2, 3}));
        when(storage.load(after)).thenReturn(download(new byte[]{4, 5, 6}));
        var request = new AtomicReference<String>();
        var key = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ai/verify-before-after", exchange -> {
            key.set(exchange.getRequestHeaders().getFirst("X-Internal-Api-Key"));
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = """
                    {"model":"test-provider",
                     "location":{"outcome":"PASS","reason":"Same landmark"},
                     "resolution":{"outcome":"FAIL","reason":"Waste remains"},
                     "quality":{"outcome":"PASS","reason":"Clear photos"}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            var client = new PhotoReviewClient(storage, "http://127.0.0.1:" + server.getAddress().getPort(), "test-key");
            var job = new TaskSubmissionStore.Job(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                    1, "GARBAGE", "Remove waste", before, after);
            PhotoAssessment result = client.assess(job);
            var payload = new ObjectMapper().readTree(request.get());
            assertThat(key.get()).isEqualTo("test-key");
            assertThat(payload.get("beforeImage").asText()).isEqualTo("AQID");
            assertThat(payload.get("afterImage").asText()).isEqualTo("BAUG");
            assertThat(payload.get("category").asText()).isEqualTo("GARBAGE");
            assertThat(result.reviewPriority()).isEqualTo("HIGH");
        } finally {
            server.stop(0);
        }
    }

    private FileDownload download(byte[] content) {
        return new FileDownload(new ByteArrayResource(content), MediaType.IMAGE_JPEG, content.length);
    }
}
