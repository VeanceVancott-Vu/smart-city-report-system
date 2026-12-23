import '../../reports/domain/report.dart';

enum TaskStatus {
  newTask('NEW', 'New'),
  assigned('ASSIGNED', 'Assigned'),
  inProgress('IN_PROGRESS', 'In progress'),
  done('DONE', 'Done'),
  pendingReview('PENDING_REVIEW', 'Pending review'),
  denied('DENIED', 'Denied'),
  approved('APPROVED', 'Approved'),
  closed('CLOSED', 'Closed'),
  cancelled('CANCELLED', 'Cancelled');

  const TaskStatus(this.wireName, this.label);

  final String wireName;
  final String label;

  bool get canAssign => this == TaskStatus.newTask;

  bool get canEdit => this == TaskStatus.newTask || this == TaskStatus.assigned;

  bool get canApprove =>
      this == TaskStatus.done || this == TaskStatus.pendingReview;

  bool get canDeny => canApprove;

  bool get canClose => this == TaskStatus.approved;

  bool get canDelete =>
      this == TaskStatus.newTask ||
      this == TaskStatus.assigned ||
      this == TaskStatus.inProgress;

  bool get needsReviewComparison =>
      this == TaskStatus.done || this == TaskStatus.pendingReview;

  bool get canCancel =>
      this == TaskStatus.newTask ||
      this == TaskStatus.assigned ||
      this == TaskStatus.inProgress ||
      this == TaskStatus.denied;

  bool get canStart => this == TaskStatus.assigned || this == TaskStatus.denied;

  bool get canComplete => this == TaskStatus.inProgress;

  static TaskStatus fromJson(String value) {
    return TaskStatus.values.firstWhere(
      (status) => status.wireName == value,
      orElse: () => TaskStatus.newTask,
    );
  }
}

class Task {
  const Task({
    required this.id,
    required this.title,
    required this.description,
    required this.category,
    required this.status,
    required this.latitude,
    required this.longitude,
    required this.addressText,
    required this.priorityScore,
    required this.assignedStaff,
    required this.createdByOverseer,
    required this.staffNote,
    required this.aiConfidenceScore,
    required this.aiDecision,
    required this.startedAt,
    required this.submittedAt,
    required this.reviewedAt,
    required this.closedAt,
    required this.createdAt,
    required this.updatedAt,
    required this.reportIds,
    this.denialReason,
    this.workAttemptId,
    this.submissions = const [],
    this.canDelete = false,
    this.assignmentHistory = const [],
    this.membershipRevision,
  });

  final String id;
  final String title;
  final String description;
  final ReportCategory category;
  final TaskStatus status;
  final double latitude;
  final double longitude;
  final String? addressText;
  final int priorityScore;
  final ReportUserSummary? assignedStaff;
  final ReportUserSummary? createdByOverseer;
  final String? staffNote;
  final double? aiConfidenceScore;
  final String? aiDecision;
  final DateTime? startedAt;
  final DateTime? submittedAt;
  final DateTime? reviewedAt;
  final DateTime? closedAt;
  final DateTime createdAt;
  final DateTime updatedAt;
  final List<String> reportIds;
  final String? denialReason;
  final String? workAttemptId;
  final List<TaskSubmission> submissions;
  final bool canDelete;
  final List<Map<String, dynamic>> assignmentHistory;
  final int? membershipRevision;

  TaskSubmission? get currentSubmission =>
      submissions.isEmpty ? null : submissions.first;

  int get reviewRank => !status.canApprove
      ? 3
      : switch (currentSubmission?.reviewPriority) {
          'HIGH' => 0,
          'LOW' => 2,
          _ => 1,
        };

  String get locationLabel {
    final address = addressText?.trim();
    if (address != null && address.isNotEmpty) {
      return address;
    }
    return '${latitude.toStringAsFixed(4)}, ${longitude.toStringAsFixed(4)}';
  }

