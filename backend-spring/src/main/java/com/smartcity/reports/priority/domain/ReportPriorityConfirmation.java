package com.smartcity.reports.priority.domain;
import com.smartcity.reports.report.domain.Report; import com.smartcity.reports.user.domain.User; import jakarta.persistence.*; import org.hibernate.annotations.JdbcTypeCode; import java.sql.Types; import java.time.Instant; import java.util.UUID;
@Entity @Table(name="report_priority_confirmations") public class ReportPriorityConfirmation {
 @Id @GeneratedValue(strategy=GenerationType.UUID) private UUID id;
 @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="report_id",nullable=false) private Report report;
 @Column(name="system_priority_score",nullable=false) private int systemPriorityScore;
 @Enumerated(EnumType.STRING) @Column(name="system_priority_level",nullable=false) private PriorityLevel systemPriorityLevel;
 @JdbcTypeCode(Types.NUMERIC) @Column(name="system_priority_confidence",precision=5,scale=4) private Double systemPriorityConfidence;
 @Column(name="system_model_version") private String systemModelVersion;
 @Enumerated(EnumType.STRING) @Column(name="confirmed_priority_level",nullable=false) private PriorityLevel confirmedPriorityLevel;
 @Enumerated(EnumType.STRING) @Column(name="confirmation_status",nullable=false) private PriorityConfirmationStatus confirmationStatus;
 @Column(name="override_reason") private String overrideReason;
 @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="confirmed_by_user_id",nullable=false) private User confirmedBy;
 @Column(name="confirmed_at",nullable=false) private Instant confirmedAt; @Column(name="created_at",nullable=false) private Instant createdAt;
 protected ReportPriorityConfirmation(){}
 public ReportPriorityConfirmation(Report r,PriorityLevel level,PriorityConfirmationStatus status,String reason,User by,Instant now){report=r;systemPriorityScore=r.getPriorityScore();systemPriorityLevel=r.getPriorityLevel();systemPriorityConfidence=r.getPriorityConfidence();systemModelVersion=r.getPriorityModelVersion();confirmedPriorityLevel=level;confirmationStatus=status;overrideReason=reason;confirmedBy=by;confirmedAt=now;createdAt=now;}
 public Report getReport(){return report;} public int getSystemPriorityScore(){return systemPriorityScore;} public PriorityLevel getSystemPriorityLevel(){return systemPriorityLevel;} public Double getSystemPriorityConfidence(){return systemPriorityConfidence;} public String getSystemModelVersion(){return systemModelVersion;} public PriorityLevel getConfirmedPriorityLevel(){return confirmedPriorityLevel;} public PriorityConfirmationStatus getConfirmationStatus(){return confirmationStatus;} public String getOverrideReason(){return overrideReason;} public User getConfirmedBy(){return confirmedBy;} public Instant getConfirmedAt(){return confirmedAt;}
}
