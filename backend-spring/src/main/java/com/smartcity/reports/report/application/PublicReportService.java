package com.smartcity.reports.report.application;

import com.smartcity.reports.user.domain.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartcity.reports.common.ResourceNotFoundException;
import java.util.*;

@Service
public class PublicReportService {
    private final JdbcTemplate jdbc;
    public PublicReportService(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    private static final String SELECT="""
        SELECT r.id,r.title,r.description,r.category,r.status,r.latitude,r.longitude,r.address_text,
          r.before_photo_url,CASE WHEN r.status='FIXED' THEN r.after_photo_url END AS after_photo_url,r.created_at,r.updated_at,r.upvote_count,
          r.created_by_user_id=? AS is_mine,
          EXISTS(SELECT 1 FROM report_upvotes v WHERE v.report_id=r.id AND v.user_id=?) AS has_confirmed
        FROM reports r
        """;
    private Map<String,Object> map(java.sql.ResultSet r,int n) throws java.sql.SQLException {
        Map<String,Object> m=new LinkedHashMap<>();
        String[][] fields={{"id","id"},{"title","title"},{"description","description"},{"category","category"},
            {"status","status"},{"latitude","latitude"},{"longitude","longitude"},{"address_text","addressText"},
            {"before_photo_url","beforePhotoUrl"},{"after_photo_url","afterPhotoUrl"},{"upvote_count","upvoteCount"}};
        for(var f:fields)m.put(f[1],r.getObject(f[0]));
        m.put("createdAt",r.getTimestamp("created_at").toInstant()); m.put("updatedAt",r.getTimestamp("updated_at").toInstant());
        m.put("isMine",r.getBoolean("is_mine")); m.put("hasConfirmed",r.getBoolean("has_confirmed"));
        boolean open=Set.of("SUBMITTED","IN_PROGRESS").contains(r.getString("status"));
        m.put("canConfirm",open&&!r.getBoolean("is_mine")); m.put("canUpvote",open&&!r.getBoolean("is_mine"));
        return m;
    }
    @Transactional(readOnly=true)
    public Map<String,Object> get(UUID id,User user) {
        var rows=jdbc.query(SELECT+" WHERE r.id=? AND (r.status IN ('SUBMITTED','IN_PROGRESS') OR r.created_by_user_id=? OR EXISTS(SELECT 1 FROM report_upvotes v WHERE v.report_id=r.id AND v.user_id=?))",
            this::map,user.getId(),user.getId(),id,user.getId(),user.getId());
        if(rows.isEmpty())throw new ResourceNotFoundException("Public report unavailable");return rows.get(0);
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> confirmed(User user,int page) {
        if(page<0)throw new IllegalArgumentException("Invalid page");
        return jdbc.query(SELECT+" WHERE EXISTS(SELECT 1 FROM report_upvotes v WHERE v.report_id=r.id AND v.user_id=?) ORDER BY r.updated_at DESC,r.id LIMIT 50 OFFSET ?",
            this::map,user.getId(),user.getId(),user.getId(),Math.multiplyExact((long)page,50));
    }
    public record Candidate(UUID id,String title,String description,String category,String status,
            double distanceMeters,java.time.Instant createdAt) {}
    @Transactional(readOnly=true)
    public List<Candidate> candidates(double lat,double lng,String category,double radius,int limit) {
        return jdbc.query("""
            SELECT id,title,description,category,status,created_at,
              ST_Distance(location::geography,ST_SetSRID(ST_MakePoint(?,?),4326)::geography) distance
            FROM reports WHERE status IN ('SUBMITTED','IN_PROGRESS')
              AND ST_DWithin(location::geography,ST_SetSRID(ST_MakePoint(?,?),4326)::geography,?)
            ORDER BY (category=?) DESC,distance,id LIMIT ?
            """,(r,n)->new Candidate(r.getObject("id",UUID.class),r.getString("title"),r.getString("description"),
              r.getString("category"),r.getString("status"),r.getDouble("distance"),r.getTimestamp("created_at").toInstant()),lng,lat,lng,lat,radius,category,limit);
    }
}
