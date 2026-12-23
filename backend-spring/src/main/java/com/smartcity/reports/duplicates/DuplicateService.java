package com.smartcity.reports.duplicates;

import com.fasterxml.jackson.databind.*;
import com.smartcity.reports.report.api.CreateReportRequest;
import com.smartcity.reports.report.application.PublicReportService;
import com.smartcity.reports.files.application.FileAccessService;
import com.smartcity.reports.user.domain.*;
import com.smartcity.reports.common.WorkflowConflictException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.time.*;

@Service
public class DuplicateService {
    private static final String RELATIONS = "SELECT id,report_id,candidate_id,ai_evidence::text AS ai_evidence,citizen_continued,decision,revision,created_at FROM report_relations";
    private final JdbcTemplate jdbc; private final ObjectMapper json; private final DuplicateProperties config;
    private final PublicReportService reports; private final DuplicateClient client; private final TransactionTemplate tx;
    private final FileAccessService files;
    public DuplicateService(JdbcTemplate jdbc,ObjectMapper json,DuplicateProperties config,PublicReportService reports,
            DuplicateClient client,org.springframework.transaction.PlatformTransactionManager manager,FileAccessService files){
        this.jdbc=jdbc;this.json=json;this.config=config;this.reports=reports;this.client=client;this.tx=new TransactionTemplate(manager);this.files=files;
    }
    public boolean enabled(){return config.enabled();}
    public long deadlineMillis(){return config.deadline().toMillis();}
    public String draftJson(CreateReportRequest draft){
        var node=json.valueToTree(draft);((com.fasterxml.jackson.databind.node.ObjectNode)node).remove(List.of("checkId","requestKey"));
        return node.toString();
    }
    public Map<String,Object> check(CreateReportRequest draft,long revision,User user){
        citizen(user);
        if(!enabled())return Map.of("status","DISABLED","suggestions",List.of());
        if(revision<0)throw new IllegalArgumentException("Invalid draft revision");
        UUID id=UUID.randomUUID();Instant expires=Instant.now().plus(config.sessionTtl());
        tx.executeWithoutResult(s->{files.validateBefore(draft.beforePhotoUrl(),user);
            jdbc.update("INSERT INTO duplicate_checks(id,user_id,draft,draft_revision,status,before_photo_url,expires_at) VALUES(?,?,CAST(? AS jsonb),?,'RUNNING',?,?)",
                id,user.getId(),draftJson(draft),revision,draft.beforePhotoUrl(),java.sql.Timestamp.from(expires));});
        var rows=reports.candidates(draft.latitude(),draft.longitude(),draft.category().name(),config.radiusMeters(),config.maxCandidates()+1);
        boolean truncated=rows.size()>config.maxCandidates();
        var candidates=rows.stream().limit(config.maxCandidates()).toList();
        String status="NO_CANDIDATES";JsonNode result=json.createObjectNode();
        if(!candidates.isEmpty())try{result=client.compare(draft,candidates);status=result.path("status").asText();}
        catch(Exception error){if(error instanceof InterruptedException)Thread.currentThread().interrupt();status="UNAVAILABLE";}
        String finalStatus=status;JsonNode finalResult=result;
        tx.executeWithoutResult(s->jdbc.update("UPDATE duplicate_checks SET status=?,truncated=?,result=CAST(? AS jsonb) WHERE id=?",finalStatus,truncated,finalResult.toString(),id));
        List<Object> suggestions=new ArrayList<>();
        for(var match:result.path("matches")) {
            if(suggestions.size()>=config.displayLimit())break;
            try{suggestions.add(Map.of("report",reports.get(UUID.fromString(match.path("id").asText()),user),"reason",match.path("reason").asText()));}
            catch(com.smartcity.reports.common.ResourceNotFoundException ignored){}
        }
        return Map.of("checkId",id,"draftRevision",revision,"status",status,"truncated",truncated,"expiresAt",expires,"suggestions",suggestions);
    }
    /** Invoked in the create transaction. Expired/changed checks never prevent a fresh report. */
    public void attach(CreateReportRequest draft,UUID report,User user){
        if(draft.checkId()==null)return;
        var rows=jdbc.queryForList("SELECT * FROM duplicate_checks WHERE id=? AND user_id=? AND expires_at>NOW() AND draft=CAST(? AS jsonb) AND status<>'RUNNING' FOR UPDATE",
            draft.checkId(),user.getId(),draftJson(draft));
        if(rows.isEmpty())return;
        var check=rows.get(0);
        jdbc.update("INSERT INTO report_duplicate_audits(report_id,check_id,actor_id,checked_at,draft_revision,status,truncated,result) VALUES(?,?,?,?,?,?,?,CAST(? AS jsonb)) ON CONFLICT DO NOTHING",
            report,draft.checkId(),user.getId(),check.get("created_at"),check.get("draft_revision"),check.get("status"),check.get("truncated"),check.get("result").toString());
        try{var result=json.readTree(rows.get(0).get("result").toString());
            for(var m:result.path("matches"))jdbc.update("INSERT INTO report_relations(id,report_id,candidate_id,ai_evidence) VALUES(?,?,?,CAST(? AS jsonb)) ON CONFLICT DO NOTHING",
                UUID.randomUUID(),report,UUID.fromString(m.path("id").asText()),result.toString());
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
    }
    public UUID reserve(CreateReportRequest draft,User user){
        if(draft.requestKey()==null)return null; // Old create clients remain supported without a retry guarantee.
        jdbc.update("INSERT INTO report_creation_requests(user_id,request_key,draft) VALUES(?,?,CAST(? AS jsonb)) ON CONFLICT DO NOTHING",user.getId(),draft.requestKey(),draftJson(draft));
        var row=jdbc.queryForMap("SELECT report_id,draft=CAST(? AS jsonb) AS same FROM report_creation_requests WHERE user_id=? AND request_key=? FOR UPDATE",draftJson(draft),user.getId(),draft.requestKey());
        if(!Boolean.TRUE.equals(row.get("same")))throw new WorkflowConflictException("Request key already used for a different draft");
        return (UUID)row.get("report_id");
    }
    public void created(CreateReportRequest draft,UUID report,User user){
        if(draft.requestKey()!=null)jdbc.update("UPDATE report_creation_requests SET report_id=? WHERE user_id=? AND request_key=?",report,user.getId(),draft.requestKey());
        attach(draft,report,user);
    }
    public List<Map<String,Object>> relations(User user,int page){
        overseer(user);if(page<0)throw new IllegalArgumentException("Invalid page");
        return jdbc.queryForList(RELATIONS+" ORDER BY created_at DESC,id LIMIT 50 OFFSET ?",Math.multiplyExact((long)page,50)).stream().map(this::response).toList();
    }
    public UUID recordRelation(UUID a, UUID b, User user) {
        overseer(user);
        if(a==null || b==null || a.equals(b))throw new IllegalArgumentException("Select two distinct reports");
        UUID id=UUID.randomUUID();
        return tx.execute(s->{
            if(jdbc.queryForObject("SELECT COUNT(*) FROM reports WHERE id IN (?,?)",Long.class,a,b)!=2)
                throw new com.smartcity.reports.common.ResourceNotFoundException("Report unavailable");
            jdbc.update("INSERT INTO report_relations(id,report_id,candidate_id,citizen_continued) VALUES(?,?,?,FALSE) ON CONFLICT DO NOTHING",id,a,b);
            return jdbc.queryForObject("SELECT id FROM report_relations WHERE (report_id=? AND candidate_id=?) OR (report_id=? AND candidate_id=?)",UUID.class,a,b,b,a);
        });
    }
    public Map<String,Object> detail(UUID id,User user){
        overseer(user);var rows=jdbc.queryForList(RELATIONS+" WHERE id=?",id);
        if(rows.isEmpty())throw new com.smartcity.reports.common.ResourceNotFoundException("Comparison unavailable");
        var row=rows.get(0);
        var history=jdbc.queryForList("SELECT * FROM report_relation_decisions WHERE relation_id=? ORDER BY revision",id);
        var audits=jdbc.queryForList("SELECT report_id,check_id,actor_id,checked_at,draft_revision,status,truncated,result::text AS result FROM report_duplicate_audits WHERE report_id=?",row.get("report_id"));
        return Map.of("relation",response(row),"history",history.stream().map(this::response).toList(),"checks",audits.stream().map(this::response).toList());
    }
    private Map<String,Object> response(Map<String,Object> row) {
        Map<String,Object> result=new LinkedHashMap<>();
        row.forEach((key,value)->{
            var parts=key.split("_");StringBuilder name=new StringBuilder(parts[0]);
            for(int i=1;i<parts.length;i++)name.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
            Object converted=value;
            if(value instanceof java.sql.Timestamp timestamp)converted=timestamp.toInstant();
            if((key.equals("ai_evidence") || key.equals("result")) && value instanceof String text)try { converted=json.readTree(text); }
            catch(com.fasterxml.jackson.core.JsonProcessingException error){throw new IllegalStateException("Invalid stored duplicate evidence",error);}
            result.put(name.toString(),converted);
        });return result;
    }
    public void decide(UUID id,long revision,String decision,String reason,User user){
        overseer(user);
        if(!Set.of("SAME_INCIDENT","DIFFERENT_INCIDENT","RECURRENCE","GROUPED_WORK").contains(decision)
            || reason==null || reason.isBlank() || reason.length()>2000)throw new IllegalArgumentException("Decision and reason required");
        tx.executeWithoutResult(s->{
            int n=jdbc.update("UPDATE report_relations SET decision=?,revision=revision+1 WHERE id=? AND revision=?",decision,id,revision);
            if(n!=1)throw new WorkflowConflictException("Decision changed. Reload comparison.");
            jdbc.update("INSERT INTO report_relation_decisions(id,relation_id,revision,decision,actor_id,reason) VALUES(?,?,?,?,?,?)",UUID.randomUUID(),id,revision+1,decision,user.getId(),reason.trim());
        });
    }
    private void citizen(User u){if(u==null||u.getRole()!=UserRole.CITIZEN)throw new AccessDeniedException("Citizen required");}
    private void overseer(User u){if(u==null||u.getRole()!=UserRole.OVERSEER)throw new AccessDeniedException("Overseer required");}
}
