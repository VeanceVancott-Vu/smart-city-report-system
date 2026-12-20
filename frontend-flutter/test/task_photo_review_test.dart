import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_city_report_frontend/src/features/auth/data/token_storage.dart';
import 'package:smart_city_report_frontend/l10n/app_localizations.dart';
import 'package:smart_city_report_frontend/src/core/files/uploaded_photo_view.dart';
import 'package:smart_city_report_frontend/src/features/overseer/presentation/overseer_task_detail_screen.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/report_api_service.dart';
import 'package:smart_city_report_frontend/src/features/tasks/data/task_api_service.dart';
import 'package:smart_city_report_frontend/src/features/tasks/domain/task.dart';

void main() {
  test('task decodes current immutable submission and older rounds', () {
    final task = Task.fromJson(_taskJson());
    expect(task.status, TaskStatus.done);
    expect(task.currentSubmission!.id, 'round-2');
    expect(
      task.currentSubmission!.photos.single.afterPhotoUrl,
      '/uploads/report-after/new.jpg',
    );
    expect(
      task.submissions.last.photos.single.afterPhotoUrl,
      '/uploads/report-after/old.jpg',
    );
    expect(task.reviewRank, 0);
    expect(task.copyWith(submissions: []).reviewRank, 1);
    final legacy = _taskJson()..remove('submissions');
    expect(Task.fromJson(legacy).currentSubmission, isNull);
  });

  test(
    'review requests carry displayed submission and completion carries work attempt',
    () async {
      final calls = <String>[];
      final service = BackendTaskApiService(
        tokenStorage: _Token(),
        client: MockClient((request) async {
          calls.add(request.url.pathSegments.last);
          if (request.url.path.endsWith('/complete')) {
            expect(jsonDecode(request.body)['workAttemptId'], 'attempt-2');
          } else {
            expect(request.url.queryParameters['submissionId'], 'round-2');
          }
          return http.Response(jsonEncode(_taskJson()), 200);
        }),
      );
      await service.completeTask(
        'task-1',
        const TaskCompletionDraft(
          staffNote: 'Done',
          workAttemptId: 'attempt-2',
        ),
      );
      await service.approveTask('task-1', submissionId: 'round-2');
      await service.denyTask('task-1', 'Redo', submissionId: 'round-2');
      expect(calls, ['complete', 'approve', 'deny']);
    },
  );

  testWidgets('overseer sees the submitted image pairs and reasons', (tester) async {
    tester.view.physicalSize = const Size(800, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final service = _ReviewTaskService();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Builder(builder: (context) => Scaffold(
        body: TextButton(
          onPressed: () => Navigator.of(context).push(MaterialPageRoute(
            settings: const RouteSettings(arguments: 'task-1'),
            builder: (_) => OverseerTaskDetailScreen(
              taskApiService: service,
              reportApiService: MockReportApiService(),
            ),
          )),
          child: const Text('Open'),
        ),
      )),
    ));
    await tester.tap(find.text('Open'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Submission 2'));
    await tester.pumpAndSettle();
    expect(find.text('Waste remains'), findsOneWidget);
    expect(tester.widgetList<UploadedPhotoView>(find.byType(UploadedPhotoView))
        .map((view) => view.fileUrl), contains('/uploads/report-after/new.jpg'));
    await tester.ensureVisible(find.text('Submission 1'));
    await tester.tap(find.text('Submission 1'));
    await tester.pumpAndSettle();
    expect(tester.widgetList<UploadedPhotoView>(find.byType(UploadedPhotoView))
        .map((view) => view.fileUrl), contains('/uploads/report-after/old.jpg'));
    await tester.tap(find.byTooltip('Approve'));
    await tester.pumpAndSettle();
    expect(service.approvedSubmissionId, 'round-2');
  });
}

Map<String, dynamic> _taskJson() => {
  'id': 'task-1',
  'title': 'Clean roadside',
  'description': 'Collect waste',
  'category': 'GARBAGE',
  'status': 'DONE',
  'latitude': 16,
  'longitude': 108,
  'priorityScore': 10,
  'createdAt': '2026-12-19T00:00:00Z',
  'reportIds': ['report-1'],
  'submissions': [
    _round('round-2', 2, 'new.jpg', 'HIGH'),
    _round('round-1', 1, 'old.jpg', 'LOW'),
  ],
};

Map<String, dynamic> _round(
  String id,
  int number,
  String file,
  String priority,
) => {
  'id': id,
  'roundNumber': number,
  'submittedAt': '2026-12-19T00:00:00Z',
  'aiStatus': 'COMPLETED',
  'reviewPriority': priority,
  'photos': [
    {
      'reportId': 'report-1',
      'title': 'Waste',
      'category': 'GARBAGE',
      'description': 'Waste at roadside',
      'beforePhotoUrl': '/uploads/report-before/before.jpg',
      'afterPhotoUrl': '/uploads/report-after/$file',
      'aiStatus': 'COMPLETED',
      'reviewPriority': priority,
      'assessment': {
        'model': 'test',
        'location': {'outcome': 'PASS', 'reason': 'Same landmark'},
        'resolution': {
          'outcome': priority == 'HIGH' ? 'FAIL' : 'PASS',
          'reason': priority == 'HIGH' ? 'Waste remains' : 'Waste cleared',
        },
        'quality': {'outcome': 'PASS', 'reason': 'Clear photo'},
      },
    },
  ],
};

class _ReviewTaskService extends MockTaskApiService {
  Task task = Task.fromJson(_taskJson());
  String? approvedSubmissionId;

  @override
  Future<Task> fetchTask(String id) async => task;

  @override
  Future<Task> approveTask(String id, {String? submissionId}) async {
    approvedSubmissionId = submissionId;
    task = task.copyWith(status: TaskStatus.approved);
    return task;
  }
}

class _Token implements TokenStorage {
  @override
  Future<String?> readToken() async => 'test-token';

  @override
  Future<void> saveToken(String token) async {}

  @override
  Future<void> clearToken() async {}
}