  factory Task.fromJson(Map<String, dynamic> json) {
    return Task(
      id: json['id'] as String,
      title: json['title'] as String,
      description: json['description'] as String,
      category: ReportCategory.fromJson(json['category'] as String),
      status: TaskStatus.fromJson(json['status'] as String),
      latitude: (json['latitude'] as num).toDouble(),
      longitude: (json['longitude'] as num).toDouble(),
      addressText: json['addressText'] as String?,
      priorityScore: json['priorityScore'] as int? ?? 0,
      assignedStaff: _userSummary(json['assignedStaff']),
      createdByOverseer: _userSummary(json['createdByOverseer']),
      staffNote: json['staffNote'] as String?,

      aiConfidenceScore: (json['aiConfidenceScore'] as num?)?.toDouble(),
      aiDecision: json['aiDecision'] as String?,
      startedAt: _dateTime(json['startedAt']),
      submittedAt: _dateTime(json['submittedAt']),
      reviewedAt: _dateTime(json['reviewedAt']),
      closedAt: _dateTime(json['closedAt']),
      createdAt: _dateTime(json['createdAt']) ?? DateTime.now(),
      updatedAt: _dateTime(json['updatedAt']) ?? DateTime.now(),
      reportIds: (json['reportIds'] as List<dynamic>? ?? const <dynamic>[])
          .map((id) => id as String)
          .toList(growable: false),
      denialReason: json['denialReason'] as String?,
      workAttemptId: json['workAttemptId'] as String?,
      membershipRevision: json['membershipRevision'] as int?,
      canDelete: json['canDelete'] as bool? ?? false,
      assignmentHistory: (json['assignmentHistory'] as List<dynamic>? ?? [])
          .map((e) => e as Map<String, dynamic>)
          .toList(),
      submissions: (json['submissions'] as List<dynamic>? ?? const [])
          .map((item) => TaskSubmission.fromJson(item as Map<String, dynamic>))
          .toList(growable: false),
    );
  }

  Task copyWith({
    String? id,
    String? title,
    String? description,
    ReportCategory? category,
    TaskStatus? status,
    double? latitude,
    double? longitude,
    String? addressText,
    int? priorityScore,
    ReportUserSummary? assignedStaff,
    ReportUserSummary? createdByOverseer,
    String? staffNote,
    double? aiConfidenceScore,
    String? aiDecision,
    DateTime? startedAt,
    DateTime? submittedAt,
    DateTime? reviewedAt,
    DateTime? closedAt,
    DateTime? createdAt,
    DateTime? updatedAt,
    List<String>? reportIds,
    String? denialReason,
    String? workAttemptId,
    List<TaskSubmission>? submissions,
  }) {
    return Task(
      id: id ?? this.id,
      title: title ?? this.title,
      description: description ?? this.description,
      category: category ?? this.category,
      status: status ?? this.status,
      latitude: latitude ?? this.latitude,
      longitude: longitude ?? this.longitude,
      addressText: addressText ?? this.addressText,
      priorityScore: priorityScore ?? this.priorityScore,
      assignedStaff: assignedStaff ?? this.assignedStaff,
      createdByOverseer: createdByOverseer ?? this.createdByOverseer,
      staffNote: staffNote ?? this.staffNote,
      aiConfidenceScore: aiConfidenceScore ?? this.aiConfidenceScore,
      aiDecision: aiDecision ?? this.aiDecision,
      startedAt: startedAt ?? this.startedAt,
      submittedAt: submittedAt ?? this.submittedAt,
      reviewedAt: reviewedAt ?? this.reviewedAt,
      closedAt: closedAt ?? this.closedAt,
      createdAt: createdAt ?? this.createdAt,
      updatedAt: updatedAt ?? this.updatedAt,
      reportIds: reportIds ?? this.reportIds,
      denialReason: denialReason ?? this.denialReason,
      workAttemptId: workAttemptId ?? this.workAttemptId,
      submissions: submissions ?? this.submissions,
      canDelete: canDelete,
      assignmentHistory: assignmentHistory,
      membershipRevision: membershipRevision,
    );
  }
}

class TaskDraft {
  const TaskDraft({
    required this.title,
    required this.description,
    required this.category,
    required this.latitude,
    required this.longitude,
    required this.addressText,
    required this.priorityScore,
    required this.assignedStaffId,
    required this.staffNote,
    required this.reportIds,
    this.expectedMembershipRevision,
  });

  final String title;
  final String description;
  final ReportCategory category;
  final double latitude;
  final double longitude;
  final String? addressText;
  final int priorityScore;
  final String? assignedStaffId;
  final String? staffNote;
  final List<String> reportIds;
  final int? expectedMembershipRevision;

