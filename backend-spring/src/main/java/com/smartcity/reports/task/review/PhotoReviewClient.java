package com.smartcity.reports.task.review;

import com.smartcity.reports.files.application.FileStorageService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;

@Component
public class PhotoReviewClient {
    private final FileStorageService storage;
    private final RestClient client;

    public PhotoReviewClient(FileStorageService storage,
                             @Value("${app.photo-review.base-url:http://127.0.0.1:8000}") String baseUrl,
                             @Value("${app.photo-review.internal-api-key:}") String key) {
        this.storage = storage;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(90));
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
                .defaultHeader("X-Internal-Api-Key", key).build();
    }

    private record Request(String category, String description, String beforeImage, String afterImage) {}

    public PhotoAssessment assess(TaskSubmissionStore.Job job) throws IOException {
        if (job.beforeUrl() == null || job.beforeUrl().isBlank()) {
            var unknown = new PhotoAssessment.Criterion(PhotoAssessment.Outcome.INSUFFICIENT_EVIDENCE,
                    "Thiếu ảnh trước để đối chiếu.");
            return new PhotoAssessment("missing-evidence", unknown, unknown, unknown);
        }
        Request request = new Request(job.category(), job.description(), image(job.beforeUrl()), image(job.afterUrl()));
        PhotoAssessment result = client.post().uri("/ai/verify-before-after").body(request)
                .retrieve().body(PhotoAssessment.class);
        if (result == null) throw new IllegalStateException("Empty AI response");
        return result;
    }

    private String image(String url) throws IOException {
        return Base64.getEncoder().encodeToString(storage.load(url).resource().getContentAsByteArray());
    }
}
