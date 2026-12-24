import 'package:flutter_test/flutter_test.dart';
import 'package:smart_city_report_frontend/src/core/location/geocoding_service.dart';

void main() {
  const street = PlaceSearchResult(
    displayName: 'Vùng Trung 16, Phường Ngũ Hành Sơn, Đà Nẵng',
    latitude: 15.9855944,
    longitude: 108.2614613,
    road: 'Vùng Trung 16',
    locality: ['Phường Ngũ Hành Sơn', 'Đà Nẵng'],
  );

  test(
    'keeps 08 in the report address without claiming a house-level match',
    () {
      final place = street.forQuery('08 Vùng Trung 16');
      expect(
        place.addressForReport,
        '08 Vùng Trung 16, Phường Ngũ Hành Sơn, Đà Nẵng',
      );
      expect(place.requestedHouseNumber, '08');
      expect(place.houseNumber, isNull);
      expect(place.matchesRequestedHouseNumber, isFalse);
      expect(place.requiresPrecisePin, isTrue);
    },
  );

  test('retains the full entered address including its house number', () {
    const address =
        '08 Vùng Trung 16, khu đô thị Phú Mỹ An, Ngũ Hành Sơn, Đà Nẵng';
    expect(street.forQuery(address).addressForReport, address);
  });

  test(
    'a provider house 8 matches entered 08 while preserving the leading zero',
    () {
      final house = const PlaceSearchResult(
        displayName: '8, Vùng Trung 16, Đà Nẵng',
        latitude: 16,
        longitude: 108,
        houseNumber: '8',
        road: 'Vùng Trung 16',
        locality: ['Đà Nẵng'],
      ).forQuery('08 Vùng Trung 16');
      expect(house.matchesRequestedHouseNumber, isTrue);
      expect(house.requiresPrecisePin, isFalse);
      expect(house.addressForReport, '08 Vùng Trung 16, Đà Nẵng');
    },
  );

  test('another house number is not treated as the requested house', () {
    final house = const PlaceSearchResult(
      displayName: '10, Vùng Trung 16, Đà Nẵng',
      latitude: 16,
      longitude: 108,
      houseNumber: '10',
    ).forQuery('08 Vùng Trung 16');
    expect(house.requiresPrecisePin, isTrue);
    expect(house.addressForReport, '08 Vùng Trung 16, Đà Nẵng');
  });

  test(
    'street numbers in the road name are not confused with house numbers',
    () {
      final place = street.forQuery('Vùng Trung 16');
      expect(place.requestedHouseNumber, isNull);
      expect(place.requiresPrecisePin, isFalse);
      expect(place.addressForReport, street.displayName);
    },
  );

  test(
    'a house with the same number on another road is not an exact match',
    () {
      final place = const PlaceSearchResult(
        displayName: '8 Nguyễn Huệ, Đà Nẵng',
        latitude: 16,
        longitude: 108,
        houseNumber: '8',
        road: 'Nguyễn Huệ',
      ).forQuery('08 Vùng Trung 16');
      expect(place.matchesRequestedHouseNumber, isFalse);
      expect(place.requiresPrecisePin, isTrue);
    },
  );

  test('parses house prefixes and alley or letter suffixes', () {
    expect(PlaceSearchResult.houseNumberIn('Số nhà 08 Vùng Trung 16'), '08');
    expect(PlaceSearchResult.houseNumberIn('Số 08A Vùng Trung 16'), '08A');
    expect(PlaceSearchResult.houseNumberIn('12/3A Nguyễn Huệ'), '12/3A');
    expect(PlaceSearchResult.houseNumberIn('08-10 Nguyễn Huệ'), '08-10');
  });
}
