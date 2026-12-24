import 'package:flutter/widgets.dart';

import '../../../l10n/app_localizations.dart';
import '../../features/auth/domain/current_user.dart';
import '../../features/reports/domain/report.dart';
import '../../features/tasks/domain/staff_task.dart';
import '../../features/tasks/domain/task.dart';
import 'app_localizations_extension.dart';

extension UserRoleLocalizations on UserRole {
  String localizedLabel(BuildContext context) {
    return switch (this) {
      UserRole.citizen => context.l10n.roleCitizen,
      UserRole.staff => context.l10n.roleStaff,
      UserRole.overseer => context.l10n.roleOverseer,
    };
  }
}

extension ReportCategoryLocalizations on ReportCategory {
  String localizedLabel(BuildContext context) => labelFor(context.l10n);

  String labelFor(AppLocalizations localizations) {
    return switch (this) {
      ReportCategory.roadDamage => localizations.reportCategoryRoadDamage,
      ReportCategory.streetLight => localizations.reportCategoryStreetLight,
      ReportCategory.garbage => localizations.reportCategoryGarbage,
      ReportCategory.waterLeak => localizations.reportCategoryWaterLeak,
      ReportCategory.drainage => localizations.reportCategoryDrainage,
      ReportCategory.trafficSign => localizations.reportCategoryTrafficSign,
      ReportCategory.treeBlockage => localizations.reportCategoryTreeBlockage,
      ReportCategory.other => localizations.reportCategoryOther,
    };
  }
}

extension ReportStatusLocalizations on ReportStatus {
  String localizedLabel(BuildContext context) {
    return switch (this) {
      ReportStatus.submitted => context.l10n.reportStatusSubmitted,
      ReportStatus.inProgress => context.l10n.reportStatusInProgress,
      ReportStatus.fixed => context.l10n.reportStatusFixed,
      ReportStatus.cancelled => context.l10n.reportStatusCancelled,
    };
  }
}

extension TaskStatusLocalizations on TaskStatus {
  String localizedLabel(BuildContext context) {
    return switch (this) {
      TaskStatus.newTask => context.l10n.taskStatusNew,
      TaskStatus.assigned => context.l10n.taskStatusAssigned,
      TaskStatus.inProgress => context.l10n.taskStatusInProgress,
      TaskStatus.done => context.l10n.taskStatusDone,
      TaskStatus.pendingReview => context.l10n.taskStatusPendingReview,
      TaskStatus.denied => context.l10n.taskStatusDenied,
      TaskStatus.approved => context.l10n.taskStatusApproved,
      TaskStatus.closed => context.l10n.taskStatusClosed,
      TaskStatus.cancelled => context.l10n.taskStatusCancelled,
    };
  }
}

extension StaffTaskStatusLocalizations on StaffTaskStatus {
  String localizedLabel(BuildContext context) {
    return switch (this) {
      StaffTaskStatus.queued => context.l10n.staffTaskStatusQueued,
      StaffTaskStatus.assigned => context.l10n.staffTaskStatusAssigned,
      StaffTaskStatus.inProgress => context.l10n.staffTaskStatusInProgress,
      StaffTaskStatus.awaitingReview =>
        context.l10n.staffTaskStatusAwaitingReview,
      StaffTaskStatus.denied => context.l10n.staffTaskStatusDenied,
      StaffTaskStatus.approved => context.l10n.staffTaskStatusApproved,
    };
  }
}

String photoReviewStatusLabel(BuildContext context, String status) =>
    switch (status) {
      'PENDING' => context.l10n.photoReviewPending,
      'RUNNING' => context.l10n.photoReviewRunning,
      'COMPLETED' => context.l10n.photoReviewCompleted,
      'FAILED' => context.l10n.photoReviewFailed,
      'DISABLED' => context.l10n.photoReviewDisabled,
      _ => context.l10n.photoReviewLegacy,
    };

String photoReviewPriorityLabel(BuildContext context, String priority) =>
    switch (priority) {
      'HIGH' => context.l10n.photoReviewHigh,
      'LOW' => context.l10n.photoReviewLow,
      _ => context.l10n.photoReviewUnassessed,
    };

String prioritySnapshotLabel(BuildContext context, int score, String state) {
  final vi = Localizations.localeOf(context).languageCode == 'vi';
  final suffix = switch (state) {
    'PENDING' =>
      vi ? 'đang tính lại; điểm hiện có' : 'recalculating; stored score',
    'FAILED' =>
      vi ? 'tính lại thất bại; điểm cũ' : 'calculation failed; previous score',
    'DISABLED' =>
      vi ? 'tính điểm đã tắt; điểm cũ' : 'scoring disabled; previous score',
    'STALE' => vi ? 'điểm cũ' : 'stale score',
    _ => '',
  };
  return '${context.l10n.priorityValue(score)}${suffix.isEmpty ? '' : ' ($suffix)'}';
}
