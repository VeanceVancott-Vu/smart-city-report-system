package com.smartcity.reports.analytics.application;

import com.smartcity.reports.analytics.api.OverseerAnalyticsResponse.*;
import com.smartcity.reports.analytics.api.OverseerAnalyticsResponse;
import com.smartcity.reports.issue.IssueCategory;
import com.smartcity.reports.report.domain.ReportStatus;
import com.smartcity.reports.task.domain.TaskStatus;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;
import java.time.*;
import java.sql.*;
import java.util.*;

/** Aggregates bounded projections in PostgreSQL; never hydrates the complete entity tables. */
@Repository
public class AnalyticsQueryRepository {
    private final NamedParameterJdbcTemplate jdbc;
    public AnalyticsQueryRepository(NamedParameterJdbcTemplate jdbc) { this.jdbc=jdbc; }
    private static final String ACTIVE="('ASSIGNED','IN_PROGRESS','DENIED')";
    private static final String REVIEW="('DONE','PENDING_REVIEW')";
    private static final String COMPLETE="('DONE','PENDING_REVIEW','APPROVED','CLOSED')";
    private MapSqlParameterSource params(Instant from, Instant to, IssueCategory category, UUID staff, String area) {
        return new MapSqlParameterSource().addValue("from",from==null?null:Timestamp.from(from),Types.TIMESTAMP)
            .addValue("to",Timestamp.from(to)).addValue("category",category==null?null:category.name(),Types.VARCHAR)
            .addValue("staff",staff,Types.OTHER).addValue("area",area,Types.VARCHAR);
    }
    private String cohort(String table, boolean report) {
        String staff=report ? "(x.linked_task_id IN (SELECT id FROM tasks WHERE assigned_staff_id=:staff) OR EXISTS(SELECT 1 FROM task_reports tr JOIN tasks st ON st.id=tr.task_id WHERE tr.report_id=x.id AND st.assigned_staff_id=:staff))" : "x.assigned_staff_id=:staff";
        return "SELECT x.* FROM "+table+" x WHERE (CAST(:from AS timestamptz) IS NULL OR x.created_at>=:from) AND x.created_at<=:to "
            +"AND (CAST(:category AS text) IS NULL OR x.category=:category) AND (CAST(:area AS text) IS NULL OR strpos(lower(x.address_text),:area)>0) "
            +"AND (CAST(:staff AS uuid) IS NULL OR "+staff+")";
    }
    private String cte() { return "WITH r AS ("+cohort("reports",true)+"), t AS ("+cohort("tasks",false)+") "; }
    private static long num(Map<String,Object> r,String k) { Object v=r.get(k); return v==null?0:((Number)v).longValue(); }
    private static double decimal(Map<String,Object> r,String k) { Object v=r.get(k); return v==null?0:Math.round(((Number)v).doubleValue()*100)/100.0; }
    private static double percent(long a,long b) { return b==0?0:Math.round(10000.0*a/b)/100.0; }
    private static Instant instant(ResultSet r,String key) throws SQLException { Timestamp t=r.getTimestamp(key); return t==null?null:t.toInstant(); }
    // The previous implementation truncated each duration to whole minutes before averaging.
    private String hours(String start,String end) { return "AVG(FLOOR(EXTRACT(EPOCH FROM ("+end+"-"+start+"))/60)/60.0) FILTER(WHERE "+end+">="+start+")"; }
    public OverseerAnalyticsResponse analytics(Instant from,Instant to,IssueCategory category,UUID staff,String area,Instant generated) {
        var p=params(from,to,category,staff,area); p.addValue("stale",Timestamp.from(generated.minus(Duration.ofDays(7))));
        String c=cte();
        var rs=jdbc.queryForList(c+"SELECT status,COUNT(*) n,COALESCE(SUM(upvote_count),0) votes,COALESCE(SUM(priority_score),0) score FROM r GROUP BY status",p);
        var rc=new EnumMap<ReportStatus,Long>(ReportStatus.class); for(var v:ReportStatus.values()) rc.put(v,0L);
        long total=0,votes=0,score=0;
        for(var row:rs){long n=num(row,"n");rc.put(ReportStatus.valueOf((String)row.get("status")),n);total+=n;votes+=num(row,"votes");score+=num(row,"score");}
        var reports=new ReportOverviewResponse(total,rc,votes,total==0?0:Math.round(100.0*score/total)/100.0,percent(rc.get(ReportStatus.FIXED),total),percent(rc.get(ReportStatus.CANCELLED),total));
        var tc=new EnumMap<TaskStatus,Long>(TaskStatus.class); for(var v:TaskStatus.values()) tc.put(v,0L);
        for(var row:jdbc.queryForList(c+"SELECT status,COUNT(*) n FROM t GROUP BY status",p)) tc.put(TaskStatus.valueOf((String)row.get("status")),num(row,"n"));
        var tr=jdbc.queryForMap(c+"SELECT COUNT(*) n,COUNT(*) FILTER(WHERE assigned_staff_id IS NULL) unassigned,COUNT(*) FILTER(WHERE status IN "+ACTIVE+") active,COUNT(*) FILTER(WHERE status IN "+REVIEW+") review,COUNT(*) FILTER(WHERE status IN "+COMPLETE+") completed,"+hours("started_at","submitted_at")+" work,"+hours("submitted_at","reviewed_at")+" reviewhours,"+hours("created_at","closed_at")+" resolution FROM t",p);
        var tasks=new TaskOverviewResponse(num(tr,"n"),tc,num(tr,"unassigned"),num(tr,"active"),num(tr,"review"),num(tr,"completed"),percent(num(tr,"completed"),num(tr,"n")),decimal(tr,"work"),decimal(tr,"reviewhours"),decimal(tr,"resolution"));
        var cats=new EnumMap<IssueCategory,long[]>(IssueCategory.class);for(var v:IssueCategory.values())cats.put(v,new long[4]);
        for(var row:jdbc.queryForList(c+"SELECT category,COUNT(*) n,COUNT(*) FILTER(WHERE status='FIXED') fixed FROM r GROUP BY category",p)){var a=cats.get(IssueCategory.valueOf((String)row.get("category")));a[0]=num(row,"n");a[1]=num(row,"fixed");}
        for(var row:jdbc.queryForList(c+"SELECT category,COUNT(*) n,COUNT(*) FILTER(WHERE status='CLOSED') closed FROM t GROUP BY category",p)){var a=cats.get(IssueCategory.valueOf((String)row.get("category")));a[2]=num(row,"n");a[3]=num(row,"closed");}
        var categories=cats.entrySet().stream().map(e->new CategoryBreakdownResponse(e.getKey(),e.getValue()[0],e.getValue()[1],e.getValue()[2],e.getValue()[3])).toList();
        String workload=c+"SELECT u.id,u.full_name,u.email,u.is_active,COUNT(t.id) n,COUNT(t.id) FILTER(WHERE t.status IN "+ACTIVE+") activecount,COUNT(t.id) FILTER(WHERE t.status IN "+REVIEW+") review,COUNT(t.id) FILTER(WHERE t.status IN "+COMPLETE+") completed,COUNT(t.id) FILTER(WHERE t.status='DENIED') denied,"+hours("t.started_at","t.submitted_at")+" work FROM users u LEFT JOIN t ON t.assigned_staff_id=u.id WHERE u.role='STAFF' AND (CAST(:staff AS uuid) IS NULL OR u.id=:staff) GROUP BY u.id ORDER BY activecount DESC,u.full_name";
        var workloads=jdbc.query(workload,p,(r,n)->new StaffWorkloadResponse(r.getObject("id",UUID.class),r.getString("full_name"),r.getString("email"),r.getBoolean("is_active"),r.getLong("n"),r.getLong("activecount"),r.getLong("review"),r.getLong("completed"),r.getLong("denied"),percent(r.getLong("completed"),r.getLong("n")),round(r.getDouble("work"))));
        String attention=c+"SELECT * FROM (SELECT 'REPORT' entity_type,id,title,status,CASE WHEN priority_score>0 THEN 'HIGH_PRIORITY_UNASSIGNED_REPORT' ELSE 'UNASSIGNED_REPORT' END reason,priority_score,NULL::uuid staff_id,NULL::text staff_name,address_text,updated_at FROM r WHERE status='SUBMITTED' AND linked_task_id IS NULL UNION ALL SELECT 'TASK',t.id,t.title,t.status,CASE WHEN t.assigned_staff_id IS NULL AND t.status='NEW' THEN 'UNASSIGNED_TASK' WHEN t.status IN "+REVIEW+" THEN 'PENDING_REVIEW' WHEN t.status='DENIED' THEN 'DENIED_REWORK' WHEN t.status IN "+ACTIVE+" AND NOT u.is_active THEN 'INACTIVE_STAFF_ASSIGNMENT' WHEN t.status IN "+ACTIVE+" AND t.updated_at<:stale THEN 'STALE_ACTIVE_TASK' END,t.priority_score,u.id,u.full_name,t.address_text,t.updated_at FROM t LEFT JOIN users u ON u.id=t.assigned_staff_id) a WHERE reason IS NOT NULL ORDER BY priority_score DESC,updated_at ASC NULLS LAST,id LIMIT 30";
        var items=jdbc.query(attention,p,(r,n)->new AttentionItemResponse(r.getString("entity_type"),r.getObject("id",UUID.class),r.getString("title"),r.getString("status"),r.getString("reason"),r.getInt("priority_score"),r.getObject("staff_id",UUID.class),r.getString("staff_name"),r.getString("address_text"),instant(r,"updated_at")));
        Instant first=from;
        if(first==null) { var min=jdbc.query(c+"SELECT MIN(created_at) first FROM (SELECT created_at FROM r UNION ALL SELECT created_at FROM t) a",p,(r,n)->instant(r,"first"));first=min.get(0); }
        if(first==null) first=to.minus(Duration.ofDays(29));
        long days=Math.max(0,Duration.between(first,to).toDays());String unit=days<=31?"day":days<=180?"week":"month";
        p.addValue("first",Timestamp.from(first));
        String trend=c+", events AS (SELECT created_at at,1 a,0 b,0 c,0 d FROM r UNION ALL SELECT updated_at,0,1,0,0 FROM r WHERE status='FIXED' UNION ALL SELECT created_at,0,0,1,0 FROM t UNION ALL SELECT closed_at,0,0,0,1 FROM t WHERE closed_at IS NOT NULL), sums AS (SELECT date_trunc('"+unit+"',at AT TIME ZONE 'UTC') bucket,SUM(a) a,SUM(b) b,SUM(c) c,SUM(d) d FROM events GROUP BY 1) SELECT g::date bucket,COALESCE(a,0) a,COALESCE(b,0) b,COALESCE(c,0) c,COALESCE(d,0) d FROM generate_series(date_trunc('"+unit+"',CAST(:first AS timestamptz) AT TIME ZONE 'UTC'),date_trunc('"+unit+"',CAST(:to AS timestamptz) AT TIME ZONE 'UTC'),INTERVAL '1 "+unit+"') g LEFT JOIN sums ON bucket=g ORDER BY g";
        var trends=jdbc.query(trend,p,(r,n)->new TrendPointResponse(r.getDate("bucket").toLocalDate(),r.getLong("a"),r.getLong("b"),r.getLong("c"),r.getLong("d")));
        return new OverseerAnalyticsResponse(generated,new AnalyticsFiltersResponse(from,to,category,staff,area),reports,tasks,trends,categories,workloads,items,List.of());
    }
    private static double round(double n) { return Math.round(n*100)/100.0; }
    public record MapPage(List<AnalyticsMapPointResponse> points,int page,int size,boolean hasMore) {}
    public MapPage map(Instant from,Instant to,IssueCategory category,UUID staff,String area,int page,int size) {
        var p=params(from,to,category,staff,area).addValue("limit",size+1).addValue("offset",Math.multiplyExact((long)page,size));
        var points=jdbc.query("SELECT * FROM ("+cohort("reports",true)+") r ORDER BY priority_score DESC,created_at DESC,id LIMIT :limit OFFSET :offset",p,(r,n)->new AnalyticsMapPointResponse(r.getObject("id",UUID.class),r.getString("title"),IssueCategory.valueOf(r.getString("category")),ReportStatus.valueOf(r.getString("status")),r.getDouble("latitude"),r.getDouble("longitude"),r.getString("address_text"),r.getInt("priority_score"),r.getInt("upvote_count")));
        return new MapPage(points.stream().limit(size).toList(),page,size,points.size()>size);
    }
}
