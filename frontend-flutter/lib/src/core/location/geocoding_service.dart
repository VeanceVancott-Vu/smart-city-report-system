import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;
import '../search/text_search_query.dart';

class PlaceSearchResult {
  const PlaceSearchResult({
    required this.displayName,
    required this.latitude,
    required this.longitude,
    this.houseNumber,
    this.road,
    this.locality = const [],
    this.searchQuery,
  });

  final String displayName;
  final double latitude;
  final double longitude;
  final String? houseNumber;
  final String? road;
  final List<String> locality;
  final String? searchQuery;

  static final _houseNumberPattern = RegExp(
    r'^(?:(?:số\s+nhà|số|so\s+nha|so)\s+)?(\d+[a-z]?(?:[/-]\d+[a-z]?)*)(?=\s|,|$)',
    caseSensitive: false,
  );

  static String? houseNumberIn(String address) =>
      _houseNumberPattern.firstMatch(address.trim())?.group(1);

  String? get requestedHouseNumber => houseNumberIn(searchQuery ?? '');

  bool get matchesRequestedHouseNumber {
    final requested = requestedHouseNumber;
    if (requested == null || houseNumber == null) return false;
    String normalize(String value) =>
        value.trim().toLowerCase().replaceFirst(RegExp(r'^0+(?=\d)'), '');
    if (normalize(requested) != normalize(houseNumber!)) return false;
    final enteredStreet = searchQuery!.split(',').first.trim();
    final match = _houseNumberPattern.firstMatch(enteredStreet)!;
    final street = enteredStreet
        .substring(match.end)
        .trim()
        .replaceFirst(
          RegExp(r'^(?:đường|duong|phố|pho)\s+', caseSensitive: false),
          '',
        );
    return road != null &&
        street.isNotEmpty &&
        TextSearchQuery(street).matches([road!]);
  }

  bool get requiresPrecisePin =>
      requestedHouseNumber != null && !matchesRequestedHouseNumber;

  /// Keeps the user's house number as address text; this does not prove that
  /// the geocoder located that house. Check [requiresPrecisePin] separately.
  String get addressForReport {
    if (requestedHouseNumber == null) return displayName;
    final entered = searchQuery!.trim();
    if (entered.contains(',')) return entered;
    final parts = displayName.split(',').map((part) => part.trim()).toList();
    final skip =
        parts.isNotEmpty &&
            RegExp(
              r'^\d+[a-z]?(?:[/-]\d+[a-z]?)*$',
              caseSensitive: false,
            ).hasMatch(parts.first)
        ? 2
        : 1;
    final area = locality.isNotEmpty ? locality : parts.skip(skip);
    return [entered, ...area.where((part) => part.isNotEmpty)].join(', ');
  }

  PlaceSearchResult forQuery(String query) => PlaceSearchResult(
    displayName: displayName,
    latitude: latitude,
    longitude: longitude,
    houseNumber: houseNumber,
    road: road,
    locality: locality,
    searchQuery: query,
  );
}

class PlaceSearchBounds {
  const PlaceSearchBounds({
    required this.west,
    required this.south,
    required this.east,
    required this.north,
  });

  final double west;
  final double south;
  final double east;
  final double north;
}

class PlaceSearchLocation {
  const PlaceSearchLocation({required this.latitude, required this.longitude});

  final double latitude;
  final double longitude;
}

abstract class GeocodingService {
  Future<List<PlaceSearchResult>> searchPlaces({
    required String query,
    required String languageCode,
    PlaceSearchLocation? near,
  });

  Future<PlaceSearchResult?> reverseGeocode({
    required double latitude,
    required double longitude,
    required String languageCode,
  });
}

enum GeocodingErrorKind {
  invalidRequest,
  requestFailed,
  timeout,
  unexpectedStatus,
  invalidResponse,
}

class GeocodingException implements Exception {
  const GeocodingException({
    required this.kind,
    required this.message,
    this.statusCode,
    this.cause,
  });

  final GeocodingErrorKind kind;
  final String message;
  final int? statusCode;
  final Object? cause;

  @override
  String toString() => 'GeocodingException($kind): $message';
}

class NominatimGeocodingService implements GeocodingService {
  NominatimGeocodingService({
    http.Client? client,
    Uri? baseUri,
    this.requestTimeout = const Duration(seconds: 4),
    this.searchLimit = 5,
    this.countryCodes = const <String>[],
    this.preferredBounds,
    this.userAgent = 'SmartCityReportSystem/1.0 (contact: admin@smartcity.com)',
  }) : _client = client ?? http.Client(),
       _baseUri = baseUri ?? Uri.parse('https://nominatim.openstreetmap.org');

  final http.Client _client;
  final Uri _baseUri;
  final Duration requestTimeout;
  final int searchLimit;
  final List<String> countryCodes;
  final PlaceSearchBounds? preferredBounds;
  final String userAgent;
  final _localityCache = <String, String>{};

