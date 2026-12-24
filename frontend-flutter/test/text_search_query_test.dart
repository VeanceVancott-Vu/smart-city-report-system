import 'package:flutter_test/flutter_test.dart';
import 'package:smart_city_report_frontend/src/core/search/text_search_query.dart';

void main() {
  test('matches Vietnamese names without accents in either direction', () {
    expect(TextSearchQuery('DEN DUONG').matches(['Đèn đường']), isTrue);
    expect(TextSearchQuery('ĐÈN ĐƯỜNG').matches(['den duong']), isTrue);
    expect(TextSearchQuery('ro ri nuoc').matches(['Rò rỉ nước']), isTrue);
    expect(TextSearchQuery('rac thai').matches(['Rác thải']), isTrue);
    expect(TextSearchQuery('cay gay do').matches(['Cây gãy đổ']), isTrue);
  });

  test('matches decomposed Vietnamese Unicode characters', () {
    const decomposedName = 'Đe\u0300n đu\u031bo\u031b\u0300ng';
    expect(TextSearchQuery('den duong').matches([decomposedName]), isTrue);
    expect(TextSearchQuery(decomposedName).matches(['Đèn đường']), isTrue);
  });

  test('ignores repeated spaces and punctuation', () {
    expect(
      TextSearchQuery('  hu---hong / duong  ').matches(['Hư hỏng: đường']),
      isTrue,
    );
  });

  test('matches all terms across fields without requiring their order', () {
    expect(
      TextSearchQuery(
        'nguyen hong duong',
      ).matches(['Đường bị hỏng', 'Nguyễn Huệ']),
      isTrue,
    );
    expect(
      TextSearchQuery(
        'nguyen hong den',
      ).matches(['Đường bị hỏng', 'Nguyễn Huệ']),
      isFalse,
    );
  });

  test('keeps partial word search and numbers', () {
    expect(TextSearchQuery('nguy 12').matches(['12 Nguyễn Huệ']), isTrue);
    expect(TextSearchQuery('nguy 13').matches(['12 Nguyễn Huệ']), isFalse);
  });

  test('empty or separator-only queries match all reports', () {
    for (final query in ['', '  ', '--- / ']) {
      expect(TextSearchQuery(query).matches([]), isTrue);
    }
  });
}
