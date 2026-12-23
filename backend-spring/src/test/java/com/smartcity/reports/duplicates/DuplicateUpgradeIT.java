package com.smartcity.reports.duplicates;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import java.sql.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class DuplicateUpgradeIT {
    @Test void v15DataSurvivesV16OnASeparateTestDatabase()throws Exception{
        String root=System.getenv("DUPLICATE_TEST_DB_URL");
        if(!"jdbc:postgresql://127.0.0.1:55439/smart_city_duplicate_system_test".equals(root))throw new IllegalStateException("BLOCKED: marked test container required");
        String name="smart_city_duplicate_upgrade_test_"+UUID.randomUUID().toString().substring(0,8);
        try(var c=DriverManager.getConnection(root,"duplicate_test","");var s=c.createStatement();var marker=s.executeQuery("SELECT run_id FROM test_guard.environment")){
            assertThat(marker.next()).isTrue();assertThat(marker.getString(1)).isEqualTo(DuplicateHttpSystemIT.MARKER);
        }
        try(var c=DriverManager.getConnection(root,"duplicate_test","");var s=c.createStatement()){s.execute("CREATE DATABASE "+name);}
        String url="jdbc:postgresql://127.0.0.1:55439/"+name;
        Flyway.configure().dataSource(url,"duplicate_test","").target("15").load().migrate();
        UUID owner=UUID.randomUUID(),overseer=UUID.randomUUID(),staff=UUID.randomUUID(),voter=UUID.randomUUID(),task=UUID.randomUUID(),report=UUID.randomUUID();
        try(var c=DriverManager.getConnection(url,"duplicate_test","");var s=c.createStatement()){
            for(var entry:Map.of(owner,"CITIZEN",overseer,"OVERSEER",staff,"STAFF",voter,"CITIZEN").entrySet())s.executeUpdate("INSERT INTO users(id,email,full_name,role) VALUES('"+entry.getKey()+"','"+entry.getKey()+"@upgrade.fixture','Upgrade fixture','"+entry.getValue()+"')");
            s.executeUpdate("INSERT INTO tasks(id,title,description,category,status,latitude,longitude,assigned_staff_id,created_by_overseer_id) VALUES('"+task+"','Legacy T01','Upgrade fixture','ROAD_DAMAGE','IN_PROGRESS',16,108,'"+staff+"','"+overseer+"')");
            s.executeUpdate("INSERT INTO reports(id,title,description,category,status,latitude,longitude,created_by_user_id,linked_task_id,upvote_count) VALUES('"+report+"','Legacy R101','Upgrade fixture','ROAD_DAMAGE','IN_PROGRESS',16,108,'"+owner+"','"+task+"',1)");
            s.executeUpdate("INSERT INTO task_reports(task_id,report_id) VALUES('"+task+"','"+report+"')");
            s.executeUpdate("INSERT INTO task_report_assignments(id,task_id,report_id) VALUES(gen_random_uuid(),'"+task+"','"+report+"')");
            s.executeUpdate("INSERT INTO report_upvotes(report_id,user_id) VALUES('"+report+"','"+voter+"')");
        }
        var result=Flyway.configure().dataSource(url,"duplicate_test","").load().migrate();assertThat(result.migrationsExecuted).isEqualTo(1);
        Map<String,Object> evidence=new LinkedHashMap<>();evidence.put("database",name);evidence.put("report",report);evidence.put("task",task);evidence.put("migration","V15 with fixture data -> V16");
        try(var c=DriverManager.getConnection(url,"duplicate_test","");var s=c.createStatement();var r=s.executeQuery("SELECT r.status,r.upvote_count,t.membership_revision,(SELECT COUNT(*) FROM task_report_assignments WHERE report_id=r.id) assignments FROM reports r JOIN tasks t ON t.id=r.linked_task_id WHERE r.id='"+report+"'")){
            assertThat(r.next()).isTrue();assertThat(r.getString(1)).isEqualTo("IN_PROGRESS");assertThat(r.getInt(2)).isEqualTo(1);assertThat(r.getLong(3)).isZero();assertThat(r.getLong(4)).isEqualTo(1);
            evidence.put("status",r.getString(1));evidence.put("votes",r.getInt(2));evidence.put("membershipRevision",r.getLong(3));evidence.put("assignments",r.getLong(4));evidence.put("result","PASS");
        }
        java.nio.file.Files.createDirectories(DuplicateHttpSystemIT.EVIDENCE);
        DuplicateHttpSystemIT.JSON.writerWithDefaultPrettyPrinter().writeValue(DuplicateHttpSystemIT.EVIDENCE.resolve("upgrade-v15-v16.json").toFile(),evidence);
    }
}