  @override
  Future<List<PlaceSearchResult>> searchPlaces({
    required String query,
    required String languageCode,
    PlaceSearchLocation? near,
  }) async {
    final trimmedQuery = query.trim().replaceAll(RegExp(r'\s+'), ' ');
    if (trimmedQuery.isEmpty) {
      return const <PlaceSearchResult>[];
    }

    final languagePreference = _languagePreference(languageCode);
    if (near != null) _validateCoordinates(near.latitude, near.longitude);
    if (near != null && !trimmedQuery.contains(',')) {
      final locality = await _lookupSearchLocality(near, languagePreference);
      if (locality != null) {
        final results = await _searchPlaces(
          '$trimmedQuery, $locality',
          languagePreference,
          near,
          requestedQuery: trimmedQuery,
        );
        if (results.isNotEmpty) return results;
        // Preserve searches for a different city explicitly named by the user.
        await Future<void>.delayed(const Duration(seconds: 1));
      }
    }
    return _searchPlaces(trimmedQuery, languagePreference, near);
  }

  Future<String?> _lookupSearchLocality(
    PlaceSearchLocation location,
    String languagePreference,
  ) async {
    final key =
        '${location.latitude},${location.longitude}:$languagePreference';
    final cached = _localityCache[key];
    if (cached != null) return cached;
    try {
      final response = await _get(
        _endpointUri('reverse', {
          'lat': location.latitude.toString(),
          'lon': location.longitude.toString(),
          'zoom': '10',
          'format': 'jsonv2',
          'addressdetails': '1',
          'accept-language': languagePreference,
        }),
        languagePreference,
      );
      _validateStatus(response);
      final decoded = _decodeJson(response);
      final address = decoded is Map<String, dynamic>
          ? decoded['address']
          : null;
      if (address is! Map<String, dynamic>) return null;
      final countryCode = address['country_code'];
      if (countryCodes.isNotEmpty && !countryCodes.contains(countryCode)) {
        return null;
      }
      String? city;
      for (final field in [
        'city',
        'town',
        'municipality',
        'village',
        'state',
      ]) {
        final value = address[field];
        if (value is String && value.trim().isNotEmpty) {
          city = value.trim();
          break;
        }
      }
      if (city == null) return null;
      final country = address['country'];
      final locality = country is String && country.trim().isNotEmpty
          ? '$city, ${country.trim()}'
          : city;
      if (_localityCache.length >= 20) {
        _localityCache.remove(_localityCache.keys.first);
      }
      _localityCache[key] = locality;
      return locality;
    } on GeocodingException {
      // A locality lookup failure must not prevent a normal address search.
      return null;
    } finally {
      // Space the automatic follow-up request for the public geocoding service.
      await Future<void>.delayed(const Duration(seconds: 1));
    }
  }

  Future<List<PlaceSearchResult>> _searchPlaces(
    String query,
    String languagePreference,
    PlaceSearchLocation? near, {
    String? requestedQuery,
  }) async {
    final bounds = near == null
        ? preferredBounds
        : PlaceSearchBounds(
            west: (near.longitude - 0.25).clamp(-180.0, 180.0),
            east: (near.longitude + 0.25).clamp(-180.0, 180.0),
            south: (near.latitude - 0.25).clamp(-90.0, 90.0),
            north: (near.latitude + 0.25).clamp(-90.0, 90.0),
          );
    final uri = _endpointUri('search', <String, String>{
      'q': query,
      'format': 'jsonv2',
      'addressdetails': '1',
      'limit': searchLimit.toString(),
      'accept-language': languagePreference,
      if (countryCodes.isNotEmpty) 'countrycodes': countryCodes.join(','),
      if (bounds != null) ...{
        'viewbox':
            '${bounds.west},${bounds.north},${bounds.east},${bounds.south}',
        'bounded': '0',
      },
    });
    final response = await _get(uri, languagePreference);
    _validateStatus(response);

    final decoded = _decodeJson(response);
    if (decoded is! List<dynamic>) {
      throw const GeocodingException(
        kind: GeocodingErrorKind.invalidResponse,
        message: 'Place search response must be a JSON list.',
      );
    }

    final places = decoded
        .map(
          (item) => _parsePlace(
            item,
            operation: 'Place search',
          ).forQuery(requestedQuery ?? query),
        )
        .toList(growable: false);
    final houseMatches = places
        .where((place) => place.matchesRequestedHouseNumber)
        .toList();
    return houseMatches.isEmpty ? places : houseMatches;
  }

