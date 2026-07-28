import 'dart:convert';

import 'package:http/http.dart' as http;

import '../config/api_config.dart';
import '../../features/auth/data/token_storage.dart';
import 'upload_content_type.dart';

class ImageQualityResult {
  const ImageQualityResult({required this.decision, required this.message, required this.issues});
  final String decision;
  final String message;
  final List<String> issues;
  bool get isRejected => decision == 'REJECT';
  bool get isWarning => decision == 'WARNING';

  factory ImageQualityResult.fromJson(Map<String, dynamic> json) => ImageQualityResult(
    decision: json['decision'] as String? ?? 'REJECT',
    message: json['message'] as String? ?? 'Image quality check failed.',
    issues: (json['issues'] as List<dynamic>? ?? const []).map((item) => (item as Map<String, dynamic>)['code'] as String? ?? '').where((code) => code.isNotEmpty).toList(growable: false),
  );
}

class ImageQualityApiException implements Exception {
  const ImageQualityApiException(this.message);
  final String message;
  @override String toString() => message;
}

class BackendImageQualityApiService {
  BackendImageQualityApiService({TokenStorage tokenStorage = const SecureTokenStorage(), http.Client? client}) : _tokenStorage = tokenStorage, _client = client ?? http.Client();
  final TokenStorage _tokenStorage;
  final http.Client _client;

  Future<ImageQualityResult> check({required String filename, required List<int> bytes, required String context, String? category}) async {
    final token = await _tokenStorage.readToken();
    if (token == null || token.isEmpty) throw const ImageQualityApiException('Please log in again.');
    final base = ApiConfig.requireBaseUrl().replaceFirst(RegExp(r'/$'), '');
    final request = http.MultipartRequest('POST', Uri.parse('$base/api/ai/images/quality-check'))
      ..headers.addAll({'Accept': 'application/json', 'Authorization': 'Bearer $token'})
      ..fields['context'] = context
      ..files.add(http.MultipartFile.fromBytes('file', bytes, filename: filename, contentType: uploadContentTypeForFilename(filename)));
    if (category != null) request.fields['category'] = category;
    final response = await http.Response.fromStream(await _client.send(request));
    final decoded = jsonDecode(response.body);
    if (response.statusCode < 200 || response.statusCode >= 300 || decoded is! Map<String, dynamic>) {
      final message = decoded is Map<String, dynamic> ? decoded['message'] : null;
      throw ImageQualityApiException(message is String ? message : 'Image quality check failed.');
    }
    return ImageQualityResult.fromJson(decoded);
  }
}
