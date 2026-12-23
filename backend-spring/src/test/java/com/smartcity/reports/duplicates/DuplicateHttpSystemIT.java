package com.smartcity.reports.duplicates;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcity.reports.user.domain.*;
import com.smartcity.reports.user.persistence.UserRepository;
import com.smartcity.reports.files.application.DraftFileCleanup;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.assertj.core.api.Assertions.*;

/** Actual HTTP/JWT/Spring/FastAPI/files/PostGIS; only the external model is fake.
 * Never runs against a database without the explicit container test marker.
 */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties="spring.config.location=classpath:/application-duplicate-system.yml")
@org.springframework.context.annotation.Import(DuplicateHttpSystemIT.DispatchObservation.class)
class DuplicateHttpSystemIT {
    static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules();
    static final Path REPO=repo();
    static final String MARKER="codex-duplicate-validation-20261222";
    static final Path EVIDENCE=REPO.resolve(System.getProperty("duplicate.evidence-dir","docs/testing/artifacts/duplicate-system"));
    static final String INTERNAL=UUID.randomUUID().toString();
    static final String TEST_SIGNING_KEY=UUID.randomUUID().toString()+UUID.randomUUID();
    static final int FASTAPI=freePort(), PROVIDER=freePort();
    static final Path UPLOADS=REPO.resolve("backend-spring/target/duplicate-http-files/"+UUID.randomUUID());
    static Process python;
    @LocalServerPort int port;
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired DraftFileCleanup cleanup;
    @Autowired DuplicateService duplicates;
    @Autowired org.springframework.transaction.PlatformTransactionManager manager;
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired jakarta.servlet.ServletContext servletContext;
    boolean serviceContinuation;
    static final List<Map<String,Object>> DISPATCHES=new CopyOnWriteArrayList<>();
    static final Map<String,Thread> CALLABLE_THREADS=new ConcurrentHashMap<>();
    static Map<String,Object> contextSnapshot(String stage,jakarta.servlet.http.HttpServletRequest request){
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        String subject=auth!=null && auth.getPrincipal() instanceof User user?user.getId().toString():"NONE";
        return Map.of("stage",stage,"dispatch",request.getDispatcherType().name(),"authenticated",auth!=null&&auth.isAuthenticated(),"subject",subject,
            "traceId",Objects.toString(request.getAttribute("testTraceRequestId"),"NONE"),"hasSession",request.getSession(false)!=null);
    }
    @org.springframework.boot.test.context.TestConfiguration
    static class DispatchObservation {
        @org.springframework.context.annotation.Bean
        static org.springframework.beans.factory.config.BeanPostProcessor observeSecurityChain(){
            return new org.springframework.beans.factory.config.BeanPostProcessor(){
                @Override public Object postProcessAfterInitialization(Object bean,String name){
                    if(!(bean instanceof org.springframework.security.web.DefaultSecurityFilterChain chain))return bean;
                    var filters=new ArrayList<jakarta.servlet.Filter>();
                    for(var filter:chain.getFilters()){
                        if(filter instanceof org.springframework.security.web.access.intercept.AuthorizationFilter)filters.add(probe("BEFORE_AUTHORIZATION"));
                        filters.add(filter);
                        if(filter instanceof org.springframework.security.web.context.SecurityContextHolderFilter)filters.add(probe("CONTEXT_LOADED"));
                        if(filter instanceof com.smartcity.reports.security.JwtAuthenticationFilter)filters.add(probe("AFTER_JWT"));
                    }
                    return new org.springframework.security.web.DefaultSecurityFilterChain(chain.getRequestMatcher(),filters);
                }
                jakarta.servlet.Filter probe(String stage){return (request,response,chain)->{
                    var r=(jakarta.servlet.http.HttpServletRequest)request;
                    if(r.getRequestURI().endsWith("/duplicate-checks"))DISPATCHES.add(contextSnapshot(stage,r));
                    chain.doFilter(request,response);
                };}
            };
        }
        @org.springframework.context.annotation.Bean
        org.springframework.web.servlet.config.annotation.WebMvcConfigurer observeCallable(){
            return new org.springframework.web.servlet.config.annotation.WebMvcConfigurer(){
                @Override public void addInterceptors(org.springframework.web.servlet.config.annotation.InterceptorRegistry registry){
                    registry.addInterceptor(new org.springframework.web.servlet.HandlerInterceptor(){
                        @Override public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response,Object handler){
                            if(request.getDispatcherType()==jakarta.servlet.DispatcherType.REQUEST && request.getRequestURI().endsWith("/duplicate-checks"))
                                org.springframework.web.context.request.async.WebAsyncUtils.getAsyncManager(request).registerCallableInterceptor("context-observation",new org.springframework.web.context.request.async.CallableProcessingInterceptor(){
                                    @Override public <T> void preProcess(org.springframework.web.context.request.NativeWebRequest r,Callable<T> task){
                                        CALLABLE_THREADS.put(request.getAttribute("testTraceRequestId").toString(),Thread.currentThread());
                                        DISPATCHES.add(contextSnapshot("CALLABLE_WORKER",request));
                                    }
                                    @Override public <T> void postProcess(org.springframework.web.context.request.NativeWebRequest r,Callable<T> task,Object result){DISPATCHES.add(contextSnapshot("CALLABLE_COMPLETE",request));}
                                });
                            return true;
                        }
                    });
                }
            };
        }
        @org.springframework.context.annotation.Bean
        org.springframework.boot.web.servlet.FilterRegistrationBean<jakarta.servlet.Filter> observeDispatch(){
            var registration=new org.springframework.boot.web.servlet.FilterRegistrationBean<jakarta.servlet.Filter>();
            registration.setFilter((request,response,chain)->{
                var req=(jakarta.servlet.http.HttpServletRequest)request;
                if(!req.getRequestURI().endsWith("/duplicate-checks")){chain.doFilter(request,response);return;}
                if(req.getAttribute("testTraceRequestId")==null)req.setAttribute("testTraceRequestId",UUID.randomUUID().toString());
                ((jakarta.servlet.http.HttpServletResponse)response).setHeader("X-Test-Request-Id",req.getAttribute("testTraceRequestId").toString());
                try{chain.doFilter(request,response);}finally{DISPATCHES.add(Map.of("stage","CONTAINER_AFTER","context",contextSnapshot("CONTAINER_AFTER",req),"dispatch",req.getDispatcherType().name(),
                    "status",((jakarta.servlet.http.HttpServletResponse)response).getStatus(),"hasBearer",req.getHeader("Authorization")!=null));}
            });
            registration.setOrder(org.springframework.core.Ordered.HIGHEST_PRECEDENCE);registration.setAsyncSupported(true);
            registration.setDispatcherTypes(jakarta.servlet.DispatcherType.REQUEST,jakarta.servlet.DispatcherType.ASYNC,jakarta.servlet.DispatcherType.ERROR);
            return registration;
        }
    }
    final List<Map<String,Object>> events=new CopyOnWriteArrayList<>();
    final Map<String,Object> facts=new LinkedHashMap<>();
    String scenario;
    double latitude,longitude;

    @RegisterExtension final TestWatcher evidence=new TestWatcher(){
        @Override public void testSuccessful(ExtensionContext c){finish("PASS",null);}
        @Override public void testFailed(ExtensionContext c,Throwable e){finish("FAIL",e);}
    };
    @BeforeEach void begin(TestInfo info){
        http.getRestTemplate().setRequestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory(
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build()));
        scenario=info.getTestMethod().orElseThrow().getName();events.clear();facts.clear();DISPATCHES.clear();CALLABLE_THREADS.clear();serviceContinuation=false;
        if(context!=null){
            var proxy=context.getBean("springSecurityFilterChain",org.springframework.security.web.FilterChainProxy.class);
            var chain=proxy.getFilters("/api/reports/duplicate-checks");
            facts.put("versions",Map.of("boot",org.springframework.boot.SpringBootVersion.getVersion(),"framework",org.springframework.core.SpringVersion.getVersion(),"security",org.springframework.security.core.SpringSecurityCoreVersion.getVersion()));
            facts.put("securityFilters",chain.stream().map(f->f.getClass().getName()).toList());
            chain.stream().filter(f->f instanceof org.springframework.security.web.context.SecurityContextHolderFilter).findFirst().ifPresent(f->{
                Object repository=org.springframework.test.util.ReflectionTestUtils.getField(f,"securityContextRepository");
                facts.put("securityContextRepository",repository==null?"NONE":repository.getClass().getName());
            });
            facts.put("servletFilters",servletContext.getFilterRegistrations().entrySet().stream().map(e->Map.of("name",e.getKey(),"class",e.getValue().getClassName(),"urlPatterns",e.getValue().getUrlPatternMappings())).toList());
            if(context instanceof org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext web && web.getWebServer() instanceof org.springframework.boot.web.embedded.tomcat.TomcatWebServer tomcat){
                var mappings=new ArrayList<Map<String,Object>>();
                for(var child:tomcat.getTomcat().getHost().findChildren())if(child instanceof org.apache.catalina.core.StandardContext container)
                    for(var mapping:container.findFilterMaps())mappings.add(Map.of("filter",mapping.getFilterName(),"dispatchers",mapping.getDispatcherNames(),"urlPatterns",mapping.getURLPatterns()));
                facts.put("servletFilterMappings",mappings);
            }
        }
    }
    void finish(String status,Throwable error){try{
        Files.createDirectories(EVIDENCE);
        Map<String,Object> report=new LinkedHashMap<>();report.put("scenario",scenario);report.put("status",status);
        report.put("securityContextTrace",List.copyOf(DISPATCHES));
        report.put("facts",facts);report.put("events",events);
        if(error!=null)report.put("failure",error.getClass().getName()+": "+error.getMessage());
        JSON.writerWithDefaultPrettyPrinter().writeValue(EVIDENCE.resolve(scenario+".json").toFile(),report);
    }catch(IOException e){throw new UncheckedIOException(e);}}

    @DynamicPropertySource static void configure(DynamicPropertyRegistry r)throws Exception{
        String url=System.getenv("DUPLICATE_TEST_DB_URL");
        if(url==null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:55439/smart_city_duplicate_system_test"))
            throw new IllegalStateException("BLOCKED: dedicated container test URL required");
        try(var c=DriverManager.getConnection(url,"duplicate_test","");var s=c.createStatement();
            var rows=s.executeQuery("SELECT current_database(),run_id FROM test_guard.environment")){
            if(!rows.next() || !rows.getString(1).equals("smart_city_duplicate_system_test") || !rows.getString(2).equals(MARKER))
                throw new IllegalStateException("Refusing to migrate an unmarked database");
        }
        Files.createDirectories(EVIDENCE);
        var pb=new ProcessBuilder(REPO.resolve("ai-service-fastapi/.venv/Scripts/python.exe").toString(),"-B",
            "tests/support/duplicate_system_server.py","--fastapi-port",""+FASTAPI,"--provider-port",""+PROVIDER);
        pb.directory(REPO.resolve("ai-service-fastapi").toFile());
        pb.environment().put("PYTHONPATH",REPO.resolve("ai-service-fastapi").toString());
        pb.environment().put("AI_INTERNAL_API_KEY",INTERNAL);
        pb.redirectErrorStream(true).redirectOutput(REPO.resolve("backend-spring/target/duplicate-fastapi.log").toFile());
        python=pb.start();
        await(()->{try{return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(ai()+"/health")).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode()==200;}catch(Exception e){return false;}},30,"FastAPI startup");
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->"duplicate_test");r.add("spring.datasource.password",()->"");
        r.add("jwt.secret",()->TEST_SIGNING_KEY);
        r.add("app.files.upload-dir",()->UPLOADS.toString());
        for(String group:List.of("duplicates","image-quality","priority-ai","photo-review")){
            r.add("app."+group+".base-url",()->ai());
            r.add("app."+group+".internal-api-key",()->INTERNAL);
        }
    }
    @AfterAll static void stop(){if(python!=null){python.destroy();try{if(!python.waitFor(5,TimeUnit.SECONDS))python.destroyForcibly();}catch(InterruptedException e){Thread.currentThread().interrupt();}}}
    static Path repo(){Path p=Path.of("").toAbsolutePath().normalize();return Files.isDirectory(p.resolve("backend-spring"))?p:p.getParent();}
    static int freePort(){try(var s=new java.net.ServerSocket(0)){return s.getLocalPort();}catch(IOException e){throw new UncheckedIOException(e);}}
    static String ai(){return "http://127.0.0.1:"+FASTAPI;}
    static void await(BooleanSupplier condition,int seconds,String what){long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);do{
        if(condition.getAsBoolean())return;try{Thread.sleep(50);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new RuntimeException(e);}
    }while(System.nanoTime()<end);fail("Timed out: "+what);}
    record Actor(String id,String token){}
    record Fixture(String ns,Actor a,Actor b,Actor overseer,Actor minh,Actor hung,Actor other,String r101,String t01,JsonNode started){}
    JsonNode call(String method,String path,Actor actor,Object body,int... expected){
        HttpHeaders headers=new HttpHeaders();headers.setContentType(MediaType.APPLICATION_JSON);
        if(actor!=null)headers.setBearerAuth(actor.token());
        var response=http.exchange("http://127.0.0.1:"+port+path,HttpMethod.valueOf(method),new HttpEntity<>(body,headers),String.class);
        JsonNode data;
        try{data=response.getBody()==null?JSON.nullNode():JSON.readTree(response.getBody());}catch(IOException e){data=JSON.getNodeFactory().textNode(response.getBody());}
        events.add(Map.of("method",method,"path",path,"actor",actor==null?"GUEST":actor.id(),"request",redact(JSON.valueToTree(body)),"status",response.getStatusCode().value(),"response",redact(data),
            "traceId",Objects.toString(response.getHeaders().getFirst("X-Test-Request-Id"),"NONE")));
        assertThat(response.getStatusCode().value()).as(method+" "+path+" "+redact(data)).isIn(Arrays.stream(expected).boxed().toList());return data;
    }
    static JsonNode redact(JsonNode n){if(n==null)return JSON.nullNode();if(n.isObject()){
        ObjectNode out=JSON.createObjectNode();n.fields().forEachRemaining(e->{String k=e.getKey().toLowerCase(Locale.ROOT);if(!k.contains("token")&&!k.contains("password")&&!k.contains("secret")&&!k.contains("api_key"))out.set(e.getKey(),redact(e.getValue()));});return out;
    }if(n.isArray()){var a=JSON.createArrayNode();n.forEach(v->a.add(redact(v)));return a;}return n;}
    Actor login(String email,String password){JsonNode r=call("POST","/api/auth/login",null,Map.of("email",email,"password",password),200);return new Actor(r.path("user").path("id").asText(),r.path("token").asText());}
    Actor citizen(String ns,String name,String password){JsonNode r=call("POST","/api/auth/register",null,Map.of("fullName",name,"email",ns+name+"@fixture.invalid","password",password),201);return new Actor(r.path("user").path("id").asText(),r.path("token").asText());}
    Actor staff(String ns,String name,String password,Actor overseer){call("POST","/api/users",overseer,Map.of("fullName",name,"email",ns+name+"@fixture.invalid","password",password,"role","STAFF"),201);return login(ns+name+"@fixture.invalid",password);}
    Fixture fixture()throws Exception{
        jdbc.execute("CREATE SEQUENCE IF NOT EXISTS test_guard.fixture_coordinates");
        latitude=16.0+jdbc.queryForObject("SELECT nextval('test_guard.fixture_coordinates')",Long.class)*0.01;
        longitude=108.2022;
        String ns=UUID.randomUUID().toString().substring(0,8),password=UUID.randomUUID().toString();
        var u=users.saveAndFlush(new User(ns+"overseer@fixture.invalid","Overseer "+ns,passwords.encode(password),UserRole.OVERSEER));
        var o=login(u.getEmail(),password);var a=citizen(ns,"CitizenA",password);var b=citizen(ns,"CitizenB",password);
        var other=citizen(ns,"Other",password);var minh=staff(ns,"Minh",password,o);var hung=staff(ns,"Hung",password,o);
        var first=draft(ns+" R101",upload(a,null,11),true,latitude,longitude);
        String r101=call("POST","/api/reports",a,first,201).path("id").asText();
        String t01=createTask(o,minh,List.of(r101),ns+" T01");JsonNode started=call("PATCH","/api/tasks/"+t01+"/start",minh,Map.of(),200);
        assertThat(started.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(publicReport(r101,b).path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(votes(r101)).isZero();provider("MATCHES","PASS",r101);
        facts.put("aliases",Map.of("R101",r101,"T01",t01,"CitizenA",a.id(),"CitizenB",b.id(),"Overseer",o.id(),"Minh",minh.id(),"Hung",hung.id()));
        return new Fixture(ns,a,b,o,minh,hung,other,r101,t01,started);
    }
    static byte[] image(int seed)throws Exception{var im=new BufferedImage(800,600,BufferedImage.TYPE_INT_RGB);var random=new Random(seed);
        for(int y=0;y<600;y++)for(int x=0;x<800;x++)im.setRGB(x,y,((30+random.nextInt(190))<<16)|((30+random.nextInt(190))<<8)|(30+random.nextInt(190)));
        var bytes=new ByteArrayOutputStream();ImageIO.write(im,"jpg",bytes);return bytes.toByteArray();}
    String upload(Actor actor,String report,int seed)throws Exception{
        var body=new LinkedMultiValueMap<String,Object>();body.add("file",new ByteArrayResource(image(seed)){@Override public String getFilename(){return "fixture-"+seed+".jpg";}});
        HttpHeaders h=new HttpHeaders();h.setBearerAuth(actor.token());h.setContentType(MediaType.MULTIPART_FORM_DATA);
        String path=report==null?"/api/files/report-before":"/api/reports/"+report+"/after-photo/upload";
        var response=http.exchange("http://127.0.0.1:"+port+path,HttpMethod.POST,new HttpEntity<>(body,h),String.class);
        JsonNode data=JSON.readTree(response.getBody());events.add(Map.of("method","POST multipart","path",path,"actor",actor.id(),"status",response.getStatusCode().value(),"response",redact(data)));
        assertThat(response.getStatusCode().value()).as("real upload + normalization "+data).isEqualTo(200);
        return data.path(report==null?"fileUrl":"afterPhotoUrl").asText();
    }
    Map<String,Object> draft(String title,String photo,boolean anonymous,double lat,double lng){var m=new LinkedHashMap<String,Object>();
        m.put("title",title);m.put("description","Mặt đường có hố sâu, gây nguy hiểm cho xe máy");m.put("category","ROAD_DAMAGE");
        m.put("latitude",lat);m.put("longitude",lng);m.put("addressText","20 Nguyễn Huệ");m.put("beforePhotoUrl",photo);m.put("anonymous",anonymous);return m;}
    String createTask(Actor o,Actor staff,List<String> reports,String title){return call("POST","/api/tasks",o,Map.of("title",title,"description","Repair potholes","category","ROAD_DAMAGE","latitude",latitude,"longitude",longitude,"priorityScore",7,"assignedStaffId",staff.id(),"reportIds",reports),201).path("id").asText();}
    JsonNode task(Fixture f){return call("GET","/api/tasks/"+f.t01,f.minh,null,200);}
    JsonNode publicReport(String report,Actor actor){return call("GET","/api/reports/public/"+report,actor,null,200);}
    void provider(String duplicate,String vision,String target)throws Exception{
        var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+PROVIDER+"/control")).POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("duplicate",duplicate,"vision",vision,"target",target)))).header("Content-Type","application/json").build();
        assertThat(HttpClient.newHttpClient().send(req,HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
    }
    JsonNode check(Fixture f,Map<String,Object> draft){
        if(serviceContinuation){
            var request=JSON.convertValue(draft,com.smartcity.reports.report.api.CreateReportRequest.class);
            var result=JSON.valueToTree(duplicates.check(request,1,users.findById(UUID.fromString(f.b.id())).orElseThrow()));
            events.add(Map.of("boundary","REAL DuplicateService.check; controller skipped due to separately failing HTTP test","response",redact(result)));
            return result;
        }
        try{return call("POST","/api/reports/duplicate-checks",f.b,Map.of("draft",draft,"draftRevision",1),200);}
        catch(AssertionError error){
            facts.put("dispatches",List.copyOf(DISPATCHES));
            facts.put("serverChecksAtFailure",jdbc.queryForList("SELECT id,user_id,status,draft_revision,result::text AS result FROM duplicate_checks WHERE user_id=?",UUID.fromString(f.b.id())));
            call("GET","/api/reports/confirmed",f.b,null,200);
            throw error;
        }
    }
    long votes(String report){return jdbc.queryForObject("SELECT COUNT(*) FROM report_upvotes WHERE report_id=?",Long.class,UUID.fromString(report));}
    Map<String,Object> counts(Fixture f){return Map.of("reports",jdbc.queryForObject("SELECT COUNT(*) FROM reports WHERE created_by_user_id IN (?,?)",Long.class,UUID.fromString(f.a.id()),UUID.fromString(f.b.id())),"tasks",jdbc.queryForObject("SELECT COUNT(*) FROM tasks WHERE created_by_overseer_id=?",Long.class,UUID.fromString(f.overseer.id())),"votesR101",votes(f.r101));}
    JsonNode complete(Actor staff,String task,JsonNode scope){return call("PATCH","/api/tasks/"+task+"/complete",staff,Map.of("staffNote","Fixture completed","workAttemptId",scope.path("workAttemptId").asText(),"expectedMembershipRevision",scope.path("membershipRevision").asLong()),200);}
    JsonNode assessment(String task,Actor actor){final JsonNode[] last={null};await(()->{last[0]=call("GET","/api/tasks/"+task,actor,null,200);return last[0].path("submissions").path(0).path("aiStatus").asText().equals("COMPLETED");},15,"photo assessments");return last[0];}
    void approve(String task,Actor o,JsonNode done){call("PATCH","/api/tasks/"+task+"/approve?submissionId="+done.path("submissions").path(0).path("id").asText(),o,Map.of(),200);}

    @Test void migrationAndSchemaAreReal(){
        assertThat(jdbc.queryForObject("SELECT MAX(version::int) FROM flyway_schema_history WHERE success",Integer.class)).isEqualTo(16);
        assertThat(jdbc.queryForObject("SELECT postgis_version()",String.class)).startsWith("3.4");
        assertThat(jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname='idx_reports_open_geography'",String.class)).contains("gist","geography","SUBMITTED","IN_PROGRESS");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_name='tasks' AND column_name='membership_revision'",Integer.class)).isEqualTo(1);
        facts.put("migration",jdbc.queryForList("SELECT version,description,success FROM flyway_schema_history ORDER BY installed_rank"));
    }

    long duplicateProviderCalls() throws Exception {
        var response=HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+PROVIDER+"/calls")).GET().build(),HttpResponse.BodyHandlers.ofString());
        var calls=JSON.readTree(response.body()).path("calls");
        long count=0;for(var call:calls)if(call.path("path").asText().equals("/duplicates"))count++;
        return count;
    }
    long checksFor(Actor actor){return jdbc.queryForObject("SELECT COUNT(*) FROM duplicate_checks WHERE user_id=?",Long.class,UUID.fromString(actor.id()));}
    void assertAsyncIdentity(Actor actor,String traceId){
        var trace=DISPATCHES.stream().filter(e->traceId.equals(e.get("traceId"))).toList();
        assertThat(trace).filteredOn(e->"ASYNC".equals(e.get("dispatch"))&&"BEFORE_AUTHORIZATION".equals(e.get("stage")))
            .isNotEmpty().allSatisfy(e->assertThat(e.get("subject")).isEqualTo(actor.id()));
        assertThat(trace).filteredOn(e->!"NONE".equals(e.get("subject"))).allSatisfy(e->assertThat(e.get("subject")).isEqualTo(actor.id()));
        assertThat(trace).allSatisfy(e->assertThat(e.get("hasSession")).isEqualTo(false));
    }
    String lastTrace(Actor actor){return events.stream().filter(e->e.get("path").equals("/api/reports/duplicate-checks")&&actor.id().equals(e.get("actor")))
        .reduce((a,b)->b).orElseThrow().get("traceId").toString();}

    @Test void asyncResponsesKeepContractAndExecuteOnce()throws Exception{
        var f=fixture();var draft=draft(f.ns+" async contract",upload(f.b,null,601),true,latitude,longitude);
        Set<String> ids=new HashSet<>();long before=checksFor(f.b);
        for(String mode:List.of("MATCHES","NO_MATCH","INSUFFICIENT_EVIDENCE","ERROR")){
            provider(mode,"PASS",f.r101);
            var result=check(f,draft);String expected=mode.equals("ERROR")?"UNAVAILABLE":mode;
            assertThat(result.path("status").asText()).isEqualTo(expected);
            assertThat(result.hasNonNull("checkId")).isTrue();UUID id=UUID.fromString(result.path("checkId").asText());
            assertThat(ids.add(id.toString())).isTrue();
            assertThat(result.path("draftRevision").asLong()).isEqualTo(1);
            assertThat(result.path("suggestions").isArray()).isTrue();
            assertThat(jdbc.queryForObject("SELECT user_id FROM duplicate_checks WHERE id=?",UUID.class,id)).isEqualTo(UUID.fromString(f.b.id()));
            assertThat(jdbc.queryForObject("SELECT status FROM duplicate_checks WHERE id=?",String.class,id)).isEqualTo(expected);
            assertThat(duplicateProviderCalls()).isEqualTo(1);
            assertAsyncIdentity(f.b,lastTrace(f.b));
        }
        assertThat(checksFor(f.b)-before).isEqualTo(4);
        assertThat(servletContext.getFilterRegistrations().values()).noneMatch(r->r.getClassName().equals(com.smartcity.reports.security.JwtAuthenticationFilter.class.getName()));
        var chain=context.getBean("springSecurityFilterChain",org.springframework.security.web.FilterChainProxy.class).getFilters("/api/reports/duplicate-checks");
        assertThat(chain.stream().filter(filter->filter instanceof com.smartcity.reports.security.JwtAuthenticationFilter).count()).isEqualTo(1);
        facts.put("uniqueChecks",ids);facts.put("newCheckRows",checksFor(f.b)-before);
    }

    @Test void invalidExpiredGuestRolesAndOwnershipRemainRejected()throws Exception{
        var f=fixture();var draft=draft(f.ns+" auth boundaries",upload(f.b,null,602),true,latitude,longitude);
        var body=Map.of("draft",draft,"draftRevision",1);long before=checksFor(f.b);
        call("POST","/api/reports/duplicate-checks",null,body,401);
        var user=users.findById(UUID.fromString(f.b.id())).orElseThrow();
        var wrongSigner=new com.smartcity.reports.security.JwtService(JSON,new com.smartcity.reports.security.JwtProperties(UUID.randomUUID().toString()+UUID.randomUUID(),30));
        call("POST","/api/reports/duplicate-checks",new Actor(f.b.id(),wrongSigner.generateToken(user)),body,401);
        String expired;Instant old=Instant.now().minus(Duration.ofHours(2));
        // Generate an ordinary signed fixture using the production signer and a test-only clock.
        try(var clock=org.mockito.Mockito.mockStatic(Instant.class,org.mockito.Mockito.CALLS_REAL_METHODS)){
            clock.when(Instant::now).thenReturn(old);
            expired=new com.smartcity.reports.security.JwtService(JSON,new com.smartcity.reports.security.JwtProperties(TEST_SIGNING_KEY,30)).generateToken(user);
        }
        call("POST","/api/reports/duplicate-checks",new Actor(f.b.id(),expired),body,401);
        call("POST","/api/reports/duplicate-checks",f.minh,body,403);
        call("POST","/api/reports/duplicate-checks",f.overseer,body,403);
        // This ownership exception is thrown inside the real Callable, before creating a check.
        call("POST","/api/reports/duplicate-checks",f.other,body,403);
        assertAsyncIdentity(f.other,lastTrace(f.other));
        assertThat(checksFor(f.b)).isEqualTo(before);assertThat(checksFor(f.other)).isZero();
        assertThat(duplicateProviderCalls()).isZero();
        call("GET","/api/auth/me",f.b,null,200);
    }

    @Test void concurrentCitizensKeepSeparateContextsAndChecks()throws Exception{
        var f=fixture();var a=draft(f.ns+" concurrent A",upload(f.a,null,603),true,latitude,longitude);
        var b=draft(f.ns+" concurrent B",upload(f.b,null,604),true,latitude,longitude);
        provider("MATCHES","PASS",f.r101);
        var results=race(()->call("POST","/api/reports/duplicate-checks",f.a,Map.of("draft",a,"draftRevision",11),200),
            ()->call("POST","/api/reports/duplicate-checks",f.b,Map.of("draft",b,"draftRevision",22),200));
        assertThat(results.get(0).path("checkId").asText()).isNotEqualTo(results.get(1).path("checkId").asText());
        for(int i=0;i<2;i++){
            var actor=i==0?f.a:f.b;var result=results.get(i);var expected=i==0?a:b;
            assertThat(result.path("status").asText()).isEqualTo("MATCHES");
            assertThat(result.path("draftRevision").asInt()).isEqualTo(i==0?11:22);
            var row=jdbc.queryForMap("SELECT user_id,draft::text AS draft FROM duplicate_checks WHERE id=?",UUID.fromString(result.path("checkId").asText()));
            assertThat(row.get("user_id")).isEqualTo(UUID.fromString(actor.id()));
            assertThat(JSON.readTree(row.get("draft").toString()).path("title").asText()).isEqualTo(expected.get("title"));
            assertAsyncIdentity(actor,lastTrace(actor));
        }
        assertThat(checksFor(f.a)).isEqualTo(1);assertThat(checksFor(f.b)).isEqualTo(1);assertThat(duplicateProviderCalls()).isEqualTo(2);
        facts.put("committedChecks",jdbc.queryForList("SELECT id,user_id,draft_revision,status FROM duplicate_checks WHERE user_id IN (?,?)",UUID.fromString(f.a.id()),UUID.fromString(f.b.id())));
    }

    @Test void servletTimeoutKeepsAuthenticatedUnavailableResponse()throws Exception{
        var f=fixture();var draft=draft(f.ns+" servlet timeout",upload(f.b,null,605),true,latitude,longitude);
        // A real database lock stalls the worker beyond WebAsyncTask's existing deadline.
        // No controller/service replacement and no changes to production timeout settings.
        try(var connection=jdbc.getDataSource().getConnection()){
            connection.setAutoCommit(false);
            try(var statement=connection.createStatement()){
                statement.execute("SET LOCAL lock_timeout='10s'");
                statement.execute("LOCK TABLE duplicate_checks IN SHARE MODE");
                var result=check(f,draft);
                assertThat(result.path("status").asText()).isEqualTo("UNAVAILABLE");
                assertThat(result.path("suggestions").isArray()).isTrue();
                assertThat(result.has("checkId")).isFalse();
                assertAsyncIdentity(f.b,lastTrace(f.b));
            }finally{connection.rollback();}
        }
        var worker=CALLABLE_THREADS.get(lastTrace(f.b));assertThat(worker).isNotNull();
        // MVC suppresses postProcess after timeout. Observe the actual worker stack
        // instead of touching Tomcat's already recycled request or replacing its executor.
        await(()->Arrays.stream(worker.getStackTrace()).noneMatch(frame->
            frame.getClassName().equals("org.springframework.web.context.request.async.WebAsyncManager")&&frame.getMethodName().contains("startCallableProcessing")),10,"timed-out worker termination");
        assertThat(checksFor(f.b)).isLessThanOrEqualTo(1);assertThat(duplicateProviderCalls()).isLessThanOrEqualTo(1);
        facts.put("checkRowsAfterTimeout",checksFor(f.b));facts.put("providerCallsAfterTimeout",duplicateProviderCalls());
        call("GET","/api/auth/me",f.b,null,200);
    }

    @Test void scenarioA_confirmationThroughApproval()throws Exception{
        var f=fixture();facts.put("baseline",counts(f));var draft=draft(f.ns+" draft B",upload(f.b,null,22),true,latitude,longitude);
        var checked=check(f,draft);assertThat(checked.path("status").asText()).isEqualTo("MATCHES");
        var suggested=checked.path("suggestions").path(0).path("report");assertThat(suggested.path("id").asText()).isEqualTo(f.r101);
        for(String field:List.of("creator","createdBy","assignedStaff","audit","priorityConfirmedBy","priorityOverrideReason"))assertThat(suggested.has(field)).as(field).isFalse();
        assertThat(suggested.path("afterPhotoUrl").isNull()).isTrue();
        var session=jdbc.queryForMap("SELECT user_id,draft->>'beforePhotoUrl' AS photo FROM duplicate_checks WHERE id=?",UUID.fromString(checked.path("checkId").asText()));
        assertThat(session.get("user_id").toString()).isEqualTo(f.b.id());assertThat(session.get("photo")).isEqualTo(draft.get("beforePhotoUrl"));
        long before=jdbc.queryForObject("SELECT priority_revision FROM reports WHERE id=?",Long.class,UUID.fromString(f.r101));
        call("POST","/api/reports/"+f.r101+"/upvote",f.b,Map.of(),200);
        await(()->jdbc.queryForObject("SELECT priority_calculation_status='CURRENT' AND priority_applied_revision=priority_revision FROM reports WHERE id=?",Boolean.class,UUID.fromString(f.r101)),10,"priority after vote");
        assertThat(jdbc.queryForObject("SELECT priority_revision FROM reports WHERE id=?",Long.class,UUID.fromString(f.r101))).isEqualTo(before+1);
        call("POST","/api/reports/"+f.r101+"/upvote",f.b,Map.of(),200);call("POST","/api/reports/"+f.r101+"/upvote",f.b,Map.of(),200);
        assertThat(votes(f.r101)).isEqualTo(1);assertThat(jdbc.queryForObject("SELECT priority_revision FROM reports WHERE id=?",Long.class,UUID.fromString(f.r101))).isEqualTo(before+1);
        var current=task(f);assertThat(current.path("membershipRevision")).isEqualTo(f.started.path("membershipRevision"));assertThat(current.path("workAttemptId")).isEqualTo(f.started.path("workAttemptId"));assertThat(current.path("priorityScore").asInt()).isEqualTo(7);
        assertThat(counts(f)).containsEntry("reports",1L).containsEntry("tasks",1L);
        assertThat(call("GET","/api/reports/confirmed",f.b,null,200).toString()).contains(f.r101);
        assertThat(publicReport(f.r101,f.b).path("isMine").asBoolean()).isFalse();
        call("GET","/api/tasks/"+f.t01,f.hung,null,403);call("POST","/api/reports/"+f.r101+"/upvote",f.a,Map.of(),400);call("POST","/api/reports/"+f.r101+"/upvote",null,Map.of(),401);
        String after=upload(f.minh,f.r101,33);assertThat(publicReport(f.r101,f.b).path("afterPhotoUrl").isNull()).isTrue();
        var done=complete(f.minh,f.t01,current);var analyzed=assessment(f.t01,f.minh);
        assertThat(analyzed.path("status").asText()).isEqualTo("DONE");assertThat(publicReport(f.r101,f.b).path("status").asText()).isEqualTo("IN_PROGRESS");
        approve(f.t01,f.overseer,done);var result=publicReport(f.r101,f.b);
        assertThat(result.path("status").asText()).isEqualTo("FIXED");assertThat(result.path("afterPhotoUrl").asText()).isEqualTo(after);
        assertThat(publicReport(f.r101,f.a).path("status").asText()).isEqualTo("FIXED");facts.put("final",counts(f));facts.put("task",task(f));
    }

    String createR102(Fixture f,Map<String,Object> draft){var checked=check(f,draft);
        assertThat(checked.path("status").asText()).isEqualTo("MATCHES");
        draft.put("checkId",checked.path("checkId").asText());draft.put("requestKey",UUID.randomUUID().toString());
        String id=call("POST","/api/reports",f.b,draft,201).path("id").asText();facts.put("R102",id);return id;
    }
    String relation(Fixture f,String report){return jdbc.queryForObject("SELECT id::text FROM report_relations WHERE report_id=? AND candidate_id=?",String.class,UUID.fromString(report),UUID.fromString(f.r101));}
    void decide(Fixture f,String report,String decision){String id=relation(f,report);
        var detail=call("POST","/api/reports/duplicate-relations/"+id+"/decisions",f.overseer,Map.of("expectedRevision",0,"decision",decision,"reason","Fixture comparison at distinct street numbers"),200);
        assertThat(detail.path("history").size()).isEqualTo(1);assertThat(detail.path("history").path(0).path("actorId").asText()).isEqualTo(f.overseer.id());
    }
    void assertLinks(String task,String report){
        assertThat(jdbc.queryForObject("SELECT linked_task_id::text FROM reports WHERE id=?",String.class,UUID.fromString(report))).isEqualTo(task);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task_reports WHERE task_id=? AND report_id=?",Long.class,UUID.fromString(task),UUID.fromString(report))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task_report_assignments WHERE task_id=? AND report_id=? AND ended_at IS NULL",Long.class,UUID.fromString(task),UUID.fromString(report))).isEqualTo(1);
    }
    @Test void scenarioB_sendNewThenAddToRunningTask()throws Exception{
        var f=fixture();facts.put("baseline",counts(f));var draft=draft(f.ns+" R102",upload(f.b,null,44),true,latitude,longitude);
        String r102=createR102(f,draft);assertThat(call("POST","/api/reports",f.b,draft,201).path("id").asText()).isEqualTo(r102);
        assertThat(votes(f.r101)).isZero();assertThat(counts(f)).containsEntry("reports",2L).containsEntry("tasks",1L);
        var changed=new LinkedHashMap<>(draft);changed.put("description","Different payload using the same retry key");call("POST","/api/reports",f.b,changed,409);
        decide(f,r102,"SAME_INCIDENT");assertThat(jdbc.queryForObject("SELECT linked_task_id FROM reports WHERE id=?",UUID.class,UUID.fromString(r102))).isNull();
        JsonNode added=call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",f.started.path("membershipRevision").asLong()),200);
        assertThat(added.path("membershipRevision").asLong()).isEqualTo(f.started.path("membershipRevision").asLong()+1);
        assertThat(added.path("workAttemptId")).isEqualTo(f.started.path("workAttemptId"));assertThat(added.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertLinks(f.t01,r102);assertLinks(f.t01,f.r101);
        call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",f.started.path("membershipRevision").asLong()),409);
        call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",added.path("membershipRevision").asLong()),200);
        call("PATCH","/api/tasks/"+f.t01+"/complete",f.minh,Map.of("workAttemptId",f.started.path("workAttemptId").asText(),"expectedMembershipRevision",f.started.path("membershipRevision").asLong()),409);
        assertThat(task(f).path("submissions").size()).isZero();assertThat(task(f).path("reportIds").size()).isEqualTo(2);
        upload(f.minh,f.r101,55);
        call("PATCH","/api/tasks/"+f.t01+"/complete",f.minh,Map.of("workAttemptId",added.path("workAttemptId").asText(),"expectedMembershipRevision",added.path("membershipRevision").asLong()),400);
        assertThat(task(f).path("status").asText()).isEqualTo("IN_PROGRESS");assertThat(task(f).path("submissions").size()).isZero();
        upload(f.minh,r102,66);var done=complete(f.minh,f.t01,added);assertThat(done.path("submissions").path(0).path("photos").size()).isEqualTo(2);
        assessment(f.t01,f.minh);approve(f.t01,f.overseer,done);
        assertThat(publicReport(f.r101,f.a).path("status").asText()).isEqualTo("FIXED");assertThat(publicReport(r102,f.b).path("status").asText()).isEqualTo("FIXED");
        assertThat(publicReport(r102,f.b).path("isMine").asBoolean()).isTrue();facts.put("final",counts(f));facts.put("task",task(f));
    }
    @Test void scenarioC_nearbyDistinctIncidentsStayIndependent()throws Exception{
        var f=fixture();facts.put("baseline",counts(f));
        double distance=jdbc.queryForObject("SELECT ST_Distance(ST_SetSRID(ST_MakePoint(?,?),4326)::geography,ST_SetSRID(ST_MakePoint(?,?),4326)::geography)",Double.class,longitude,latitude,longitude+0.0002,latitude+0.0001);
        assertThat(distance).isBetween(1.0,200.0);facts.put("distanceMeters",distance);
        var draft=draft(f.ns+" R102 no28",upload(f.b,null,77),false,latitude+0.0001,longitude+0.0002);draft.put("addressText","28 Nguyễn Huệ");draft.put("description","Ổ gà khác trước số 28");
        String r102=createR102(f,draft);decide(f,r102,"DIFFERENT_INCIDENT");String t02=createTask(f.overseer,f.hung,List.of(r102),f.ns+" T02");facts.put("T02",t02);
        var started2=call("PATCH","/api/tasks/"+t02+"/start",f.hung,Map.of(),200);
        assertLinks(f.t01,f.r101);assertLinks(t02,r102);assertThat(task(f).path("reportIds").size()).isEqualTo(1);assertThat(votes(f.r101)).isZero();
        String minhPhoto=upload(f.minh,f.r101,88);String hungPhoto=upload(f.hung,r102,99);
        call("PATCH","/api/tasks/"+t02+"/complete",f.minh,Map.of("expectedMembershipRevision",started2.path("membershipRevision").asLong(),"workAttemptId",started2.path("workAttemptId").asText()),403);
        call("PATCH","/api/reports/"+r102+"/after-photo",f.minh,Map.of("afterPhotoUrl",hungPhoto),403);
        call("PATCH","/api/reports/"+f.r101+"/after-photo",f.hung,Map.of("afterPhotoUrl",minhPhoto),403);
        var done1=complete(f.minh,f.t01,f.started);assessment(f.t01,f.minh);approve(f.t01,f.overseer,done1);
        assertThat(publicReport(f.r101,f.a).path("status").asText()).isEqualTo("FIXED");assertThat(publicReport(r102,f.b).path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(call("GET","/api/tasks/"+t02,f.hung,null,200).path("submissions").size()).isZero();
        var done2=complete(f.hung,t02,started2);assessment(t02,f.hung);approve(t02,f.overseer,done2);
        assertThat(publicReport(r102,f.b).path("status").asText()).isEqualTo("FIXED");facts.put("final",counts(f));facts.put("task1",task(f));facts.put("task2",call("GET","/api/tasks/"+t02,f.hung,null,200));
    }
    @Test void providerStatesAndPhotoAccessRemainDistinct()throws Exception{
        var f=fixture();String before=upload(f.b,null,100);var draft=draft(f.ns+" private",before,true,latitude,longitude);
        for(String mode:List.of("NO_MATCH","INSUFFICIENT_EVIDENCE","ERROR","MALFORMED","INVALID_ID","TIMEOUT")){
            provider(mode,"PASS",f.r101);var result=check(f,draft);
            assertThat(result.path("status").asText()).as(mode).isEqualTo(Set.of("NO_MATCH","INSUFFICIENT_EVIDENCE").contains(mode)?mode:"UNAVAILABLE");
        }
        HttpHeaders h=new HttpHeaders();h.setBearerAuth(f.other.token());
        assertThat(http.exchange("http://127.0.0.1:"+port+before,HttpMethod.GET,new HttpEntity<>(h),byte[].class).getStatusCode().value()).isEqualTo(403);
        var stolen=draft(f.ns+" stolen",before,true,latitude,longitude);call("POST","/api/reports",f.other,stolen,403);
        String id=call("POST","/api/reports",f.b,draft,201).path("id").asText();assertThat(publicReport(id,f.b).path("isMine").asBoolean()).isTrue();
        facts.put("draftPhoto",before);facts.put("R102",id);
    }
    @Test void denialPreservesOldSnapshotAndNeedsNewEvidence()throws Exception{
        var f=fixture();String oldAfter=upload(f.minh,f.r101,110);var done=complete(f.minh,f.t01,f.started);assessment(f.t01,f.minh);
        String submission=done.path("submissions").path(0).path("id").asText();
        call("PATCH","/api/tasks/"+f.t01+"/deny?submissionId="+submission,f.overseer,Map.of("note","Additional work required"),200);
        assertThat(task(f).path("status").asText()).isEqualTo("DENIED");assertThat(publicReport(f.r101,f.a).path("status").asText()).isEqualTo("IN_PROGRESS");
        var restarted=call("PATCH","/api/tasks/"+f.t01+"/start",f.minh,Map.of(),200);
        call("PATCH","/api/reports/"+f.r101+"/after-photo",f.minh,Map.of("afterPhotoUrl",oldAfter),400);
        upload(f.minh,f.r101,111);var second=complete(f.minh,f.t01,restarted);
        assertThat(second.path("submissions").size()).isEqualTo(2);assertThat(second.path("submissions").path(1).path("reviewDecision").asText()).isEqualTo("DENIED");
        assertThat(second.path("submissions").path(1).path("photos").path(0).path("afterPhotoUrl").asText()).isEqualTo(oldAfter);
        call("PATCH","/api/tasks/"+f.t01+"/approve?submissionId="+submission,f.overseer,Map.of(),400);
        assessment(f.t01,f.minh);approve(f.t01,f.overseer,second);facts.put("task",task(f));
    }
    @Test void continuationA_realServiceCheckThenHttpWorkflow()throws Exception{serviceContinuation=true;scenarioA_confirmationThroughApproval();}
    @Test void continuationB_realServiceCheckThenHttpWorkflow()throws Exception{serviceContinuation=true;scenarioB_sendNewThenAddToRunningTask();}
    @Test void continuationC_realServiceCheckThenHttpWorkflow()throws Exception{serviceContinuation=true;scenarioC_nearbyDistinctIncidentsStayIndependent();}
    @Test void continuationProviderStatesAndRealPhotoPermissions()throws Exception{serviceContinuation=true;providerStatesAndPhotoAccessRemainDistinct();}

    List<JsonNode> race(Callable<JsonNode> first,Callable<JsonNode> second)throws Exception{
        var gate=new CyclicBarrier(2);var pool=Executors.newFixedThreadPool(2);
        try{var a=pool.submit(()->{gate.await(10,TimeUnit.SECONDS);return first.call();});var b=pool.submit(()->{gate.await(10,TimeUnit.SECONDS);return second.call();});
            return List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));}finally{pool.shutdownNow();}
    }
    Actor anotherOverseer() {String ns=UUID.randomUUID().toString(),pw=UUID.randomUUID().toString();var u=users.saveAndFlush(new User(ns+"@fixture.invalid","Second Overseer",passwords.encode(pw),UserRole.OVERSEER));return login(u.getEmail(),pw);}
    String independentReport(Fixture f,int seed)throws Exception{return call("POST","/api/reports",f.b,draft(f.ns+" independent "+seed,upload(f.b,null,seed),false,latitude,longitude),201).path("id").asText();}
    @Test void concurrentConfirmationsCommitOneVote()throws Exception{
        var f=fixture();long revision=jdbc.queryForObject("SELECT priority_revision FROM reports WHERE id=?",Long.class,UUID.fromString(f.r101));
        race(()->call("POST","/api/reports/"+f.r101+"/upvote",f.b,Map.of(),200),()->call("POST","/api/reports/"+f.r101+"/upvote",f.b,Map.of(),200));
        assertThat(votes(f.r101)).isEqualTo(1);assertThat(jdbc.queryForObject("SELECT priority_revision FROM reports WHERE id=?",Long.class,UUID.fromString(f.r101))).isEqualTo(revision+1);
        facts.put("afterCommit",counts(f));
    }
    @Test void concurrentOverseersCannotAttachOneReportToTwoTasks()throws Exception{
        var f=fixture();var second=anotherOverseer();String r102=independentReport(f,120),t02=createTask(f.overseer,f.hung,List.of(),f.ns+" T02");
        var results=race(()->call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",1),200,400),
            ()->call("POST","/api/tasks/"+t02+"/reports",second,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",0),200,400));
        assertThat(results.stream().filter(n->n.has("reportIds")).count()).isEqualTo(1);
        String chosen=jdbc.queryForObject("SELECT linked_task_id::text FROM reports WHERE id=?",String.class,UUID.fromString(r102));assertLinks(chosen,r102);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM task_reports WHERE report_id=?",Long.class,UUID.fromString(r102))).isEqualTo(1);
        facts.put("R102",r102);facts.put("T02",t02);facts.put("chosenTask",chosen);
    }
    Map<String,Object> replacement(String report,long revision){return Map.of("title","Replace membership","description","Fixture work","category","ROAD_DAMAGE","latitude",latitude,"longitude",longitude,"priorityScore",7,"reportIds",List.of(report),"expectedMembershipRevision",revision);}
    @Test void concurrentMembershipReplacementRejectsStaleForm()throws Exception{
        var f=fixture();var second=anotherOverseer();String a=independentReport(f,121),b=independentReport(f,122),t02=createTask(f.overseer,f.hung,List.of(),f.ns+" editable");
        var results=race(()->call("PUT","/api/tasks/"+t02,f.overseer,replacement(a,0),200,409),()->call("PUT","/api/tasks/"+t02,second,replacement(b,0),200,409));
        assertThat(results.stream().filter(n->n.has("reportIds")).count()).isEqualTo(1);
        var after=call("GET","/api/tasks/"+t02,f.overseer,null,200);assertThat(after.path("membershipRevision").asInt()).isEqualTo(1);assertThat(after.path("reportIds").size()).isEqualTo(1);
        call("PUT","/api/tasks/"+f.t01,f.overseer,replacement(a,1),400);
        facts.put("T02",t02);facts.put("afterCommit",after);
    }
    @Test void addRacingCompletePreservesCommittedScopeAndSnapshot()throws Exception{
        var f=fixture();String r102=independentReport(f,123);upload(f.minh,f.r101,124);
        var results=race(()->call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",1),200,409),
            ()->call("PATCH","/api/tasks/"+f.t01+"/complete",f.minh,Map.of("expectedMembershipRevision",1,"workAttemptId",f.started.path("workAttemptId").asText()),200,409));
        assertThat(results.stream().filter(n->n.has("reportIds")).count()).isEqualTo(1);var after=task(f);
        if(after.path("status").asText().equals("DONE")){
            assertThat(after.path("reportIds").size()).isEqualTo(1);assertThat(after.path("submissions").path(0).path("photos").size()).isEqualTo(1);
            assertThat(publicReport(r102,f.b).path("status").asText()).isEqualTo("SUBMITTED");
        }else{
            assertThat(after.path("status").asText()).isEqualTo("IN_PROGRESS");assertThat(after.path("reportIds").size()).isEqualTo(2);assertThat(after.path("submissions").size()).isZero();assertLinks(f.t01,r102);
            call("PATCH","/api/tasks/"+f.t01+"/complete",f.minh,Map.of("expectedMembershipRevision",2,"workAttemptId",f.started.path("workAttemptId").asText()),400);
        }
        facts.put("R102",r102);facts.put("afterCommit",after);
    }
    @Test void addingPreviouslyCancelledWorkRequiresNewPhotoAndPreservesHistory()throws Exception{
        var f=fixture();String r102=independentReport(f,125);String oldTask=createTask(f.overseer,f.minh,List.of(r102),f.ns+" old task");
        var oldStarted=call("PATCH","/api/tasks/"+oldTask+"/start",f.minh,Map.of(),200);String oldPhoto=upload(f.minh,r102,126);var oldDone=complete(f.minh,oldTask,oldStarted);assessment(oldTask,f.minh);
        var snapshot=jdbc.queryForList("SELECT * FROM task_submission_photos WHERE submission_id=?",UUID.fromString(oldDone.path("submissions").path(0).path("id").asText())).toString();
        call("PATCH","/api/tasks/"+oldTask+"/deny?submissionId="+oldDone.path("submissions").path(0).path("id").asText(),f.overseer,Map.of("note","Need more work"),200);
        call("PATCH","/api/tasks/"+oldTask+"/cancel",f.overseer,Map.of(),200);
        call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",1),200);
        assertThat(call("GET","/api/reports/"+r102,f.b,null,200).path("afterPhotoUrl").isNull()).isTrue();
        call("PATCH","/api/reports/"+r102+"/after-photo",f.minh,Map.of("afterPhotoUrl",oldPhoto),400);
        assertThat(jdbc.queryForList("SELECT * FROM task_submission_photos WHERE submission_id=?",UUID.fromString(oldDone.path("submissions").path(0).path("id").asText())).toString()).isEqualTo(snapshot);
        jdbc.update("UPDATE file_metadata SET created_at=NOW()-INTERVAL '2 days' WHERE storage_key=?",oldPhoto.substring(9));cleanup.clean();
        assertThat(Files.isRegularFile(UPLOADS.resolve(oldPhoto.substring(9)))).isTrue();
        assertLinks(f.t01,r102);facts.put("oldTask",oldTask);facts.put("R102",r102);facts.put("oldPhoto",oldPhoto);facts.put("currentTask",task(f));
    }
    @Test void sessionsBindActualDraftAndExpiryDoesNotBlockFreshReports()throws Exception{
        serviceContinuation=true;var f=fixture();var draft=draft(f.ns+" session",upload(f.b,null,140),true,latitude,longitude);
        var checked=check(f,draft);String check=checked.path("checkId").asText();
        for(String field:List.of("title","latitude","beforePhotoUrl")){
            var changed=new LinkedHashMap<>(draft);changed.put("checkId",check);changed.put("requestKey",UUID.randomUUID().toString());
            changed.put(field,field.equals("title")?"A changed title":field.equals("latitude")?latitude+0.0001:upload(f.b,null,141));
            String id=call("POST","/api/reports",f.b,changed,201).path("id").asText();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_duplicate_audits WHERE report_id=?",Long.class,UUID.fromString(id))).isZero();
        }
        var other=draft(f.ns+" other",upload(f.other,null,142),true,latitude,longitude);other.put("checkId",check);
        String foreign=call("POST","/api/reports",f.other,other,201).path("id").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_duplicate_audits WHERE report_id=?",Long.class,UUID.fromString(foreign))).isZero();
        jdbc.update("UPDATE duplicate_checks SET expires_at=NOW()-INTERVAL '1 second' WHERE id=?",UUID.fromString(check));
        var expired=new LinkedHashMap<>(draft);expired.put("checkId",check);expired.put("requestKey",UUID.randomUUID().toString());
        String created=call("POST","/api/reports",f.b,expired,201).path("id").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM report_duplicate_audits WHERE report_id=?",Long.class,UUID.fromString(created))).isZero();
        expired.put("requestKey",UUID.randomUUID().toString());assertThat(call("POST","/api/reports",f.b,expired,201).path("id").asText()).isNotEqualTo(created);
    }
    @Test void ttlDeletesOnlyUnreferencedRealFilesAndKeepsLiveSessions()throws Exception{
        serviceContinuation=true;var f=fixture();String orphan=upload(f.b,null,150),active=upload(f.b,null,151);
        var draft=draft(f.ns+" active session",active,true,latitude,longitude);var checked=check(f,draft);
        jdbc.update("UPDATE file_metadata SET created_at=NOW()-INTERVAL '2 days' WHERE storage_key IN (?,?)",orphan.substring(9),active.substring(9));
        cleanup.clean();assertThat(Files.exists(UPLOADS.resolve(orphan.substring(9)))).isFalse();assertThat(Files.exists(UPLOADS.resolve(active.substring(9)))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM file_metadata WHERE storage_key=?",Long.class,orphan.substring(9))).isZero();
        jdbc.update("UPDATE duplicate_checks SET expires_at=NOW()-INTERVAL '1 second' WHERE id=?",UUID.fromString(checked.path("checkId").asText()));
        cleanup.clean();assertThat(Files.exists(UPLOADS.resolve(active.substring(9)))).isFalse();
        String reportPhoto=publicReport(f.r101,f.a).path("beforePhotoUrl").asText();
        jdbc.update("UPDATE file_metadata SET created_at=NOW()-INTERVAL '2 days' WHERE storage_key=?",reportPhoto.substring(9));cleanup.clean();
        assertThat(Files.exists(UPLOADS.resolve(reportPhoto.substring(9)))).isTrue();facts.put("expiredOrphan",orphan);facts.put("expiredSessionPhoto",active);facts.put("retainedReportPhoto",reportPhoto);
    }
    @Test void cleanupRacingHttpCreateDoesNotLoseRealImage()throws Exception{
        var f=fixture();String photo=upload(f.b,null,152);var draft=draft(f.ns+" attachment race",photo,true,latitude,longitude);draft.put("requestKey",UUID.randomUUID().toString());
        jdbc.update("UPDATE file_metadata SET created_at=NOW()-INTERVAL '2 days' WHERE storage_key=?",photo.substring(9));
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try{
            var coordinator=pool.submit(()->new org.springframework.transaction.support.TransactionTemplate(manager).execute(s->{
                jdbc.queryForList("SELECT id FROM file_metadata WHERE storage_key=? FOR UPDATE",photo.substring(9));locked.countDown();
                try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test coordination timeout");}catch(InterruptedException e){throw new RuntimeException(e);}return true;
            }));assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var create=pool.submit(()->call("POST","/api/reports",f.b,draft,201));
            await(()->jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' AND query LIKE '%file_metadata%')",Boolean.class),5,"HTTP create waits for metadata");
            cleanup.clean();assertThat(Files.exists(UPLOADS.resolve(photo.substring(9)))).isTrue();release.countDown();coordinator.get(5,TimeUnit.SECONDS);
            var created=create.get(10,TimeUnit.SECONDS);cleanup.clean();assertThat(Files.exists(UPLOADS.resolve(photo.substring(9)))).isTrue();
            assertThat(publicReport(created.path("id").asText(),f.b).path("beforePhotoUrl").asText()).isEqualTo(photo);facts.put("attachedReport",created.path("id").asText());facts.put("retainedFile",photo);
        }finally{release.countDown();pool.shutdownNow();}
    }
    int imageStatus(String url,Actor actor,int expected){HttpHeaders h=new HttpHeaders();if(actor!=null)h.setBearerAuth(actor.token());
        var response=http.exchange("http://127.0.0.1:"+port+url,HttpMethod.GET,new HttpEntity<>(h),byte[].class);
        assertThat(response.getStatusCode().value()).as("image authorization "+url).isEqualTo(expected);
        if(expected==200){assertThat(response.getBody()).isNotEmpty();assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_JPEG);}
        events.add(Map.of("method","GET image","path",url,"actor",actor==null?"GUEST":actor.id(),"status",response.getStatusCode().value()));return expected;
    }
    @Test void anonymousPublicMapAndAfterImageRespectActualWorkflow()throws Exception{
        var f=fixture();var map=call("GET","/api/reports/map?minLat="+(latitude-0.001)+"&maxLat="+(latitude+0.001)+"&minLng="+(longitude-0.001)+"&maxLng="+(longitude+0.001),f.b,null,200);
        var pins=new ArrayList<JsonNode>();map.forEach(pins::add);var pin=pins.stream().filter(n->n.path("id").asText().equals(f.r101)).findFirst().orElseThrow();
        assertThat(pin.path("creatorId").isNull()).isTrue();assertThat(pin.path("isMine").asBoolean()).isFalse();assertThat(pin.path("canUpvote").asBoolean()).isTrue();
        String before=publicReport(f.r101,f.b).path("beforePhotoUrl").asText();imageStatus(before,f.b,200);imageStatus(before,null,401);
        String after=upload(f.minh,f.r101,160);imageStatus(after,f.other,403);assertThat(publicReport(f.r101,f.b).path("afterPhotoUrl").isNull()).isTrue();
        call("POST","/api/reports/"+f.r101+"/upvote",f.b,Map.of(),200);
        var done=complete(f.minh,f.t01,f.started);assessment(f.t01,f.minh);approve(f.t01,f.overseer,done);
        imageStatus(after,f.b,200);imageStatus(after,f.a,200);imageStatus(after,f.other,403);
        call("POST","/api/reports/"+f.r101+"/upvote",f.b,Map.of(),409);
        String recurring=independentReport(f,161);assertThat(recurring).isNotEqualTo(f.r101);assertThat(votes(f.r101)).isEqualTo(1);facts.put("recurrenceReport",recurring);
    }
    @Test void forbiddenTaskStatesKeepNewReportSeparateAndSnapshotsUnchanged()throws Exception{
        var f=fixture();String r102=independentReport(f,162);String relation=call("POST","/api/reports/duplicate-relations",f.overseer,Map.of("reportId",r102,"candidateId",f.r101),200).path("relation").path("id").asText();
        call("POST","/api/reports/duplicate-relations/"+relation+"/decisions",f.overseer,Map.of("expectedRevision",0,"decision","SAME_INCIDENT","reason","Fixture same incident, separate from linking"),200);
        upload(f.minh,f.r101,163);var done=complete(f.minh,f.t01,f.started);assessment(f.t01,f.minh);
        String snapshot=jdbc.queryForList("SELECT * FROM task_submission_photos WHERE submission_id=?",UUID.fromString(done.path("submissions").path(0).path("id").asText())).toString();
        for(String state:List.of("DONE","PENDING_REVIEW","APPROVED","CLOSED")){
            // There is no public transition to PENDING_REVIEW in this source. This
            // one state is explicitly a legacy-state SQL fixture; all other transitions use HTTP.
            if(state.equals("PENDING_REVIEW"))jdbc.update("UPDATE tasks SET status='PENDING_REVIEW' WHERE id=?",UUID.fromString(f.t01));
            if(state.equals("APPROVED"))approve(f.t01,f.overseer,done);
            if(state.equals("CLOSED"))call("PATCH","/api/tasks/"+f.t01+"/close",f.overseer,Map.of(),200);
            call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",1),409);
            assertThat(publicReport(r102,f.b).path("status").asText()).isEqualTo("SUBMITTED");
            assertThat(jdbc.queryForList("SELECT * FROM task_submission_photos WHERE submission_id=?",UUID.fromString(done.path("submissions").path(0).path("id").asText())).toString()).isEqualTo(snapshot);
        }
        String t02=createTask(f.overseer,f.hung,List.of(),f.ns+" cancelled");var cancelled=call("PATCH","/api/tasks/"+t02+"/cancel",f.overseer,Map.of(),200);
        call("POST","/api/tasks/"+t02+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",cancelled.path("membershipRevision").asLong()),409);
        facts.put("R102",r102);facts.put("relation",call("GET","/api/reports/duplicate-relations/"+relation,f.overseer,null,200));facts.put("oldTask",task(f));
    }
    @Test void deniedTaskAcceptsAdditionOnlyAfterStaffStartsRework()throws Exception{
        var f=fixture();String r102=independentReport(f,164);upload(f.minh,f.r101,165);var done=complete(f.minh,f.t01,f.started);assessment(f.t01,f.minh);
        call("PATCH","/api/tasks/"+f.t01+"/deny?submissionId="+done.path("submissions").path(0).path("id").asText(),f.overseer,Map.of("note","Redo repair"),200);
        call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",1),409);
        var restarted=call("PATCH","/api/tasks/"+f.t01+"/start",f.minh,Map.of(),200);
        var added=call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",1),200);
        assertThat(added.path("workAttemptId")).isEqualTo(restarted.path("workAttemptId"));assertThat(added.path("workAttemptId")).isNotEqualTo(f.started.path("workAttemptId"));
        assertThat(added.path("membershipRevision").asLong()).isEqualTo(2);assertLinks(f.t01,r102);facts.put("afterReworkAdd",added);
    }
    void orderedAddComplete(boolean addFirst)throws Exception{
        var f=fixture();String r102=independentReport(f,170);upload(f.minh,f.r101,171);
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(3);
        try{
            var coordinator=pool.submit(()->new org.springframework.transaction.support.TransactionTemplate(manager).execute(s->{
                jdbc.queryForList("SELECT id FROM tasks WHERE id=? FOR UPDATE",UUID.fromString(f.t01));locked.countDown();
                try{if(!release.await(15,TimeUnit.SECONDS))throw new IllegalStateException("test gate timeout");}catch(InterruptedException e){throw new RuntimeException(e);}return true;
            }));assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            Callable<JsonNode> add=()->call("POST","/api/tasks/"+f.t01+"/reports",f.overseer,Map.of("reportIds",List.of(r102),"expectedMembershipRevision",1),addFirst?200:409);
            Callable<JsonNode> complete=()->call("PATCH","/api/tasks/"+f.t01+"/complete",f.minh,Map.of("expectedMembershipRevision",1,"workAttemptId",f.started.path("workAttemptId").asText()),addFirst?409:200);
            var first=pool.submit(addFirst?add:complete);
            await(()->jdbc.queryForObject("SELECT COUNT(*) FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' AND query ILIKE '%from tasks%'",Long.class)>=1,5,"first Task lock waiter");
            var second=pool.submit(addFirst?complete:add);
            await(()->jdbc.queryForObject("SELECT COUNT(*) FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' AND query ILIKE '%from tasks%'",Long.class)>=2,5,"second Task lock waiter");
            release.countDown();coordinator.get(5,TimeUnit.SECONDS);first.get(15,TimeUnit.SECONDS);second.get(15,TimeUnit.SECONDS);
            var after=task(f);assertThat(after.path("status").asText()).isEqualTo(addFirst?"IN_PROGRESS":"DONE");
            assertThat(after.path("reportIds").size()).isEqualTo(addFirst?2:1);assertThat(after.path("submissions").size()).isEqualTo(addFirst?0:1);
            if(addFirst){assertLinks(f.t01,r102);call("PATCH","/api/tasks/"+f.t01+"/complete",f.minh,Map.of("expectedMembershipRevision",2,"workAttemptId",f.started.path("workAttemptId").asText()),400);}
            else {assertThat(after.path("submissions").path(0).path("photos").size()).isEqualTo(1);assertThat(publicReport(r102,f.b).path("status").asText()).isEqualTo("SUBMITTED");}
            facts.put("winner",addFirst?"ADD":"COMPLETE");facts.put("R102",r102);facts.put("afterCommit",after);
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test void orderedAddWinsThenCompleteRejectsOldScope()throws Exception{orderedAddComplete(true);}
    @Test void orderedCompleteWinsThenAddCannotChangeSnapshot()throws Exception{orderedAddComplete(false);}
}
