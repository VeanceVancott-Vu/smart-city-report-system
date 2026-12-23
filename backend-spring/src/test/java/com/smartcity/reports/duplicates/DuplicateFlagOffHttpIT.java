package com.smartcity.reports.duplicates;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import com.smartcity.reports.user.persistence.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties={"spring.config.location=classpath:/application-duplicate-system.yml","app.duplicates.enabled=false"})
class DuplicateFlagOffHttpIT {
    @DynamicPropertySource static void config(DynamicPropertyRegistry r)throws Exception{DuplicateHttpSystemIT.configure(r);}
    @Autowired TestRestTemplate http; @Autowired JdbcTemplate jdbc; @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords; @Autowired DuplicateService duplicates;
    @LocalServerPort int port;
    @AfterAll static void stop(){DuplicateHttpSystemIT.stop();}
    @Test void existingCreateAndPhotoRightsWorkWithDuplicateFlagOff(TestInfo info)throws Exception{
        var h=new DuplicateHttpSystemIT();h.http=http;h.jdbc=jdbc;h.users=users;h.passwords=passwords;h.port=port;h.duplicates=duplicates;h.begin(info);
        try{
            assertThat(h.call("GET","/api/reports/duplicate-capabilities",null,null,401).path("status").asInt()).isEqualTo(401);
            var f=h.fixture();assertThat(h.call("GET","/api/reports/duplicate-capabilities",f.b(),null,200).path("enabled").asBoolean()).isFalse();
            long sessions=jdbc.queryForObject("SELECT COUNT(*) FROM duplicate_checks WHERE user_id=?",Long.class,UUID.fromString(f.b().id()));
            String photo=h.upload(f.b(),null,130);var draft=h.draft(f.ns()+" without AI",photo,true,h.latitude,h.longitude);draft.put("requestKey",UUID.randomUUID().toString());
            String r=h.call("POST","/api/reports",f.b(),draft,201).path("id").asText();
            assertThat(h.call("POST","/api/reports",f.b(),draft,201).path("id").asText()).isEqualTo(r);
            h.call("POST","/api/reports",f.other(),draft,403);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM duplicate_checks WHERE user_id=?",Long.class,UUID.fromString(f.b().id()))).isEqualTo(sessions);
            assertThat(h.publicReport(r,f.b()).path("isMine").asBoolean()).isTrue();
            h.facts.put("flag",false);h.facts.put("R102",r);h.finish("PASS",null);
        }catch(Throwable e){h.finish("FAIL",e);throw e;}
    }
}
