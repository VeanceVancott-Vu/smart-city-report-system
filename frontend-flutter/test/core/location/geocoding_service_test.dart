import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_city_report_frontend/src/core/location/geocoding_service.dart';

void main() {
  group('NominatimGeocodingService.searchPlaces', () {
    test(
      'prefers the requested house using provider address details',
      () async {
        final service = NominatimGeocodingService(
          client: MockClient((request) async {
            expect(request.url.queryParameters['addressdetails'], '1');
            return _jsonResponse([
              {
                'display_name': 'Vùng Trung 16, Đà Nẵng',
                'lat': '16',
                'lon': '108',
                'address': {'road': 'Vùng Trung 16', 'city': 'Đà Nẵng'},
              },
              {
                'display_name': '10, Vùng Trung 16, Đà Nẵng',
                'lat': '16.001',
                'lon': '108.001',
                'address': {
                  'house_number': '10',
                  'road': 'Vùng Trung 16',
                  'city': 'Đà Nẵng',
                },
              },
              {
                'display_name': '8, Vùng Trung 16, Đà Nẵng',
                'lat': '16.002',
                'lon': '108.002',
                'address': {
                  'house_number': '8',
                  'road': 'Vùng Trung 16',
                  'city': 'Đà Nẵng',
                },
              },
            ]);
          }),
        );
        final places = await service.searchPlaces(
          query: '08 Vùng Trung 16, Đà Nẵng',
          languageCode: 'vi',
        );
        expect(places, hasLength(1));
        expect(places.single.houseNumber, '8');
        expect(places.single.matchesRequestedHouseNumber, isTrue);
        expect(places.single.addressForReport, '08 Vùng Trung 16, Đà Nẵng');
        expect(places.single.latitude, 16.002);
      },
    );

    const nearDaNang = PlaceSearchLocation(
      latitude: 16.0544,
      longitude: 108.2022,
    );
    const streetResult = <String, String>{
      'display_name':
          'Vùng Trung 16, Phường Ngũ Hành Sơn, Thành phố Đà Nẵng, Việt Nam',
      'lat': '15.9855944',
      'lon': '108.2614613',
    };

    test(
      'short street addresses inherit the city rather than the current ward',
      () async {
        final requests = <Uri>[];
        final service = NominatimGeocodingService(
          countryCodes: const ['vn'],
          client: MockClient((request) async {
            requests.add(request.url);
            if (request.url.path == '/reverse') {
              return _jsonResponse({
                'address': {
                  'suburb': 'Phường Hòa Cường',
                  'city': 'Thành phố Đà Nẵng',
                  'postcode': '50219',
                  'country': 'Việt Nam',
                  'country_code': 'vn',
                },
              });
            }
            return _jsonResponse([streetResult]);
          }),
        );
        final places = await service.searchPlaces(
          query: '  08   vùng trung 16  ',
          languageCode: 'vi',
          near: nearDaNang,
        );
        expect(requests.map((uri) => uri.path), ['/reverse', '/search']);
        expect(requests.first.queryParameters['lat'], '16.0544');
        expect(requests.first.queryParameters['zoom'], '10');
        expect(
          requests.last.queryParameters['q'],
          '08 vùng trung 16, Thành phố Đà Nẵng, Việt Nam',
        );
        expect(places.single.latitude, 15.9855944);
        expect(places.single.longitude, 108.2614613);
      },
    );

    test(
      'reuses city context and updates it after moving to another city',
      () async {
        final requests = <Uri>[];
        final service = NominatimGeocodingService(
          client: MockClient((request) async {
            requests.add(request.url);
            if (request.url.path == '/reverse') {
              return _jsonResponse({
                'address': {
                  'city': request.url.queryParameters['lat'] == '16.0544'
                      ? 'Đà Nẵng'
                      : 'Hà Nội',
                  'country': 'Việt Nam',
                },
              });
            }
            return _jsonResponse([streetResult]);
          }),
        );
        for (final query in ['08 vùng trung 16', '10 vùng trung 16']) {
          await service.searchPlaces(
            query: query,
            languageCode: 'vi',
            near: nearDaNang,
          );
        }
        await service.searchPlaces(
          query: '12 Tràng Tiền',
          languageCode: 'vi',
          near: const PlaceSearchLocation(latitude: 21.024, longitude: 105.857),
        );
        expect(requests.where((uri) => uri.path == '/reverse'), hasLength(2));
        final searches = requests
            .where((uri) => uri.path == '/search')
            .toList();
        expect(
          searches[1].queryParameters['q'],
          '10 vùng trung 16, Đà Nẵng, Việt Nam',
        );
        expect(
          searches.last.queryParameters['q'],
          '12 Tràng Tiền, Hà Nội, Việt Nam',
        );
        expect(
          searches.last.queryParameters['viewbox'],
          startsWith('105.607,'),
        );
      },
    );

    test('full addresses are sent unchanged without a locality lookup', () async {
      const fullAddress =
          '08 Vùng Trung 16, khu đô thị phú, Ngũ Hành Sơn, Đà Nẵng 550000, Việt Nam';
      final requests = <Uri>[];
      final service = NominatimGeocodingService(
        client: MockClient((request) async {
          requests.add(request.url);
          return _jsonResponse([streetResult]);
        }),
      );
      await service.searchPlaces(
        query: fullAddress,
        languageCode: 'vi',
        near: nearDaNang,
      );
      expect(requests, hasLength(1));
      expect(requests.single.path, '/search');
      expect(requests.single.queryParameters['q'], fullAddress);
    });

    test(
      'retries the original query if a contextual search has no results',
      () async {
        final queries = <String>[];
        final service = NominatimGeocodingService(
          client: MockClient((request) async {
            if (request.url.path == '/reverse') {
              return _jsonResponse({
                'address': {'city': 'Đà Nẵng', 'country': 'Việt Nam'},
              });
            }
            final query = request.url.queryParameters['q']!;
            queries.add(query);
            return _jsonResponse(
              query.contains('Đà Nẵng') ? [] : [streetResult],
            );
          }),
        );
        final results = await service.searchPlaces(
          query: '12 Tràng Tiền Hà Nội',
          languageCode: 'vi',
          near: nearDaNang,
        );
        expect(queries, [
          '12 Tràng Tiền Hà Nội, Đà Nẵng, Việt Nam',
          '12 Tràng Tiền Hà Nội',
        ]);
        expect(results, hasLength(1));
      },
    );

    for (final missingContext in [
      'network error',
      'no city',
      'foreign country',
    ]) {
      test('normal search remains available with $missingContext', () async {
        final queries = <String>[];
        final service = NominatimGeocodingService(
          countryCodes: const ['vn'],
          client: MockClient((request) async {
            if (request.url.path == '/reverse') {
              if (missingContext == 'network error') {
                return http.Response('', 503);
              }
              return _jsonResponse({
                'address': missingContext == 'no city'
                    ? {'country': 'Việt Nam', 'country_code': 'vn'}
                    : {'city': 'Foreign city', 'country_code': 'us'},
              });
            }
            queries.add(request.url.queryParameters['q']!);
            return _jsonResponse([streetResult]);
          }),
        );
        final results = await service.searchPlaces(
          query: '08 vùng trung 16',
          languageCode: 'vi',
          near: nearDaNang,
        );
        expect(queries, ['08 vùng trung 16']);
        expect(results, hasLength(1));
      });
    }

    test(
      'encodes a Vietnamese house address and biases toward the map area',
      () async {
        late Uri requestedUri;
        final service = NominatimGeocodingService(
          countryCodes: const ['vn'],
          preferredBounds: const PlaceSearchBounds(
            west: 108.05,
            south: 15.95,
            east: 108.32,
            north: 16.18,
          ),
          client: MockClient((request) async {
            requestedUri = request.url;
            return http.Response('[]', 200);
          }),
        );
        await service.searchPlaces(
          query: '  08 Vùng Trung 16  ',
          languageCode: 'vi',
        );
        expect(requestedUri.queryParameters['q'], '08 Vùng Trung 16');
        expect(requestedUri.queryParameters['countrycodes'], 'vn');
        expect(
          requestedUri.queryParameters['viewbox'],
          '108.05,16.18,108.32,15.95',
        );
        expect(requestedUri.queryParameters['bounded'], '0');
      },
    );

    test(
      'requests jsonv2 in Vietnamese-first order and parses results',
      () async {
        late http.Request capturedRequest;
        final service = NominatimGeocodingService(
          client: MockClient((request) async {
            capturedRequest = request;
            return http.Response(
              jsonEncode(<Map<String, String>>[
                <String, String>{
                  'display_name': 'Chợ Bến Thành, Thành phố Hồ Chí Minh',
                  'lat': '10.77252',
                  'lon': '106.69802',
                },
              ]),
              200,
              headers: const <String, String>{
                'content-type': 'application/json; charset=utf-8',
              },
            );
          }),
        );

        final results = await service.searchPlaces(
          query: '  Chợ Bến Thành  ',
          languageCode: 'vi-VN',
        );

        expect(results, hasLength(1));
        expect(
          results.single.displayName,
          'Chợ Bến Thành, Thành phố Hồ Chí Minh',
        );
        expect(results.single.latitude, 10.77252);
        expect(results.single.longitude, 106.69802);
        expect(capturedRequest.url.path, '/search');
        expect(capturedRequest.url.queryParameters['q'], 'Chợ Bến Thành');
        expect(capturedRequest.url.queryParameters['format'], 'jsonv2');
        expect(capturedRequest.url.queryParameters['limit'], '5');
        expect(capturedRequest.url.queryParameters['accept-language'], 'vi,en');
        expect(capturedRequest.headers['Accept-Language'], 'vi,en');
        expect(capturedRequest.url.queryParameters, isNot(contains('viewbox')));
        expect(
          capturedRequest.url.queryParameters,
          isNot(contains('countrycodes')),
        );
      },
    );

    test('returns an empty list without requesting an empty query', () async {
      var requestCount = 0;
      final service = NominatimGeocodingService(
        client: MockClient((request) async {
          requestCount++;
          return http.Response('[]', 200);
        }),
      );

      final results = await service.searchPlaces(
        query: '   ',
        languageCode: 'en',
      );

      expect(results, isEmpty);
      expect(requestCount, 0);
    });

    test('throws a typed exception for a non-success status', () async {
      final service = NominatimGeocodingService(
        client: MockClient(
          (request) async => http.Response('Unavailable', 503),
        ),
      );

      await expectLater(
        service.searchPlaces(query: 'market', languageCode: 'en'),
        throwsA(
          isA<GeocodingException>()
              .having(
                (error) => error.kind,
                'kind',
                GeocodingErrorKind.unexpectedStatus,
              )
              .having((error) => error.statusCode, 'statusCode', 503),
        ),
      );
    });

    test('throws a typed exception for malformed JSON', () async {
      final service = NominatimGeocodingService(
        client: MockClient((request) async => http.Response('{broken', 200)),
      );

      await expectLater(
        service.searchPlaces(query: 'market', languageCode: 'en'),
        throwsA(
          isA<GeocodingException>().having(
            (error) => error.kind,
            'kind',
            GeocodingErrorKind.invalidResponse,
          ),
        ),
      );
    });

    test('rejects result coordinates outside valid ranges', () async {
      final service = NominatimGeocodingService(
        client: MockClient(
          (request) async => http.Response(
            jsonEncode(<Map<String, String>>[
              <String, String>{
                'display_name': 'Invalid place',
                'lat': '91',
                'lon': '106.7',
              },
            ]),
            200,
          ),
        ),
      );

      await expectLater(
        service.searchPlaces(query: 'invalid', languageCode: 'en'),
        throwsA(
          isA<GeocodingException>().having(
            (error) => error.kind,
            'kind',
            GeocodingErrorKind.invalidResponse,
          ),
        ),
      );
    });
  });

  group('NominatimGeocodingService.reverseGeocode', () {
    test('uses English-first order and parses a place', () async {
      late http.Request capturedRequest;
      final service = NominatimGeocodingService(
        client: MockClient((request) async {
          capturedRequest = request;
          return http.Response(
            jsonEncode(<String, String>{
              'display_name': 'Ben Thanh Market, Ho Chi Minh City',
              'lat': '10.77252',
              'lon': '106.69802',
            }),
            200,
          );
        }),
      );

      final result = await service.reverseGeocode(
        latitude: 10.77252,
        longitude: 106.69802,
        languageCode: 'en-US',
      );

      expect(result, isNotNull);
      expect(result!.displayName, 'Ben Thanh Market, Ho Chi Minh City');
      expect(capturedRequest.url.path, '/reverse');
      expect(capturedRequest.url.queryParameters['lat'], '10.77252');
      expect(capturedRequest.url.queryParameters['lon'], '106.69802');
      expect(capturedRequest.url.queryParameters['format'], 'jsonv2');
      expect(capturedRequest.url.queryParameters['accept-language'], 'en,vi');
      expect(capturedRequest.headers['Accept-Language'], 'en,vi');
    });

    test('returns null when no reverse-geocoding result exists', () async {
      final service = NominatimGeocodingService(
        client: MockClient((request) async => http.Response('Not found', 404)),
      );

      final result = await service.reverseGeocode(
        latitude: 10.77252,
        longitude: 106.69802,
        languageCode: 'en',
      );

      expect(result, isNull);
    });

    test(
      'rejects invalid input coordinates without making a request',
      () async {
        var requestCount = 0;
        final service = NominatimGeocodingService(
          client: MockClient((request) async {
            requestCount++;
            return http.Response('{}', 200);
          }),
        );

        await expectLater(
          service.reverseGeocode(
            latitude: double.nan,
            longitude: 106.7,
            languageCode: 'en',
          ),
          throwsA(
            isA<GeocodingException>().having(
              (error) => error.kind,
              'kind',
              GeocodingErrorKind.invalidRequest,
            ),
          ),
        );
        expect(requestCount, 0);
      },
    );
  });
}

http.Response _jsonResponse(Object body) => http.Response(
  jsonEncode(body),
  200,
  headers: const {'content-type': 'application/json; charset=utf-8'},
);
