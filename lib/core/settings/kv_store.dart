import 'package:shared_preferences/shared_preferences.dart';

/// Minimal key-value persistence used by [AppSettings].
abstract interface class KvStore {
  Future<String?> getString(String key);
  Future<int?> getInt(String key);
  Future<bool?> getBool(String key);
  Future<void> setString(String key, String value);
  Future<void> setInt(String key, int value);
  Future<void> setBool(String key, bool value);
}

class PrefsKvStore implements KvStore {
  PrefsKvStore([SharedPreferencesAsync? prefs]) : _p = prefs ?? SharedPreferencesAsync();
  final SharedPreferencesAsync _p;

  @override
  Future<String?> getString(String key) => _p.getString(key);
  @override
  Future<int?> getInt(String key) => _p.getInt(key);
  @override
  Future<bool?> getBool(String key) => _p.getBool(key);
  @override
  Future<void> setString(String key, String value) => _p.setString(key, value);
  @override
  Future<void> setInt(String key, int value) => _p.setInt(key, value);
  @override
  Future<void> setBool(String key, bool value) => _p.setBool(key, value);
}

class MemoryKvStore implements KvStore {
  final Map<String, Object> data = {};

  @override
  Future<String?> getString(String key) async => data[key] as String?;
  @override
  Future<int?> getInt(String key) async => data[key] as int?;
  @override
  Future<bool?> getBool(String key) async => data[key] as bool?;
  @override
  Future<void> setString(String key, String value) async => data[key] = value;
  @override
  Future<void> setInt(String key, int value) async => data[key] = value;
  @override
  Future<void> setBool(String key, bool value) async => data[key] = value;
}
