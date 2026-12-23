package com.smartcity.reports.duplicates;

import com.smartcity.reports.report.api.CreateReportRequest;
import com.smartcity.reports.report.application.PublicReportService;
import com.smartcity.reports.user.domain.User;
import jakarta.validation.Valid;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/reports")
@EnableConfigurationProperties(DuplicateProperties.class)
public class DuplicateController {
    private final DuplicateService service;private final PublicReportService reports;
    public DuplicateController(DuplicateService service,PublicReportService reports){this.service=service;this.reports=reports;}
    @GetMapping("/duplicate-capabilities")
    public Map<String,Object> capabilities(){return Map.of("enabled",service.enabled());}
    public record CheckRequest(@Valid CreateReportRequest draft,long draftRevision){}
    @PostMapping("/duplicate-checks")
    public org.springframework.web.context.request.async.WebAsyncTask<Map<String,Object>> check(@Valid @RequestBody CheckRequest request,@AuthenticationPrincipal User user){
        if(request.draft()==null)throw new IllegalArgumentException("Draft required");
        var task = new org.springframework.web.context.request.async.WebAsyncTask<Map<String,Object>>(service.deadlineMillis(),
            () -> service.check(request.draft(),request.draftRevision(),user));
        task.onTimeout(() -> Map.of("status","UNAVAILABLE","suggestions",List.of()));
        return task;
    }
    @GetMapping("/public/{id}")
    public Map<String,Object> get(@PathVariable UUID id,@AuthenticationPrincipal User user){return reports.get(id,user);}
    @GetMapping("/confirmed")
    public List<Map<String,Object>> confirmed(@AuthenticationPrincipal User user,@RequestParam(defaultValue="0") int page){return reports.confirmed(user,page);}
    @GetMapping("/duplicate-relations")
    public List<Map<String,Object>> relations(@AuthenticationPrincipal User user,@RequestParam(defaultValue="0") int page){return service.relations(user,page);}
    public record RelationRequest(UUID reportId, UUID candidateId) {}
    @PostMapping("/duplicate-relations")
    public Map<String,Object> relation(@RequestBody RelationRequest request,@AuthenticationPrincipal User user){
        return service.detail(service.recordRelation(request.reportId(),request.candidateId(),user),user);
    }
    @GetMapping("/duplicate-relations/{id}")
    public Map<String,Object> detail(@PathVariable UUID id,@AuthenticationPrincipal User user){return service.detail(id,user);}
    public record Decision(Long expectedRevision,String decision,String reason){}
    @PostMapping("/duplicate-relations/{id}/decisions")
    public Map<String,Object> decide(@PathVariable UUID id,@RequestBody Decision body,@AuthenticationPrincipal User user){
        if(body.expectedRevision()==null)throw new com.smartcity.reports.common.WorkflowConflictException("Decision revision required. Reload comparison.");
        service.decide(id,body.expectedRevision(),body.decision(),body.reason(),user);return service.detail(id,user);
    }
}
