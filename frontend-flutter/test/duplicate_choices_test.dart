// Widget tests with fake HTTP responses. These are not backend/database E2E.
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_city_report_frontend/l10n/app_localizations.dart';
import 'package:smart_city_report_frontend/src/features/auth/data/token_storage.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/duplicate_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/report_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/presentation/citizen_report_form.dart';

class _Tokens implements TokenStorage {
  @override
  Future<String?> readToken() async => 'fixture-token';
  @override
  Future<void> saveToken(String token) async {}
  @override
  Future<void> clearToken() async {}
}

class _State {
  _State({this.confirmed = false, this.failUpload = false});
  bool confirmed, failUpload;
  int votes = 0, posts = 0, deletes = 0, uploads = 0, checks = 0;
  Map<String, dynamic>? sent;
  final messenger = GlobalKey<ScaffoldMessengerState>();
  static const id = '11111111-1111-4111-8111-111111111111';
  static const check = '22222222-2222-4222-8222-222222222222';
  Map<String, dynamic> report() => {
    'id': id,
    'title': 'Ổ gà số 20',
    'description': 'Mặt đường bị hỏng',
    'category': 'ROAD_DAMAGE',
    'status': 'IN_PROGRESS',
    'latitude': 16.0544,
    'longitude': 108.2022,
    'addressText': '20 Nguyễn Huệ',
    'beforePhotoUrl': '/uploads/report-before/public.jpg',
    'afterPhotoUrl': null,
    'createdAt': '2026-12-22T01:00:00Z',
    'updatedAt': '2026-12-22T01:00:00Z',
    'isMine': false,
    'hasConfirmed': confirmed,
    'canConfirm': true,
    'canUpvote': true,
  };
  Future<http.Response> respond(http.Request request) async {
    Object result;
    switch (request.url.path) {
      case '/api/files/report-before':
        uploads++;
        if (failUpload && uploads == 1)
          return http.Response('{"message":"Normalization unavailable"}', 503);
        result = {'fileUrl': '/uploads/report-before/own.jpg'};
      case '/api/reports/duplicate-capabilities':
        result = {'enabled': true};
      case '/api/reports/duplicate-checks':
        checks++;
        result = {
          'status': 'MATCHES',
          'checkId': check,
          'truncated': false,
          'suggestions': [
            {'report': report(), 'reason': 'Fixture cùng sự cố'},
          ],
        };
      case '/api/reports/$id/upvote':
        if (request.method == 'DELETE') {
          deletes++;
          confirmed = false;
        } else {
          if (!confirmed) votes++;
          confirmed = true;
        }
        result = {
          'id': id,
          'upvoteCount': 1,
          'priorityScore': 7,
          'hasUpvoted': confirmed,
        };
      case '/api/reports':
        posts++;
        sent = Map<String, dynamic>.from(jsonDecode(request.body) as Map);
        result = {
          ...report(),
          'id': '33333333-3333-4333-8333-333333333333',
          'status': 'SUBMITTED',
          'isMine': true,
        };
      default:
        throw StateError(
          'Unexpected fake HTTP route ${request.method} ${request.url.path}',
        );
    }
    return http.Response(
      jsonEncode(result),
      request.url.path == '/api/reports' ? 201 : 200,
      headers: {'content-type': 'application/json; charset=utf-8'},
    );
  }
}

Future<void> mount(WidgetTester tester, _State state) async {
  tester.view.physicalSize = const Size(1200, 2400);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  const picker = MethodChannel('miguelruivo.flutter.plugins.filepicker');
  const paths = MethodChannel('plugins.flutter.io/path_provider');
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(
        picker,
        (call) async => [
          {
            'name': 'fixture.jpg',
            'path': null,
            'bytes': Uint8List.fromList([255, 216, 255]),
            'size': 3,
            'identifier': null,
          },
        ],
      );
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(paths, (call) async => '.dart_tool/test-cache');
  addTearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(picker, null),
  );
  addTearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(paths, null),
  );
  final client = MockClient(state.respond);
  final reports = BackendReportApiService(
    tokenStorage: _Tokens(),
    client: client,
  );
  final duplicate = DuplicateApiService(
    tokenStorage: _Tokens(),
    client: client,
  );
  await tester.pumpWidget(
    MaterialApp(
      scaffoldMessengerKey: state.messenger,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      initialRoute: '/form',
      routes: {
        '/': (_) => const Scaffold(body: Text('Dashboard')),
        '/form': (_) => Scaffold(
          body: Builder(
            builder: (context) => CitizenReportForm(
              submitLabel: 'Send',
              reportApiService: reports,
              duplicateApi: duplicate,
              onUploadBeforePhoto: reports.uploadBeforePhoto,
              onSubmit: (draft) async {
                await reports.createReport(draft);
                if (context.mounted) Navigator.of(context).pop(true);
              },
            ),
          ),
        ),
      },
    ),
  );
  await tester.pumpAndSettle();
  await tester.enterText(
    find.byKey(const Key('report_title_field')),
    'Ổ gà trước số 20',
  );
  await tester.enterText(
    find.byKey(const Key('report_description_field')),
    'Mặt đường có hố sâu, gây nguy hiểm cho xe máy',
  );
  await tester.tap(find.byKey(const Key('report_photo_upload')));
  await tester.pumpAndSettle();
}

