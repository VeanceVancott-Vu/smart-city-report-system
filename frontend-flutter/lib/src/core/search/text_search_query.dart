/// Matches all query terms across fields, regardless of their order or accents.
class TextSearchQuery {
  TextSearchQuery(String query)
    : _terms = _normalize(
        query,
      ).split(' ').where((term) => term.isNotEmpty).toSet();

  final Set<String> _terms;

  static final _vietnameseLetters = <RegExp, String>{
    RegExp('[àáảãạăằắẳẵặâầấẩẫậ]'): 'a',
    RegExp('[èéẻẽẹêềếểễệ]'): 'e',
    RegExp('[ìíỉĩị]'): 'i',
    RegExp('[òóỏõọôồốổỗộơờớởỡợ]'): 'o',
    RegExp('[ùúủũụưừứửữự]'): 'u',
    RegExp('[ỳýỷỹỵ]'): 'y',
    RegExp('đ'): 'd',
  };
  static final _combiningMarks = RegExp(r'[\u0300-\u036f]');
  static final _separators = RegExp(r'[^\p{L}\p{N}]+', unicode: true);

  static String _normalize(String value) {
    var normalized = value.toLowerCase();
    for (final entry in _vietnameseLetters.entries) {
      normalized = normalized.replaceAll(entry.key, entry.value);
    }
    return normalized
        .replaceAll(_combiningMarks, '')
        .replaceAll(_separators, ' ')
        .trim();
  }

  bool matches(Iterable<String> fields) {
    if (_terms.isEmpty) return true;
    final searchableText = fields.map(_normalize).join(' ');
    return _terms.every(searchableText.contains);
  }
}
