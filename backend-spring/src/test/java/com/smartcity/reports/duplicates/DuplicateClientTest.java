package com.smartcity.reports.duplicates;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.api.CreateReportRequest;
import com.smartcity.reports.report.application.PublicReportService.Candidate;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class DuplicateClientTest {
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    @Test void rejectsIdsOutsideServerCandidatesAndDoesNotSendPersonalData() throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var received=new java.util.concurrent.atomic.AtomicReference<String>();
        server.createContext("/ai/duplicates",x->{
            received.set(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            byte[] bytes=("{\"status\":\"MATCHES\",\"model\":\"test\",\"matches\":[{\"id\":\""+UUID.randomUUID()+"\",\"reason\":\"same\"}]}").getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200,bytes.length);x.getResponseBody().write(bytes);x.close();
        });server.start();
        try {
            var config=new DuplicateProperties(true,200,20,3,Duration.ofSeconds(2),Duration.ofMinutes(15),"http://127.0.0.1:"+server.getAddress().getPort(),"");
            var client=new DuplicateClient(config,json);
            var draft=new CreateReportRequest("Nắp hố ga","Nắp bị vỡ",IssueCategory.DRAINAGE,16.0,108.0,"Street","/uploads/report-before/private.jpg",true);
            var candidates=List.of(new Candidate(UUID.randomUUID(),"Nắp ga","Vỡ", "DRAINAGE","IN_PROGRESS",12,Instant.parse("2020-01-01T00:00:00Z")));
            assertThatThrownBy(()->client.compare(draft,candidates)).hasMessageContaining("Invalid candidate");
            assertThat(received.get()).doesNotContain("private.jpg","anonymous","creator","userId","checkId","requestKey");
        } finally {server.stop(0);}
    }
    @Test void validatesConfigurationAndCanonicalDraftIgnoresTransportIds() {
        assertThatThrownBy(()->new DuplicateProperties(true,200,20,3,Duration.ofSeconds(11),Duration.ofMinutes(15),"http://localhost","")).isInstanceOf(IllegalArgumentException.class);
        var service=new DuplicateService(null,json,null,null,null,nullManager(),null);
        var draft=new CreateReportRequest("Title","Description",IssueCategory.GARBAGE,16.0,108.0,null,"/uploads/report-before/a.jpg",false);
        var retry=new CreateReportRequest(draft.title(),draft.description(),draft.category(),draft.latitude(),draft.longitude(),draft.addressText(),draft.beforePhotoUrl(),false,UUID.randomUUID(),UUID.randomUUID());
        assertThat(service.draftJson(draft)).isEqualTo(service.draftJson(retry));
    }
    private org.springframework.transaction.PlatformTransactionManager nullManager(){return org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class);}
}
