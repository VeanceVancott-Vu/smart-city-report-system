import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_city_report_frontend/l10n/app_localizations.dart';
import 'package:smart_city_report_frontend/src/features/overseer/presentation/overseer_report_dashboard_screen.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/report_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/domain/report.dart';

void main() {
  testWidgets(
    'defaults to newest creation time rather than priority or update time',
    (tester) async {
      await _pumpDashboard(tester);
      expect(_visibleTitles(tester), [
        'New pothole',
        'Broken lamp',
        'Old pothole',
      ]);

      await _chooseSort(tester, 'Highest priority');
      expect(_visibleTitles(tester), [
        'Old pothole',
        'Broken lamp',
        'New pothole',
      ]);

      await _chooseSort(tester, 'Oldest first');
      expect(_visibleTitles(tester), [
        'Old pothole',
        'Broken lamp',
        'New pothole',
      ]);

      await _chooseSort(tester, 'Newest first');
      expect(_visibleTitles(tester), [
        'New pothole',
        'Broken lamp',
        'Old pothole',
      ]);
    },
  );

  for (final entry in <String, String>{
    '  NEW POTHOLE  ': 'New pothole',
    'exposed wiring': 'Broken lamp',
    'Nguyễn Huệ': 'Old pothole',
    'street light': 'Broken lamp',
    'nguyen hue': 'Old pothole',
    'wiring broken': 'Broken lamp',
    'den duong': 'Broken lamp',
    'STREET---LIGHT': 'Broken lamp',
  }.entries) {
    testWidgets(
      'searches title, description, address and category: ${entry.key}',
      (tester) async {
        final service = await _pumpDashboard(tester);
        await tester.enterText(find.byType(TextField), entry.key);
        await tester.pumpAndSettle();
        expect(_visibleTitles(tester), [entry.value]);
        expect(service.fetchCount, 1);

        await tester.tap(find.byTooltip('Clear search'));
        await tester.pumpAndSettle();
        expect(_visibleTitles(tester), [
          'New pothole',
          'Broken lamp',
          'Old pothole',
        ]);
      },
    );
  }

  testWidgets(
    'combines category, query and cancelled filter and clears filters',
    (tester) async {
      await _pumpDashboard(tester);
      await _chooseCategory(tester, 'Road damage');
      expect(_visibleTitles(tester), ['New pothole', 'Old pothole']);

      await tester.enterText(find.byType(TextField), 'pothole');
      await tester.tap(find.byType(Switch));
      await tester.pumpAndSettle();
      expect(_visibleTitles(tester), [
        'Cancelled pothole',
        'New pothole',
        'Old pothole',
      ]);

      await _chooseCategory(tester, 'All categories');
      expect(_visibleTitles(tester), [
        'Cancelled pothole',
        'New pothole',
        'Old pothole',
      ]);

      await tester.enterText(find.byType(TextField), 'no matching issue');
      await tester.pumpAndSettle();
      expect(find.text('No matching reports'), findsOneWidget);
      expect(find.byType(GridView), findsNothing);

      await tester.tap(find.text('Clear filters'));
      await tester.pumpAndSettle();
      expect(_visibleTitles(tester), [
        'New pothole',
        'Broken lamp',
        'Old pothole',
      ]);
      expect(
        tester.widget<TextField>(find.byType(TextField)).controller!.text,
        '',
      );
      expect(tester.widget<Switch>(find.byType(Switch)).value, isFalse);
    },
  );

  testWidgets(
    'combines report title and issue name, requiring every search term',
    (tester) async {
      await _pumpDashboard(tester);
      await tester.enterText(find.byType(TextField), 'lamp den duong');
      await tester.pumpAndSettle();
      expect(_visibleTitles(tester), ['Broken lamp']);

      await tester.enterText(find.byType(TextField), 'lamp pothole');
      await tester.pumpAndSettle();
      expect(find.text('No matching reports'), findsOneWidget);
    },
  );

  for (final locale in ['en', 'vi']) {
    testWidgets(
      'finds a Vietnamese report title with accents or without: $locale',
      (tester) async {
        const title = 'Mặt đường hư hỏng tại Nguyễn Huệ';
        await _pumpDashboard(
          tester,
          locale: locale,
          reports: [
            _report(
              0,
              ReportCategory.roadDamage,
              null,
              'Needs repair',
            ).copyWith(title: title),
          ],
        );
        for (final query in [
          'mat duong hu hong',
          'HU HONG MAT DUONG',
          'mặt đường',
        ]) {
          await tester.enterText(find.byType(TextField), query);
          await tester.pumpAndSettle();
          expect(find.text(title), findsOneWidget);
        }
      },
    );
  }

  for (final entry in <ReportCategory, String>{
    ReportCategory.roadDamage: 'duong hu hong',
    ReportCategory.streetLight: 'den duong',
    ReportCategory.garbage: 'rac thai',
    ReportCategory.waterLeak: 'ro ri nuoc',
    ReportCategory.drainage: 'thoat nuoc',
    ReportCategory.trafficSign: 'bien bao giao thong',
    ReportCategory.treeBlockage: 'cay chan duong',
    ReportCategory.other: 'khac',
  }.entries) {
    testWidgets(
      'finds Vietnamese issue names in English UI: ${entry.key.name}',
      (tester) async {
        await _pumpDashboard(
          tester,
          reports: [_report(0, entry.key, null, 'Needs repair')],
        );
        await tester.enterText(find.byType(TextField), entry.value);
        await tester.pumpAndSettle();
        expect(_visibleTitles(tester), ['Old pothole']);
      },
    );
  }

  testWidgets('keeps search, category and sort when reports are refreshed', (
    tester,
  ) async {
    final service = await _pumpDashboard(tester);
    await _chooseCategory(tester, 'Road damage');
    await _chooseSort(tester, 'Oldest first');
    await tester.enterText(find.byType(TextField), 'pothole');
    await tester.pumpAndSettle();

    final state = tester.state<OverseerReportDashboardScreenState>(
      find.byType(OverseerReportDashboardScreen),
    );
    await state.reload();
    await tester.pumpAndSettle();
    expect(service.fetchCount, 2);
    expect(_visibleTitles(tester), ['Old pothole', 'New pothole']);
  });

  testWidgets('Vietnamese search and filters fit a mobile screen', (
    tester,
  ) async {
    await _pumpDashboard(tester, size: const Size(360, 800), locale: 'vi');
    expect(tester.takeException(), isNull);
    await tester.enterText(find.byType(TextField), 'đèn đường');
    await tester.pumpAndSettle();
    expect(find.text('Broken lamp'), findsOneWidget);
    expect(find.text('New pothole'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('keeps selected reports available while searching', (
    tester,
  ) async {
    await _pumpDashboard(tester);
    await tester.tap(find.byType(Checkbox).first);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'lamp');
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('Clear search'));
    await tester.pumpAndSettle();
    expect(tester.widget<Checkbox>(find.byType(Checkbox).first).value, isTrue);
  });

  testWidgets('search remains usable with the mobile keyboard open', (
    tester,
  ) async {
    await _pumpDashboard(tester, size: const Size(360, 800), locale: 'vi');
    tester.view.viewInsets = const FakeViewPadding(bottom: 300);
    addTearDown(tester.view.resetViewInsets);
    await tester.enterText(find.byType(TextField), 'wiring');
    await tester.pumpAndSettle();
    expect(find.text('Broken lamp'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}

Future<_ReportService> _pumpDashboard(
  WidgetTester tester, {
  Size size = const Size(1280, 1000),
  String locale = 'en',
  List<Report>? reports,
}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  final service = _ReportService(reports);
  await tester.pumpWidget(
    MaterialApp(
      locale: Locale(locale),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        appBar: AppBar(title: const Text('Reports')),
        bottomNavigationBar: const SizedBox(height: 80),
        body: SafeArea(
          child: OverseerReportDashboardScreen(reportApiService: service),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
  return service;
}

Future<void> _chooseCategory(WidgetTester tester, String label) async {
  await tester.tap(find.byKey(const ValueKey('overseer-report-category')));
  await tester.pumpAndSettle();
  await tester.tap(find.text(label).last);
  await tester.pumpAndSettle();
}

Future<void> _chooseSort(WidgetTester tester, String label) async {
  await tester.tap(find.byKey(const ValueKey('overseer-report-sort')));
  await tester.pumpAndSettle();
  await tester.tap(find.text(label).last);
  await tester.pumpAndSettle();
}

List<String> _visibleTitles(WidgetTester tester) => tester
    .widgetList<Text>(
      find.descendant(of: find.byType(GridView), matching: find.byType(Text)),
    )
    .map((text) => text.data)
    .whereType<String>()
    .where((text) => _titles.contains(text))
    .toList();

const _titles = [
  'Old pothole',
  'Broken lamp',
  'New pothole',
  'Cancelled pothole',
];

class _ReportService extends MockReportApiService {
  _ReportService(this.reports);

  final List<Report>? reports;
  int fetchCount = 0;

  @override
  Future<List<Report>> fetchReports() async {
    fetchCount++;
    if (reports != null) return List.unmodifiable(reports!);
    // Deliberately return priority order, as the existing API does for Overseer.
    return List.unmodifiable([
      _report(0, ReportCategory.roadDamage, 'Near Nguyễn Huệ', 'Deep hole'),
      _report(1, ReportCategory.streetLight, null, 'Exposed wiring'),
      _report(2, ReportCategory.roadDamage, 'Lê Lợi', 'Small hole'),
      _report(
        3,
        ReportCategory.roadDamage,
        null,
        'Duplicate issue',
        status: ReportStatus.cancelled,
      ),
    ]);
  }
}

Report _report(
  int index,
  ReportCategory category,
  String? address,
  String description, {
  ReportStatus status = ReportStatus.submitted,
}) => Report(
  id: 'report-$index',
  title: _titles[index],
  description: description,
  category: category,
  status: status,
  latitude: 10.76,
  longitude: 106.66,
  addressText: address,
  beforePhotoUrl: null,
  anonymous: true,
  upvoteCount: 0,
  priorityScore: 100 - index * 10,
  createdAt: DateTime.utc(2026, 12, 20 + index),
  updatedAt: DateTime.utc(2026, 12, 28 - index),
  createdBy: null,
);
