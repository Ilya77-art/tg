import 'dart:io' show Platform;

import 'package:flutter/foundation.dart';

import '../engine/engine_models.dart';
import '../engine/engine_presets.dart';
import '../llm/gemini_provider.dart';
import '../llm/llm_provider.dart';
import '../llm/qwen_model_catalog.dart';
import 'kv_store.dart';

/// User preferences (non-secret). Persisted in SharedPreferences.
class AppSettings extends ChangeNotifier {
  AppSettings({KvStore? store, int? cores})
      : _prefs = store ?? PrefsKvStore(),
        cores = cores ?? _safeCores();

  final KvStore _prefs;
  final int cores;

  LlmMode _llmMode = LlmMode.localQwen;
  QwenModelSpec _qwenModel = QwenModelSpec.qwen15b;
  String _geminiModel = GeminiProvider.defaultModel;
  EnginePreset _preset = EnginePreset.balanced;
  EngineConfig _custom = const EngineConfig(threads: 2, hashMb: 64, multiPv: 5, depth: 18);
  bool _useMovetime = false;
  int _maxResults = 5;
  int _localCandidates = 6;
  bool _engineEnabled = true;

  LlmMode get llmMode => _llmMode;
  QwenModelSpec get qwenModel => _qwenModel;
  String get geminiModel => _geminiModel;
  EnginePreset get preset => _preset;
  EngineConfig get customConfig => _custom;
  bool get useMovetime => _useMovetime;
  int get maxResults => _maxResults;
  int get localCandidates => _localCandidates;

  /// Engine lines are computed for every position while this is on.
  bool get engineEnabled => _engineEnabled;

  /// Effective UCI config for the current preset.
  EngineConfig get engineConfig {
    final base = _preset.config(cores: cores, custom: _custom);
    if (_preset == EnginePreset.custom && _useMovetime) {
      return base.copyWith(clearDepth: true, movetimeMs: base.movetimeMs ?? 5000);
    }
    return base;
  }

  static int _safeCores() {
    try {
      return Platform.numberOfProcessors;
    } catch (_) {
      return 4;
    }
  }

  Future<void> load() async {
    final p = _prefs;
    _llmMode = _enumByName(LlmMode.values, await p.getString('llm_mode')) ?? _llmMode;
    _qwenModel = _enumByName(QwenModelSpec.values, await p.getString('qwen_model')) ?? _qwenModel;
    _geminiModel = await p.getString('gemini_model') ?? _geminiModel;
    _preset = _enumByName(EnginePreset.values, await p.getString('engine_preset')) ?? _preset;
    _useMovetime = await p.getBool('use_movetime') ?? false;
    _maxResults = await p.getInt('max_results') ?? _maxResults;
    _localCandidates = await p.getInt('local_candidates') ?? _localCandidates;
    _engineEnabled = await p.getBool('engine_enabled') ?? _engineEnabled;
    final threads = await p.getInt('custom_threads');
    final hash = await p.getInt('custom_hash');
    final multipv = await p.getInt('custom_multipv');
    final depth = await p.getInt('custom_depth');
    final movetime = await p.getInt('custom_movetime');
    _custom = EngineConfig(
      threads: (threads ?? _custom.threads).clamp(1, cores),
      hashMb: hash ?? _custom.hashMb,
      multiPv: (multipv ?? _custom.multiPv).clamp(EngineLimits.minMultiPv, EngineLimits.maxMultiPv),
      depth: depth ?? _custom.depth,
      movetimeMs: movetime ?? 5000,
    );
    notifyListeners();
  }

  static T? _enumByName<T extends Enum>(List<T> values, String? name) =>
      name == null ? null : values.where((v) => v.name == name).firstOrNull;

  Future<void> setLlmMode(LlmMode v) async {
    _llmMode = v;
    notifyListeners();
    await _prefs.setString('llm_mode', v.name);
  }

  Future<void> setQwenModel(QwenModelSpec v) async {
    _qwenModel = v;
    notifyListeners();
    await _prefs.setString('qwen_model', v.name);
  }

  Future<void> setGeminiModel(String v) async {
    _geminiModel = v;
    notifyListeners();
    await _prefs.setString('gemini_model', v);
  }

  Future<void> setPreset(EnginePreset v) async {
    _preset = v;
    notifyListeners();
    await _prefs.setString('engine_preset', v.name);
  }

  Future<void> setUseMovetime(bool v) async {
    _useMovetime = v;
    notifyListeners();
    await _prefs.setBool('use_movetime', v);
  }

  Future<void> setCustom({int? threads, int? hashMb, int? multiPv, int? depth, int? movetimeMs}) async {
    _custom = EngineConfig(
      threads: threads ?? _custom.threads,
      hashMb: hashMb ?? _custom.hashMb,
      multiPv: (multiPv ?? _custom.multiPv).clamp(EngineLimits.minMultiPv, EngineLimits.maxMultiPv),
      depth: depth ?? _custom.depth ?? 18,
      movetimeMs: movetimeMs ?? _custom.movetimeMs ?? 5000,
    );
    notifyListeners();
    await _prefs.setInt('custom_threads', _custom.threads);
    await _prefs.setInt('custom_hash', _custom.hashMb);
    await _prefs.setInt('custom_multipv', _custom.multiPv);
    await _prefs.setInt('custom_depth', _custom.depth!);
    await _prefs.setInt('custom_movetime', _custom.movetimeMs!);
  }

  Future<void> setMaxResults(int v) async {
    _maxResults = v;
    notifyListeners();
    await _prefs.setInt('max_results', v);
  }

  Future<void> setEngineEnabled(bool v) async {
    _engineEnabled = v;
    notifyListeners();
    await _prefs.setBool('engine_enabled', v);
  }

  Future<void> setLocalCandidates(int v) async {
    _localCandidates = v;
    notifyListeners();
    await _prefs.setInt('local_candidates', v);
  }
}
