import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_city_report_frontend/src/features/auth/data/token_storage.dart';
import 'package:smart_city_report_frontend/src/features/reports/data/report_api_service.dart';
import 'package:smart_city_report_frontend/src/features/reports/domain/report.dart';

void main() {
  test(
    'create and reload preserve the house number in the address contract',
    () async {
      const address = '08 Vùng Trung 16, Phường Ngũ Hành Sơn, Đà Nẵng';
      const reportId = '11111111-1111-1111-1111-111111111111';
      Map<String, dynamic>? saved;
      final service = BackendReportApiService(
        tokenStorage: _MemoryTokenStorage(),
        client: MockClient((request) async {
          if (request.method == 'POST') {
            final body = jsonDecode(request.body) as Map<String, dynamic>;
            expect(body['addressText'], address);
            saved = {
              ...body,
              'id': reportId,
              'status': 'SUBMITTED',
              'createdAt': '2026-12-24T08:00:00Z',
              'updatedAt': '2026-12-24T08:00:00Z',
            };
          }
          return http.Response(
            jsonEncode(saved),
            200,
            headers: const {'content-type': 'application/json; charset=utf-8'},
          );
        }),
      );
      final report = await service.createReport(
        const ReportDraft(
          title: 'Broken lamp',
          description: 'Lamp does not work',
          category: ReportCategory.streetLight,
          latitude: 15.9856,
          longitude: 108.2614,
          addressText: address,
          beforePhotoUrl: null,
          anonymous: true,
        ),
      );
      expect(report.addressText, address);
      final reloaded = await service.fetchReport(reportId);
      expect(reloaded.addressText, address);
    },
  );

  test(
    'refreshes the report after a successful upload acknowledgment',
    () async {
      const reportId = '11111111-1111-1111-1111-111111111111';
      final methods = <String>[];
      final client = MockClient((request) async {
        methods.add(request.method);
        if (request.method == 'POST') {
          return http.Response('', 204);
        }

        return http.Response(
          jsonEncode(<String, Object?>{
            'id': reportId,
            'title': 'Pothole',
            'description': 'Large pothole',
            'category': 'ROAD_DAMAGE',
            'status': 'IN_PROGRESS',
            'latitude': 10.762622,
            'longitude': 106.660172,
            'addressText': 'District 1',
            'beforePhotoUrl': '/uploads/report-before/before.jpg',
            'afterPhotoUrl': '/uploads/report-after/after.jpg',
            'anonymous': false,
            'upvoteCount': 0,
            'priorityScore': 0,
            'createdAt': '2026-07-16T08:00:00Z',
            'updatedAt': '2026-07-16T08:01:00Z',
            'createdBy': <String, Object?>{
              'id': '22222222-2222-2222-2222-222222222222',
              'displayName': 'Citizen',
              'role': 'CITIZEN',
            },
            'assignedStaff': <String, Object?>{
              'id': '33333333-3333-3333-3333-333333333333',
              'displayName': 'Assigned Staff',
              'role': 'STAFF',
            },
          }),
          200,
        );
      });

      final service = BackendReportApiService(
        tokenStorage: _MemoryTokenStorage(),
        client: client,
      );

      final report = await service.uploadAfterPhoto(
        reportId: reportId,
        filename: 'after.jpg',
        bytes: <int>[1, 2, 3],
      );

      expect(report.afterPhotoUrl, '/uploads/report-after/after.jpg');
      expect(report.assignedStaff?.fullName, 'Assigned Staff');
      expect(report.assignedStaff?.role, 'STAFF');
      expect(methods, <String>['POST', 'GET']);
    },
  );
}

class _MemoryTokenStorage implements TokenStorage {
  @override
  Future<String?> readToken() async => 'test-token';

  @override
  Future<void> saveToken(String token) async {}

  @override
  Future<void> clearToken() async {}
}