  Map<String, Object?> toCreateJson() {
    return <String, Object?>{
      'title': title,
      'description': description,
      'category': category.wireName,
      'latitude': latitude,
      'longitude': longitude,
      'addressText': addressText,
      'priorityScore': priorityScore,
      'assignedStaffId': assignedStaffId,
      'reportIds': reportIds,
    };
  }

  Map<String, Object?> toUpdateJson() {
    return <String, Object?>{
      'title': title,
      'description': description,
      'category': category.wireName,
      'latitude': latitude,
      'longitude': longitude,
      'addressText': addressText,
      'priorityScore': priorityScore,
      'staffNote': staffNote,
      'expectedMembershipRevision': expectedMembershipRevision,
      'reportIds': reportIds,
    };
  }
}

class TaskCompletionDraft {
  const TaskCompletionDraft({
    required this.staffNote,
    this.workAttemptId,
    this.expectedMembershipRevision,
  });

  final String? staffNote;
  final String? workAttemptId;
  final int? expectedMembershipRevision;

  Map<String, Object?> toJson() {
    return <String, Object?>{
      'staffNote': staffNote,
      'workAttemptId': workAttemptId,
      'expectedMembershipRevision': expectedMembershipRevision,
    };
  }
}

class TaskSubmission {
  const TaskSubmission({
    required this.id,
    required this.roundNumber,
    required this.submittedAt,
    required this.aiStatus,
    required this.reviewPriority,
    required this.photos,
    this.denialReason,
    this.staffNote,
    this.reviewDecision,
    this.reviewedBy,
    this.reviewedAt,
  });

  final String id;
  final int roundNumber;
  final DateTime submittedAt;
  final String aiStatus;
  final String reviewPriority;
  final List<SubmissionPhotoPair> photos;
  final String? denialReason;
  final String? staffNote;
  final String? reviewDecision;
  final String? reviewedBy;
  final DateTime? reviewedAt;

  factory TaskSubmission.fromJson(Map<String, dynamic> json) => TaskSubmission(
    id: json['id'] as String,
    roundNumber: json['roundNumber'] as int,
    submittedAt: DateTime.parse(json['submittedAt'] as String),
    aiStatus: json['aiStatus'] as String,
    reviewPriority: json['reviewPriority'] as String,
    denialReason: json['denialReason'] as String?,
    staffNote: json['staffNote'] as String?,
    reviewDecision: json['reviewDecision'] as String?,
    reviewedBy: json['reviewedBy'] as String?,
    reviewedAt: DateTime.tryParse(json['reviewedAt'] as String? ?? ''),
    photos: (json['photos'] as List<dynamic>)
        .map(
          (item) => SubmissionPhotoPair.fromJson(item as Map<String, dynamic>),
        )
        .toList(growable: false),
  );
}

class SubmissionPhotoPair {
  const SubmissionPhotoPair({
    required this.reportId,
    required this.title,
    required this.category,
    required this.description,
    required this.beforePhotoUrl,
    required this.afterPhotoUrl,
    required this.aiStatus,
    this.reviewPriority,
    this.assessment,
    this.errorMessage,
  });

  final String reportId;
  final String title;
  final ReportCategory category;
  final String description;
  final String? beforePhotoUrl;
  final String afterPhotoUrl;
  final String aiStatus;
  final String? reviewPriority;
  final Map<String, dynamic>? assessment;
  final String? errorMessage;

  factory SubmissionPhotoPair.fromJson(Map<String, dynamic> json) =>
      SubmissionPhotoPair(
        reportId: json['reportId'] as String,
        title: json['title'] as String,
        category: ReportCategory.fromJson(json['category'] as String),
        description: json['description'] as String,
        beforePhotoUrl: json['beforePhotoUrl'] as String?,
        afterPhotoUrl: json['afterPhotoUrl'] as String,
        aiStatus: json['aiStatus'] as String,
        reviewPriority: json['reviewPriority'] as String?,
        assessment: json['assessment'] as Map<String, dynamic>?,
        errorMessage: json['errorMessage'] as String?,
      );
}

ReportUserSummary? _userSummary(Object? value) {
  if (value is Map<String, dynamic>) {
    return ReportUserSummary.fromJson(value);
  }
  return null;
}

DateTime? _dateTime(Object? value) {
  if (value is String && value.isNotEmpty) {
    return DateTime.parse(value);
  }
  return null;
}
