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
  AppSettings({KvStore? store, int? cores}) : _prefs = store ?? PrefsKvStore(), cores = cores ?? _safeCores();

  final KvStore _prefs;
  final int cores;

  LlmMode _llmMode = LlmMode.localQwen;
  QwenModelSpec _qwenModel = QwenModelSpec.qwen3_4b;
  String _geminiModel = GeminiProvider.defaultModel;
  String _reasoningModel = GeminiProvider.defaultReasoningModel;
  bool _agentRouting = true;
  EnginePreset _preset = EnginePreset.balanced;
  EngineConfig _custom = const EngineConfig(threads: 2, hashMb: 64, multiPv: 5, depth: 18);
  bool _useMovetime = false;
  int _maxResults = 5;
  int _localCandidates = 6;
  bool _engineEnabled = true;
  bool _cloudEval = true;
  bool _tablebase = true;
  bool _searchTried = false;
  bool _humanMoves = true;
  bool _gameReview = true;
  int _maiaRating = 1500;

  LlmMode get llmMode => _llmMode;
  QwenModelSpec get qwenModel => _qwenModel;
  String get geminiModel => _geminiModel;

  /// The Gemini model that thinks and writes the answer over the cards;
  /// empty for no answer.
  String get reasoningModel => _reasoningModel;

  /// The fast model picks the tool for a request (function calling);
  /// off, rules route.
  bool get agentRouting => _agentRouting;
  EnginePreset get preset => _preset;
  EngineConfig get customConfig => _custom;
  bool get useMovetime => _useMovetime;
  int get maxResults => _maxResults;
  int get localCandidates => _localCandidates;

  /// Engine lines are computed for every position while this is on.
  bool get engineEnabled => _engineEnabled;

  /// Use the lichess cloud evaluation when it is deep enough (the position's
  /// FEN is sent to lichess.org).
  bool get cloudEval => _cloudEval;

  /// Look endgames with up to 7 pieces up in the lichess tablebases.
  bool get tablebase => _tablebase;

  /// The user has run a search at least once (the pull-down hint is hidden).
  bool get searchTried => _searchTried;

  /// Show what people of [maiaRating] would play (the Maia network,
  /// downloaded from GitHub on first use).
  bool get humanMoves => _humanMoves;

  /// Analyse the main line of the game in the background, once, when the
  /// engine is free: evaluation graph, accuracy, marks of mistakes.
  bool get gameReview => _gameReview;

  /// Rating whose moves the Maia network predicts (1100–1900).
  int get maiaRating => _maiaRating;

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
    _reasoningModel = await p.getString('gemini_reasoning_model') ?? _reasoningModel;
    _agentRouting = await p.getBool('agent_routing') ?? _agentRouting;
    _preset = _enumByName(EnginePreset.values, await p.getString('engine_preset')) ?? _preset;
    _useMovetime = await p.getBool('use_movetime') ?? false;
    _maxResults = await p.getInt('max_results') ?? _maxResults;
    _localCandidates = await p.getInt('local_candidates') ?? _localCandidates;
    _engineEnabled = await p.getBool('engine_enabled') ?? _engineEnabled;
    _cloudEval = await p.getBool('cloud_eval') ?? _cloudEval;
    _tablebase = await p.getBool('tablebase') ?? _tablebase;
    _searchTried = await p.getBool('search_tried') ?? _searchTried;
    _humanMoves = await p.getBool('human_moves') ?? _humanMoves;
    _gameReview = await p.getBool('game_review') ?? _gameReview;
    _maiaRating = (await p.getInt('maia_rating') ?? _maiaRating).clamp(1100, 1900);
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

  Future<void> markSearchTried() async {
    if (_searchTried) return;
    _searchTried = true;
    notifyListeners();
    await _prefs.setBool('search_tried', true);
  }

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

  Future<void> setReasoningModel(String v) async {
    _reasoningModel = v;
    notifyListeners();
    await _prefs.setString('gemini_reasoning_model', v);
  }

  Future<void> setAgentRouting(bool v) async {
    _agentRouting = v;
    notifyListeners();
    await _prefs.setBool('agent_routing', v);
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

  Future<void> setCloudEval(bool v) async {
    _cloudEval = v;
    notifyListeners();
    await _prefs.setBool('cloud_eval', v);
  }

  Future<void> setTablebase(bool v) async {
    _tablebase = v;
    notifyListeners();
    await _prefs.setBool('tablebase', v);
  }

  Future<void> setGameReview(bool v) async {
    _gameReview = v;
    notifyListeners();
    await _prefs.setBool('game_review', v);
  }

  Future<void> setHumanMoves(bool v) async {
    _humanMoves = v;
    notifyListeners();
    await _prefs.setBool('human_moves', v);
  }

  Future<void> setMaiaRating(int v) async {
    _maiaRating = v.clamp(1100, 1900);
    notifyListeners();
    await _prefs.setInt('maia_rating', _maiaRating);
  }

  Future<void> setLocalCandidates(int v) async {
    _localCandidates = v;
    notifyListeners();
    await _prefs.setInt('local_candidates', v);
  }
}
