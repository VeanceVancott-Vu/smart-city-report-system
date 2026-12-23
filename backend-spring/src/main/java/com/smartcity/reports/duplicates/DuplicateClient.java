package com.smartcity.reports.duplicates;

import com.smartcity.reports.report.api.CreateReportRequest;
import com.smartcity.reports.report.application.PublicReportService.Candidate;
import org.springframework.stereotype.Component;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.*;
import java.util.*;

@Component
public class DuplicateClient {
    private final DuplicateProperties config;
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(2)).version(HttpClient.Version.HTTP_1_1).build();
    public DuplicateClient(DuplicateProperties config,ObjectMapper json){this.config=config;this.json=json;}
    public JsonNode compare(CreateReportRequest draft,List<Candidate> candidates) throws Exception {
        var body=Map.of("draft",Map.of("title",draft.title(),"description",draft.description(),"category",draft.category().name()),"candidates",candidates);
        var request=HttpRequest.newBuilder(URI.create(config.baseUrl()+"/ai/duplicates"))
            .timeout(config.deadline()).header("Content-Type","application/json").header("X-Internal-Api-Key",config.internalApiKey())
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        var response=http.send(request,HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()!=200 || response.body().length()>65536)throw new IllegalArgumentException("Invalid duplicate service response");
        JsonNode result=json.readTree(response.body());
        if(!Set.of("MATCHES","NO_MATCH","INSUFFICIENT_EVIDENCE").contains(result.path("status").asText())
            || !result.path("matches").isArray() || result.path("model").asText().isBlank())throw new IllegalArgumentException("Invalid duplicate result");
        Set<String> allowed=new HashSet<>();candidates.forEach(c->allowed.add(c.id().toString()));
        Set<String> seen=new HashSet<>();
        for(var match:result.path("matches"))if(!allowed.contains(match.path("id").asText()) || !seen.add(match.path("id").asText())
            || match.path("reason").asText().isBlank() || match.path("reason").asText().length()>1000)throw new IllegalArgumentException("Invalid candidate ID or reason");
        if(result.path("status").asText().equals("MATCHES") == result.path("matches").isEmpty())throw new IllegalArgumentException("Inconsistent duplicate result");
        return result;
    }
}