  @override
  Future<PlaceSearchResult?> reverseGeocode({
    required double latitude,
    required double longitude,
    required String languageCode,
  }) async {
    _validateCoordinates(latitude, longitude);

    final languagePreference = _languagePreference(languageCode);
    final uri = _endpointUri('reverse', <String, String>{
      'lat': latitude.toString(),
      'lon': longitude.toString(),
      'format': 'jsonv2',
      'accept-language': languagePreference,
    });
    final response = await _get(uri, languagePreference);
    if (response.statusCode == 404) {
      return null;
    }
    _validateStatus(response);

    final decoded = _decodeJson(response);
    return _parsePlace(decoded, operation: 'Reverse geocoding');
  }

  Uri _endpointUri(String endpoint, Map<String, String> queryParameters) {
    final basePath = _baseUri.path.endsWith('/')
        ? _baseUri.path
        : '${_baseUri.path}/';
    return _baseUri.replace(
      path: '$basePath$endpoint',
      queryParameters: queryParameters,
    );
  }

  Future<http.Response> _get(Uri uri, String languagePreference) async {
    try {
      return await _client
          .get(
            uri,
            headers: <String, String>{
              'User-Agent': userAgent,
              'Accept-Language': languagePreference,
            },
          )
          .timeout(requestTimeout);
    } on TimeoutException catch (error) {
      throw GeocodingException(
        kind: GeocodingErrorKind.timeout,
        message: 'The geocoding request timed out.',
        cause: error,
      );
    } on GeocodingException {
      rethrow;
    } on Object catch (error) {
      throw GeocodingException(
        kind: GeocodingErrorKind.requestFailed,
        message: 'The geocoding request failed.',
        cause: error,
      );
    }
  }

  void _validateStatus(http.Response response) {
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw GeocodingException(
        kind: GeocodingErrorKind.unexpectedStatus,
        message: 'Geocoding returned HTTP ${response.statusCode}.',
        statusCode: response.statusCode,
      );
    }
  }

  dynamic _decodeJson(http.Response response) {
    try {
      return jsonDecode(utf8.decode(response.bodyBytes));
    } on Object catch (error) {
      throw GeocodingException(
        kind: GeocodingErrorKind.invalidResponse,
        message: 'Geocoding returned invalid JSON.',
        cause: error,
      );
    }
  }

  PlaceSearchResult _parsePlace(dynamic value, {required String operation}) {
    if (value is! Map<String, dynamic>) {
      throw GeocodingException(
        kind: GeocodingErrorKind.invalidResponse,
        message: '$operation result must be a JSON object.',
      );
    }

    final displayNameValue = value['display_name'];
    final displayName = displayNameValue is String
        ? displayNameValue.trim()
        : '';
    final latitude = _parseCoordinate(value['lat']);
    final longitude = _parseCoordinate(value['lon']);
    final address = value['address'];
    String? addressPart(String key) {
      final part = address is Map<String, dynamic> ? address[key] : null;
      return part is String && part.trim().isNotEmpty ? part.trim() : null;
    }

    final locality = <String>[];
    for (final field in [
      'suburb',
      'city_district',
      'city',
      'town',
      'village',
      'municipality',
      'county',
      'state',
      'postcode',
      'country',
    ]) {
      final part = addressPart(field);
      if (part != null &&
          !locality.any((item) => item.toLowerCase() == part.toLowerCase())) {
        locality.add(part);
      }
    }

    if (displayName.isEmpty ||
        latitude == null ||
        longitude == null ||
        !_coordinatesAreValid(latitude, longitude)) {
      throw GeocodingException(
        kind: GeocodingErrorKind.invalidResponse,
        message: '$operation result contains invalid place data.',
      );
    }

    return PlaceSearchResult(
      displayName: displayName,
      latitude: latitude,
      longitude: longitude,
      houseNumber: addressPart('house_number'),
      road:
          addressPart('road') ??
          addressPart('pedestrian') ??
          addressPart('residential'),
      locality: List.unmodifiable(locality),
    );
  }

  double? _parseCoordinate(dynamic value) {
    if (value is num) {
      return value.toDouble();
    }
    if (value is String) {
      return double.tryParse(value);
    }
    return null;
  }

  void _validateCoordinates(double latitude, double longitude) {
    if (!_coordinatesAreValid(latitude, longitude)) {
      throw const GeocodingException(
        kind: GeocodingErrorKind.invalidRequest,
        message: 'Coordinates are outside the valid latitude/longitude range.',
      );
    }
  }

  bool _coordinatesAreValid(double latitude, double longitude) {
    return latitude.isFinite &&
        longitude.isFinite &&
        latitude >= -90 &&
        latitude <= 90 &&
        longitude >= -180 &&
        longitude <= 180;
  }

  String _languagePreference(String languageCode) {
    final normalizedLanguageCode = languageCode
        .trim()
        .toLowerCase()
        .split(RegExp('[-_]'))
        .first;
    return normalizedLanguageCode == 'vi' ? 'vi,en' : 'en,vi';
  }
}
