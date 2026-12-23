import 'dart:convert';
import 'dart:math';
import 'package:http/http.dart' as http;
import '../../../core/services/api_service.dart';
import '../../auth/data/token_storage.dart';

class DuplicateApiService extends ApiService {
  DuplicateApiService({http.Client? client, TokenStorage? tokenStorage})
    : _client = client ?? http.Client(),
      _tokens = tokenStorage ?? const SecureTokenStorage();
  final http.Client _client;
  final TokenStorage _tokens;
  static String requestKey() {
    final random = Random.secure();
    final b = List<int>.generate(16, (_) => random.nextInt(256));
    b[6] = (b[6] & 15) | 64;
    b[8] = (b[8] & 63) | 128;
    final h = b.map((n) => n.toRadixString(16).padLeft(2, '0')).join();
    return '${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}';
  }

  Future<dynamic> call(String path, {Map<String, dynamic>? body}) async {
    final token = await _tokens.readToken();
    final headers = {
      'Authorization': 'Bearer $token',
      'Content-Type': 'application/json',
    };
    final uri = Uri.parse('${baseUrl.replaceFirst(RegExp(r'/$'), '')}$path');
    final response =
        await (body == null
                ? _client.get(uri, headers: headers)
                : _client.post(uri, headers: headers, body: jsonEncode(body)))
            .timeout(const Duration(seconds: 11));
    final decoded = jsonDecode(response.body);
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw Exception(
        decoded is Map
            ? decoded['message'] ?? 'Yêu cầu thất bại'
            : 'Yêu cầu thất bại',
      );
    }
    return decoded;
  }
}