Future<void> submit(WidgetTester tester) async {
  await tester.runAsync(() async {
    tester
        .widget<FilledButton>(find.byKey(const Key('report_submit_button')))
        .onPressed!();
    await Future<void>.delayed(const Duration(milliseconds: 100));
  });
  // The form intentionally keeps a loading animation while its choice dialog is open.
  // Wait for dialog frames, not for every animation to stop before the user chooses.
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 500));
}

Future<void> choose(WidgetTester tester, String label) async {
  await tester.runAsync(() async {
    tester
        .widget<FilledButton>(find.widgetWithText(FilledButton, label))
        .onPressed!();
    await Future<void>.delayed(const Duration(milliseconds: 150));
  });
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 500));
}

Future<void> drainFeedback(WidgetTester tester, _State state) async {
  // HTTP fake work runs in runAsync; cancel its real-time snackbar timer before
  // the next test disposes the messenger. Do not swallow framework exceptions.
  state.messenger.currentState?.clearSnackBars();
  await tester.pumpAndSettle();
  await tester.runAsync(
    () => Future<void>.delayed(const Duration(milliseconds: 100)),
  );
  await tester.pumpAndSettle();
}

void main() {
  for (final confirmed in [false, true]) {
    testWidgets(
      'confirm existing report keeps one vote; previously confirmed=$confirmed',
      (tester) async {
        final state = _State(confirmed: confirmed);
        await mount(tester, state);
        await submit(tester);
        expect(
          find.text('Có thể là cùng sự cố'),
          findsOneWidget,
          reason:
              'checks=${state.checks}, uploads=${state.uploads}; visible=${tester.widgetList<Text>(find.byType(Text)).map((t) => t.data).toList()}',
        );
        await choose(
          tester,
          confirmed ? 'Đã xác nhận — tôi cũng thấy' : 'Tôi cũng thấy',
        );
        expect(find.text('Dashboard'), findsOneWidget);
        expect(state.confirmed, isTrue);
        expect(state.votes, confirmed ? 0 : 1);
        expect(state.deletes, 0);
        expect(state.posts, 0);
        await drainFeedback(tester, state);
      },
    );
  }
  testWidgets(
    'send separate issue creates a report with check and request key without voting',
    (tester) async {
      final state = _State();
      await mount(tester, state);
      await submit(tester);
      await choose(tester, 'Đây là sự cố khác');
      expect(find.text('Dashboard'), findsOneWidget);
      expect(state.posts, 1);
      expect(state.votes, 0);
      expect(state.deletes, 0);
      expect(state.sent!['checkId'], _State.check);
      expect(state.sent!['requestKey'], isNotEmpty);
      expect(state.sent!['beforePhotoUrl'], '/uploads/report-before/own.jpg');
      await drainFeedback(tester, state);
    },
  );
  testWidgets(
    'normalization failure retains text and requires retry before checking duplicates',
    (tester) async {
      final state = _State(failUpload: true);
      await mount(tester, state);
      expect(find.textContaining('Normalization unavailable'), findsWidgets);
      expect(
        tester
            .widget<TextFormField>(find.byKey(const Key('report_title_field')))
            .controller!
            .text,
        'Ổ gà trước số 20',
      );
      await submit(tester);
      expect(state.checks, 0);
      expect(state.posts, 0);
      await tester.tap(find.byKey(const Key('report_photo_upload')));
      await tester.pumpAndSettle();
      expect(state.uploads, 2);
      expect(state.posts, 0);
      expect(
        tester
            .widget<TextFormField>(
              find.byKey(const Key('report_description_field')),
            )
            .controller!
            .text,
        contains('hố sâu'),
      );
      await drainFeedback(tester, state);
    },
  );
}
