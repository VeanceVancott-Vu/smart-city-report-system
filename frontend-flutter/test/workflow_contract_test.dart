import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_city_report_frontend/src/features/auth/data/token_storage.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/report_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/domain/report.dart';
import 'package:smart_city_report_frontend/src/features/analytics/data/analytics_api_service.dart';
import 'package:smart_city_report_frontend/src/features/analytics/domain/overseer_analytics.dart';

void main() {
  test(
    'anonymous JSON needs no creator ID to expose ownership and capabilities',
    () {
      final pin = ReportMapPin.fromJson({
        'id': 'r',
        'title': 'Title',
        'category': 'GARBAGE',
        'status': 'SUBMITTED',
        'latitude': 10,
        'longitude': 106,
        'isMine': false,
        'canUpvote': true,
        'priorityRevision': 4,
        'priorityCalculationStatus': 'PENDING',
      });
      expect(pin.creatorId, isEmpty);
      expect(pin.canUpvote, isTrue);
      expect(pin.isMine, isFalse);
      expect(pin.copyWith(upvoteCount: 2).priorityCalculationStatus, 'PENDING');
      expect(pin.copyWith(upvoteCount: 2).priorityRevision, 4);
    },
  );
  test(
    'upvote response keeps stored score separate from pending revision and level',
    () {
      final summary = ReportUpvoteSummary.fromJson({
        'id': 'r',
        'upvoteCount': 2,
        'priorityScore': 14,
        'priorityLevel': 'LOW',
        'priorityRevision': 7,
        'priorityCalculationStatus': 'PENDING',
        'hasUpvoted': true,
      });
      expect(summary.upvoteCount, 2);
      expect(summary.priorityScore, 14);
      expect(summary.priorityRevision, 7);
      expect(summary.priorityCalculationStatus, 'PENDING');
      expect(summary.priorityLevel, 'LOW');
    },
  );
  test(
    'cancel sends optional reason and keeps returned cancelled record',
    () async {
      final service = BackendReportApiService(
        tokenStorage: _Token(),
        client: MockClient((request) async {
          expect(request.method, 'PATCH');
          expect(request.url.path, '/api/reports/r/cancel');
          expect(jsonDecode(request.body)['reason'], 'duplicate');
          return http.Response(
            jsonEncode({
              'id': 'r',
              'title': 'Title',
              'description': 'Description',
              'category': 'GARBAGE',
              'status': 'CANCELLED',
              'latitude': 10,
              'longitude': 106,
              'createdAt': '2026-01-01T00:00:00Z',
              'updatedAt': '2026-01-01T00:00:00Z',
              'anonymous': true,
              'createdBy': null,
              'canCancel': false,
            }),
            200,
          );
        }),
      );
      final report = await service.cancelReport('r', reason: 'duplicate');
      expect(report.status, ReportStatus.cancelled);
      expect(report.createdBy, isNull);
      expect(report.canCancel, isFalse);
    },
  );
  test('analytics map requests explicit pages and preserves hasMore', () async {
    final service = BackendAnalyticsApiService(
      tokenStorage: _Token(),
      client: MockClient((request) async {
        expect(request.url.path, '/api/analytics/overseer/map');
        expect(request.url.queryParameters['page'], '2');
        expect(request.url.queryParameters['size'], '200');
        return http.Response(
          jsonEncode({'points': [], 'page': 2, 'size': 200, 'hasMore': true}),
          200,
        );
      }),
    );
    expect(
      (await service.fetchMapPage(const AnalyticsQuery(), 2)).hasMore,
      isTrue,
    );
  });
}

class _Token implements TokenStorage {
  @override
  Future<String?> readToken() async => 'test-token';
  @override
  Future<void> saveToken(String token) async {}
  @override
  Future<void> clearToken() async {}
}
