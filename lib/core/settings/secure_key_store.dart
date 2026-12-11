import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// Where the Gemini API key and the lichess token live.
abstract interface class ApiKeyStore {
  Future<String?> readGeminiKey();
  Future<void> writeGeminiKey(String key);
  Future<void> deleteGeminiKey();

  /// Personal lichess API token (no scopes needed) for the masters database.
  Future<String?> readLichessToken();
  Future<void> writeLichessToken(String token);
  Future<void> deleteLichessToken();
}

/// Platform keystore: Android Keystore-backed encrypted storage / iOS
/// Keychain (this device only). The key is never written to
/// SharedPreferences, logs or prompts.
class SecureKeyStore implements ApiKeyStore {
  SecureKeyStore([FlutterSecureStorage? storage])
      : _storage = storage ??
            const FlutterSecureStorage(
              iOptions: IOSOptions(accessibility: KeychainAccessibility.first_unlock_this_device),
            );

  static const _geminiKey = 'gemini_api_key';
  static const _lichessKey = 'lichess_token';
  final FlutterSecureStorage _storage;

  @override
  Future<String?> readGeminiKey() async {
    final v = await _storage.read(key: _geminiKey);
    return (v == null || v.trim().isEmpty) ? null : v.trim();
  }

  @override
  Future<void> writeGeminiKey(String key) => _storage.write(key: _geminiKey, value: key.trim());

  @override
  Future<void> deleteGeminiKey() => _storage.delete(key: _geminiKey);

  @override
  Future<String?> readLichessToken() async {
    final v = await _storage.read(key: _lichessKey);
    return (v == null || v.trim().isEmpty) ? null : v.trim();
  }

  @override
  Future<void> writeLichessToken(String token) => _storage.write(key: _lichessKey, value: token.trim());

  @override
  Future<void> deleteLichessToken() => _storage.delete(key: _lichessKey);
}

/// In-memory implementation for tests.
class MemoryKeyStore implements ApiKeyStore {
  MemoryKeyStore([this._key, this._lichess]);
  String? _key;
  String? _lichess;

  @override
  Future<String?> readGeminiKey() async => _key;

  @override
  Future<void> writeGeminiKey(String key) async => _key = key.trim();

  @override
  Future<void> deleteGeminiKey() async => _key = null;

  @override
  Future<String?> readLichessToken() async => _lichess;

  @override
  Future<void> writeLichessToken(String token) async => _lichess = token.trim();

  @override
  Future<void> deleteLichessToken() async => _lichess = null;
}
