import 'dart:convert';
import 'dart:async';
import 'package:flutter/services.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_city_report_frontend/l10n/app_localizations.dart';
import 'package:smart_city_report_frontend/src/features/auth/data/token_storage.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/duplicate_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/report_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/domain/report.dart';
import 'package:smart_city_report_frontend/src/features/reports/presentation/citizen_report_form.dart';
import 'package:smart_city_report_frontend/src/features/tasks/domain/task.dart';

class Tokens implements TokenStorage {
  @override
  Future<String?> readToken() async => 'test';
  @override
  Future<void> saveToken(String value) async {}
  @override
  Future<void> clearToken() async {}
}

void main() {
  test(
    'request identity is separate from report content and membership versions remain optional for old data',
    () {
      final a = DuplicateApiService.requestKey(),
          b = DuplicateApiService.requestKey();
      expect(a, isNot(b));
      expect(
        a,
        matches(
          RegExp(
            r'^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$',
          ),
        ),
      );
      const draft = ReportDraft(
        title: 'Nắp ga',
        description: 'Vỡ',
        category: ReportCategory.drainage,
        latitude: 16,
        longitude: 108,
        addressText: null,
        beforePhotoUrl: '/uploads/report-before/a.jpg',
        anonymous: true,
      );
      expect(draft.checked('check', a).toCreateJson()['requestKey'], a);
      expect(draft.checked('check', a).toCreateJson()['checkId'], 'check');
      expect(
        const TaskCompletionDraft(
          staffNote: null,
          expectedMembershipRevision: 4,
        ).toJson()['expectedMembershipRevision'],
        4,
      );
      expect(ReportStatus.inProgress.canUpvote, isTrue);
    },
  );
  test('check sends draft once and preserves unavailable status', () async {
    var calls = 0;
    final api = DuplicateApiService(
      tokenStorage: Tokens(),
      client: MockClient((r) async {
        calls++;
        expect(r.method, 'POST');
        expect(jsonDecode(r.body)['draftRevision'], 3);
        return http.Response('{"status":"UNAVAILABLE","suggestions":[]}', 200);
      }),
    );
    final result = await api.call(
      '/api/reports/duplicate-checks',
      body: {
        'draft': {'title': 'Test'},
        'draftRevision': 3,
      },
    );
    expect(result['status'], 'UNAVAILABLE');
    expect(calls, 1);
  });
  testWidgets(
    'disabled feature submits with retry key and stale draft generations are discarded',
    (tester) async {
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
                'name': 'picked.jpg',
                'path': null,
                'bytes': Uint8List.fromList([255, 216, 255]),
                'size': 3,
                'identifier': null,
              },
            ],
          );
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(
            paths,
            (call) async => '.dart_tool/test-cache',
          );
      addTearDown(
        () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(picker, null),
      );
      addTearDown(
        () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(paths, null),
      );
      var calls = 0;
      bool enabled = false;
      final pending = Completer<http.Response>();
      final api = DuplicateApiService(
        tokenStorage: Tokens(),
        client: MockClient((r) async {
          calls++;
          if (r.url.path.endsWith('duplicate-checks')) return pending.future;
          return http.Response(jsonEncode({'enabled': enabled}), 200);
        }),
      );
      ReportDraft? sent;
      await tester.pumpWidget(
        MaterialApp(
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          supportedLocales: AppLocalizations.supportedLocales,
          home: Scaffold(
            body: CitizenReportForm(
              submitLabel: 'Send',
              reportApiService: MockReportApiService(),
              duplicateApi: api,
              onSubmit: (draft) async {
                sent = draft;
              },
              onUploadBeforePhoto:
                  ({required filename, required bytes}) async =>
                      '/uploads/report-before/a.jpg',
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('report_photo_upload')));
      await tester.pumpAndSettle();
      await tester.enterText(
        find.byKey(const Key('report_title_field')),
        'Drain',
      );
      await tester.enterText(
        find.byKey(const Key('report_description_field')),
        'Broken drain cover',
      );
      tester
          .widget<FilledButton>(find.byKey(const Key('report_submit_button')))
          .onPressed!();
      await tester.pumpAndSettle();
      expect(sent, isNotNull);
      expect(sent!.requestKey, isNotNull);
      expect(sent!.checkId, isNull);
      expect(calls, 1);
      enabled = true;
      sent = null;
      final title = find.byKey(const Key('report_title_field'));
      await tester.enterText(title, 'Changed draft');
      tester
          .widget<FilledButton>(find.byKey(const Key('report_submit_button')))
          .onPressed!();
      await tester.pump();
      // Even changing back to the same text must invalidate the older generation.
      await tester.enterText(title, 'Another incident');
      await tester.enterText(title, 'Changed draft');
      pending.complete(
        http.Response('{"status":"NO_MATCH","suggestions":[]}', 200),
      );
      await tester.pumpAndSettle();
      expect(sent, isNull);
      expect(calls, 3);
      expect(
        tester.widget<TextFormField>(title).controller!.text,
        'Changed draft',
      );
    },
  );
}
