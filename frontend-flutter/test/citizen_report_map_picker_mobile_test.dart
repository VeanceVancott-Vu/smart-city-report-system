import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_city_report_frontend/l10n/app_localizations.dart';
import 'package:smart_city_report_frontend/src/core/location/geocoding_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/report_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/domain/report.dart';
import 'package:smart_city_report_frontend/src/features/reports/presentation/citizen_report_map_picker.dart';

void main() {
  testWidgets(
    'house address editor and confirmation fit with a mobile keyboard',
    (tester) async {
      await _openPicker(tester, _ControlledGeocodingService());
      tester.view.viewInsets = const FakeViewPadding(bottom: 300);
      addTearDown(tester.view.resetViewInsets);
      await tester.enterText(
        find.byKey(const ValueKey('map-picker-report-address')),
        '08 Vùng Trung 16, Ngũ Hành Sơn, Đà Nẵng',
      );
      await _settlePicker(tester);
      expect(
        tester.getBottomLeft(find.text('Dùng vị trí này')).dy,
        lessThan(500),
      );
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'keeps the entered house number while the citizen adjusts the pin',
    (tester) async {
      final service = _ControlledGeocodingService()
        ..reverse = () async => _street;
      MapPickerResult? result;
      await _openPicker(tester, service, onResult: (value) => result = value);
      await tester.enterText(find.byType(TextField).first, '08 Vùng Trung 16');
      await tester.testTextInput.receiveAction(TextInputAction.search);
      await _settlePicker(tester);
      final addressField = find.byKey(
        const ValueKey('map-picker-report-address'),
      );
      expect(
        tester.widget<TextField>(addressField).controller!.text,
        _houseAddress,
      );
      expect(
        find.textContaining('Chưa tìm được tọa độ nhà 08.'),
        findsNothing,
      );

      final map = _map(tester);
      map.mapController!.move(const LatLng(15.9856, 108.2614), 18);
      map.options.onPositionChanged!(map.mapController!.camera, true);
      await tester.pump(const Duration(milliseconds: 650));
      await _settlePicker(tester);
      expect(
        tester.widget<TextField>(addressField).controller!.text,
        _houseAddress,
      );
      await tester.tap(find.text('Dùng vị trí này'));
      await _settlePicker(tester);
      expect(result!.address, _houseAddress);
      expect(result!.location.latitude, 15.9856);
      expect(result!.location.longitude, 108.2614);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'edited house addresses survive reverse-geocoding errors and are returned',
    (tester) async {
      final service = _ControlledGeocodingService()
        ..reverse = () async => throw Exception('No connection');
      MapPickerResult? result;
      await _openPicker(tester, service, onResult: (value) => result = value);
      final addressField = find.byKey(
        const ValueKey('map-picker-report-address'),
      );
      await tester.enterText(
        addressField,
        '08A Vùng Trung 16, Ngũ Hành Sơn, Đà Nẵng',
      );
      final map = _map(tester);
      map.mapController!.move(const LatLng(15.9856, 108.2614), 18);
      map.options.onPositionChanged!(map.mapController!.camera, true);
      await tester.pump(const Duration(milliseconds: 650));
      await _settlePicker(tester);
      await tester.tap(find.text('Dùng vị trí này'));
      await _settlePicker(tester);
      expect(result!.address, '08A Vùng Trung 16, Ngũ Hành Sơn, Đà Nẵng');
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'uses house coordinates when the provider has a matching house number',
    (tester) async {
      final service = _ControlledGeocodingService()
        ..search = (_) async => [
          const PlaceSearchResult(
            displayName: '8, Vùng Trung 16, Đà Nẵng',
            latitude: 16.001,
            longitude: 108.001,
            houseNumber: '8',
            road: 'Vùng Trung 16',
            locality: ['Đà Nẵng'],
          ),
        ];
      await _openPicker(tester, service);
      await tester.enterText(find.byType(TextField).first, '08 vùng trung 16');
      await tester.testTextInput.receiveAction(TextInputAction.search);
      await _settlePicker(tester);
      expect(_map(tester).mapController!.camera.center.latitude, 16.001);
      expect(_map(tester).mapController!.camera.center.longitude, 108.001);
      expect(
        tester
            .widget<TextField>(
              find.byKey(const ValueKey('map-picker-report-address')),
            )
            .controller!
            .text,
        '08 vùng trung 16, Đà Nẵng',
      );
      expect(find.textContaining('Chưa tìm được tọa độ nhà'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('short address search adds city context and moves the map', (
    tester,
  ) async {
    final requests = <Uri>[];
    final service = NominatimGeocodingService(
      countryCodes: const ['vn'],
      client: MockClient((request) async {
        requests.add(request.url);
        return http.Response(
          jsonEncode(
            request.url.path == '/reverse'
                ? {
                    'address': {
                      'city': 'Thành phố Đà Nẵng',
                      'country': 'Việt Nam',
                      'country_code': 'vn',
                    },
                  }
                : [
                    {
                      'display_name': _street.displayName,
                      'lat': _street.latitude.toString(),
                      'lon': _street.longitude.toString(),
                    },
                  ],
          ),
          200,
          headers: const {'content-type': 'application/json; charset=utf-8'},
        );
      }),
    );
    await _openPicker(tester, service);
    await tester.enterText(find.byType(TextField).first, '08 vùng trung 16');
    await tester.testTextInput.receiveAction(TextInputAction.search);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 1100));
    await _settlePicker(tester);
    expect(
      requests.last.queryParameters['q'],
      '08 vùng trung 16, Thành phố Đà Nẵng, Việt Nam',
    );
    expect(
      _map(tester).mapController!.camera.center.latitude,
      _street.latitude,
    );
    expect(
      _map(tester).mapController!.camera.center.longitude,
      _street.longitude,
    );
    expect(tester.takeException(), isNull);
  });

  testWidgets('citizen map picker opens at mobile width', (tester) async {
    tester.view.physicalSize = const Size(360, 800);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    await tester.pumpWidget(
      MaterialApp(
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: CitizenReportMapPicker(
          reportApiService: MockReportApiService(),
          geocodingService: _FakeGeocodingService(),
        ),
      ),
    );
    await tester.pump(const Duration(milliseconds: 150));
    await tester.pump();

    expect(find.text('Confirm location'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'Enter searches a house address and returns its selected coordinates',
    (tester) async {
      final service = _ControlledGeocodingService();
      MapPickerResult? result;
      await _openPicker(tester, service, onResult: (value) => result = value);
      await tester.enterText(find.byType(TextField).first, '08 Vùng Trung 16');
      await tester.pump(const Duration(seconds: 1));
      expect(service.queries, isEmpty);

      await tester.testTextInput.receiveAction(TextInputAction.search);
      await _settlePicker(tester);
      expect(service.queries, ['08 Vùng Trung 16']);
      expect(
        _map(tester).mapController!.camera.center.latitude,
        _street.latitude,
      );
      expect(
        _map(tester).mapController!.camera.center.longitude,
        _street.longitude,
      );
      expect(_map(tester).mapController!.camera.zoom, 18);
      expect(find.text(_houseAddress), findsNWidgets(2));
      expect(service.reverseCalls, 0);

      await tester.tap(find.text('Dùng vị trí này'));
      await _settlePicker(tester);
      expect(result!.location.latitude, _street.latitude);
      expect(result!.location.longitude, _street.longitude);
      expect(result!.address, _houseAddress);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'search button works and repeated submits do not duplicate a lookup',
    (tester) async {
      final pending = Completer<List<PlaceSearchResult>>();
      final service = _ControlledGeocodingService()
        ..search = (_) => pending.future;
      await _openPicker(tester, service);
      await tester.enterText(find.byType(TextField).first, '08 Vùng Trung 16');
      await tester.tap(find.byTooltip('Tìm địa điểm'));
      await tester.pump();
      await tester.testTextInput.receiveAction(TextInputAction.search);
      expect(service.queries, hasLength(1));
      pending.complete([_street]);
      await _settlePicker(tester);
      expect(
        _map(tester).mapController!.camera.center.latitude,
        _street.latitude,
      );
    },
  );

  testWidgets(
    'multiple addresses can be selected with the mobile keyboard open',
    (tester) async {
      final service = _ControlledGeocodingService()
        ..search = (_) async => [_street, _otherPlace];
      await _openPicker(tester, service);
      final oldCenter = _map(tester).mapController!.camera.center;
      tester.view.viewInsets = const FakeViewPadding(bottom: 300);
      addTearDown(tester.view.resetViewInsets);
      await tester.enterText(find.byType(TextField).first, 'Vùng Trung');
      await tester.testTextInput.receiveAction(TextInputAction.search);
      await _settlePicker(tester);
      expect(_map(tester).mapController!.camera.center, oldCenter);
      expect(find.text(_otherPlace.displayName), findsOneWidget);
      expect(tester.takeException(), isNull);

      tester.view.viewInsets = FakeViewPadding.zero;
      await tester.tap(find.text(_otherPlace.displayName));
      await _settlePicker(tester);
      expect(
        _map(tester).mapController!.camera.center.latitude,
        _otherPlace.latitude,
      );
      expect(
        _map(tester).mapController!.camera.center.longitude,
        _otherPlace.longitude,
      );
    },
  );

  testWidgets(
    'no results and network errors preserve the pin and allow retry',
    (tester) async {
      final service = _ControlledGeocodingService()..search = (_) async => [];
      await _openPicker(tester, service);
      final oldCenter = _map(tester).mapController!.camera.center;
      await tester.enterText(find.byType(TextField).first, 'Unknown address');
      await tester.testTextInput.receiveAction(TextInputAction.search);
      await _settlePicker(tester);
      expect(find.textContaining('Không tìm thấy địa chỉ.'), findsOneWidget);
      expect(_map(tester).mapController!.camera.center, oldCenter);

      service.search = (_) async => throw Exception('Connection failed');
      await tester.tap(find.byTooltip('Tìm địa điểm'));
      await _settlePicker(tester);
      expect(find.textContaining('Không thể tìm địa chỉ.'), findsOneWidget);
      expect(_map(tester).mapController!.camera.center, oldCenter);

      service.search = (_) async => [_street];
      await tester.tap(find.byTooltip('Tìm địa điểm'));
      await _settlePicker(tester);
      expect(
        _map(tester).mapController!.camera.center.latitude,
        _street.latitude,
      );
    },
  );

  testWidgets(
    'late results cannot move the map after editing or clearing search',
    (tester) async {
      final pending = Completer<List<PlaceSearchResult>>();
      final service = _ControlledGeocodingService()
        ..search = (_) => pending.future;
      await _openPicker(tester, service);
      final oldCenter = _map(tester).mapController!.camera.center;
      await tester.enterText(find.byType(TextField).first, '08 Vùng Trung 16');
      await tester.testTextInput.receiveAction(TextInputAction.search);
      await tester.enterText(find.byType(TextField).first, 'Another address');
      await tester.pump();
      await tester.tap(find.byTooltip('Xóa tìm kiếm'));
      pending.complete([_street]);
      await _settlePicker(tester);
      expect(_map(tester).mapController!.camera.center, oldCenter);
      expect(
        tester.widget<TextField>(find.byType(TextField).first).controller!.text,
        '',
      );
      expect(find.byType(CircularProgressIndicator), findsNothing);
    },
  );

  testWidgets('older reverse geocoding cannot overwrite a searched address', (
    tester,
  ) async {
    final reverse = Completer<PlaceSearchResult?>();
    final service = _ControlledGeocodingService()
      ..reverse = () => reverse.future;
    await _openPicker(tester, service);
    final map = _map(tester);
    map.mapController!.move(const LatLng(16.06, 108.21), 16);
    map.options.onPositionChanged!(map.mapController!.camera, true);
    await tester.pump(const Duration(milliseconds: 650));
    expect(service.reverseCalls, 1);

    await tester.enterText(find.byType(TextField).first, '08 Vùng Trung 16');
    await tester.testTextInput.receiveAction(TextInputAction.search);
    await _settlePicker(tester);
    reverse.complete(_otherPlace);
    await _settlePicker(tester);
    expect(find.text(_houseAddress), findsNWidgets(2));
    expect(
      _map(tester).mapController!.camera.center.latitude,
      _street.latitude,
    );
  });

  testWidgets(
    'moving the pin clears an old address if reverse geocoding fails',
    (tester) async {
      final service = _ControlledGeocodingService()
        ..reverse = () async => throw Exception('Connection failed');
      MapPickerResult? result;
      await _openPicker(tester, service, onResult: (value) => result = value);
      await tester.enterText(find.byType(TextField).first, 'Vùng Trung 16');
      await tester.testTextInput.receiveAction(TextInputAction.search);
      await _settlePicker(tester);

      final map = _map(tester);
      map.mapController!.move(const LatLng(16.06, 108.21), 16);
      map.options.onPositionChanged!(map.mapController!.camera, true);
      await tester.pump(const Duration(milliseconds: 650));
      await _settlePicker(tester);
      await tester.tap(find.text('Dùng vị trí này'));
      await _settlePicker(tester);
      expect(result!.location.latitude, 16.06);
      expect(result!.location.longitude, 108.21);
      expect(result!.address, contains('16.060000'));
      expect(result!.address, isNot(_street.displayName));
    },
  );
}

const _houseAddress = '08 Vùng Trung 16, Phường Ngũ Hành Sơn, Đà Nẵng';

const _street = PlaceSearchResult(
  displayName: 'Vùng Trung 16, Phường Ngũ Hành Sơn, Đà Nẵng',
  latitude: 15.9855944,
  longitude: 108.2614613,
);
const _otherPlace = PlaceSearchResult(
  displayName: 'Second address fixture',
  latitude: 16.05,
  longitude: 108.20,
);

FlutterMap _map(WidgetTester tester) =>
    tester.widget<FlutterMap>(find.byType(FlutterMap));

Future<void> _settlePicker(WidgetTester tester) async {
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 350));
  await tester.pump();
}

Future<void> _openPicker(
  WidgetTester tester,
  GeocodingService service, {
  ValueChanged<MapPickerResult?>? onResult,
}) async {
  tester.view.physicalSize = const Size(360, 800);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(
    MaterialApp(
      locale: const Locale('vi'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Builder(
        builder: (context) => Scaffold(
          body: TextButton(
            child: const Text('Choose location'),
            onPressed: () async {
              final result = await Navigator.of(context).push<MapPickerResult>(
                MaterialPageRoute(
                  builder: (_) => CitizenReportMapPicker(
                    reportApiService: _EmptyMapReportService(),
                    initialLocation: const LatLng(16.0544, 108.2022),
                    geocodingService: service,
                  ),
                ),
              );
              onResult?.call(result);
            },
          ),
        ),
      ),
    ),
  );
  await tester.tap(find.text('Choose location'));
  await _settlePicker(tester);
}

class _ControlledGeocodingService implements GeocodingService {
  final queries = <String>[];
  int reverseCalls = 0;
  Future<List<PlaceSearchResult>> Function(String) search = (_) async => [
    _street,
  ];
  Future<PlaceSearchResult?> Function() reverse = () async => null;

  @override
  Future<List<PlaceSearchResult>> searchPlaces({
    required String query,
    required String languageCode,
    PlaceSearchLocation? near,
  }) {
    queries.add(query);
    return search(query);
  }

  @override
  Future<PlaceSearchResult?> reverseGeocode({
    required double latitude,
    required double longitude,
    required String languageCode,
  }) {
    reverseCalls++;
    return reverse();
  }
}

class _EmptyMapReportService extends MockReportApiService {
  @override
  Future<List<ReportMapPin>> fetchMapPins({
    required double minLat,
    required double minLng,
    required double maxLat,
    required double maxLng,
    bool includeAllStatuses = false,
  }) async => [];
}

class _FakeGeocodingService implements GeocodingService {
  @override
  Future<PlaceSearchResult?> reverseGeocode({
    required double latitude,
    required double longitude,
    required String languageCode,
  }) async => null;

  @override
  Future<List<PlaceSearchResult>> searchPlaces({
    required String query,
    required String languageCode,
    PlaceSearchLocation? near,
  }) async => const <PlaceSearchResult>[];
}
