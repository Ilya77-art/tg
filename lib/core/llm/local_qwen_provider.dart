import 'dart:async';
import 'dart:io';

import 'package:llamadart/llamadart.dart';

import '../cancel_token.dart';
import 'llm_provider.dart';
import 'qwen_model_catalog.dart';

/// On-device instruct model (Qwen3-4B or Gemma 3 4B, GGUF Q4_K_M) through llama.cpp (`llamadart`).
///
/// * Inference runs in llamadart's worker isolate / native threads, so the
///   UI isolate stays responsive;
/// * JSON output is enforced with a GBNF grammar compiled from the JSON
///   schema (`responseFormat: json_schema`), so even a small model cannot
///   produce syntactically invalid JSON;
/// * the model is loaded lazily on first use and kept in memory until
///   [unload] / [dispose] (e.g. when the user switches to Gemini);
/// * the context after each long system prompt is kept in a file
///   ([prefixDir]): a search asks for a plan, a ranking and explanations,
///   each with its own system prompt, and llama.cpp reuses only the start
///   of the prompt it has just read, so each switch made the model read a
///   thousand tokens again (about half a minute on a 4-core CPU).
class LocalQwenProvider implements LlmProvider {
  LocalQwenProvider({
    required this.spec,
    required this.modelPath,
    this.contextSize = 6144,
    this.prefixDir,
    this.seed = 7,
  });

  /// Sampler seed for JSON answers: the same query gets the same reading.
  final int seed;

  final QwenModelSpec spec;

  /// Returns the path of the downloaded GGUF or `null` if not installed.
  final Future<String?> Function() modelPath;
  final int contextSize;

  /// A directory for the kept contexts (`null`: none are kept).
  final Future<Directory?> Function()? prefixDir;

  /// System prompts shorter than this are cheaper to read again than to
  /// load from a file.
  static const prefixMinChars = 1200;

  /// The file with the context after each system prompt.
  final Map<String, String> _prefixFiles = {};

  /// The system prompt the context now starts with, if known.
  String? _contextSystem;

  LlamaEngine? _engine;
  String? _loadedPath;
  Future<LlamaEngine>? _loading;

  @override
  String get name => '${spec.title} · локально';

  @override
  bool get isLocal => true;

  bool get isLoaded => _engine != null;

  @override
  Future<LlmStatus> status() async {
    if (_engine != null) return const LlmStatus(LlmReadiness.ready);
    if (_loading != null) return const LlmStatus(LlmReadiness.loading, 'Модель загружается в память…');
    final path = await modelPath();
    if (path == null) {
      return LlmStatus(LlmReadiness.needsModelDownload, 'Скачайте ${spec.title} (${spec.sizeLabel}) в настройках');
    }
    return const LlmStatus(LlmReadiness.ready);
  }

  /// Loads the model into memory ahead of the first query.
  Future<void> warmUp() async => _ensureLoaded();

  Future<LlamaEngine> _ensureLoaded() async {
    final path = await modelPath();
    if (path == null) {
      throw LlmException(
        LlmErrorKind.noModel,
        'Модель ${spec.title} не скачана. Откройте настройки → Локальная модель.',
      );
    }
    final engine = _engine;
    if (engine != null && _loadedPath == path) return engine;
    if (engine != null) await unload();
    return _loading ??= _load(path).whenComplete(() => _loading = null);
  }

  Future<LlamaEngine> _load(String path) async {
    try {
      final engine = await LlamaEngine.load(
        LlamaModel(ModelSource.path(path)),
        params: ModelParams(contextSize: contextSize),
      );
      _engine = engine;
      _loadedPath = path;
      await _sweep();
      return engine;
    } on LlamaException catch (e) {
      throw LlmException(LlmErrorKind.modelLoad, 'Не удалось загрузить модель: ${e.toString()}');
    } catch (e) {
      throw LlmException(LlmErrorKind.modelLoad, 'Не удалось загрузить модель: $e');
    }
  }

  @override
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  }) async {
    final engine = await _ensureLoaded();
    final output = LlamaStructuredOutput<Map<String, dynamic>>.jsonSchema(
      schema: Map<String, dynamic>.from(schema),
      decoder: (m) => m,
      name: 'scenario_matches',
    );
    return _run(
      engine,
      system,
      user,
      GenerationParams(maxTokens: maxTokens, temp: 0.15, topP: 0.9, penalty: 1.05, seed: seed),
      responseFormat: output.responseFormat,
      cancel: cancel,
    );
  }

  @override
  Future<String> generateText({
    required String system,
    required String user,
    int maxTokens = 700,
    CancelToken? cancel,
  }) async {
    final engine = await _ensureLoaded();
    return _run(
      engine,
      system,
      user,
      GenerationParams(maxTokens: maxTokens, temp: 0.4, topP: 0.9, penalty: 1.1),
      cancel: cancel,
    );
  }

  Future<String> _run(
    LlamaEngine engine,
    String system,
    String user,
    GenerationParams params, {
    Map<String, dynamic>? responseFormat,
    CancelToken? cancel,
  }) async {
    // llama.cpp runs one generation at a time: a request that comes while a
    // cancelled or timed-out one is still winding down waits for it instead
    // of failing with "generation is already in progress".
    final previous = _tail;
    final done = Completer<void>();
    _tail = done.future;
    try {
      await previous;
      return await _generate(engine, system, user, params, responseFormat: responseFormat, cancel: cancel);
    } finally {
      done.complete();
    }
  }

  Future<void> _tail = Future.value();

  Future<String> _generate(
    LlamaEngine engine,
    String system,
    String user,
    GenerationParams params, {
    Map<String, dynamic>? responseFormat,
    CancelToken? cancel,
  }) async {
    if (cancel?.isCancelled ?? false) {
      throw const LlmException(LlmErrorKind.cancelled, 'Запрос отменён');
    }
    cancel?.onCancel(engine.cancelGeneration);
    try {
      await _enterPrefix(engine, system, responseFormat);
      _contextSystem = null;
      final text = await engine
          .create(
            _messages(system, user),
            params: params,
            responseFormat: responseFormat,
            enableThinking: false,
          )
          .text();
      _contextSystem = system;
      if (cancel?.isCancelled ?? false) {
        throw const LlmException(LlmErrorKind.cancelled, 'Запрос отменён');
      }
      return text;
    } on LlmException {
      rethrow;
    } on LlamaException catch (e) {
      throw LlmException(LlmErrorKind.unknown, 'Ошибка локальной модели: $e');
    }
  }

  static List<LlamaChatMessage> _messages(String system, String user) => [
    LlamaChatMessage.fromText(role: LlamaChatRole.system, text: system),
    LlamaChatMessage.fromText(role: LlamaChatRole.user, text: user),
  ];

  /// Makes the context start with [system]: as it is, from its file, or,
  /// the first time, by reading the prompt once with a one-token answer and
  /// keeping the result in a file. Any failure leaves llama.cpp to read the
  /// prompt as usual.
  Future<void> _enterPrefix(LlamaEngine engine, String system, Map<String, dynamic>? responseFormat) async {
    if (_contextSystem == system || system.length < prefixMinChars) return;
    if (!engine.supportsStatePersistence) return;
    final kept = _prefixFiles[system];
    if (kept != null) {
      _contextSystem = null;
      try {
        await engine.stateLoadFile(kept, tokenCapacity: contextSize);
        _contextSystem = system;
      } catch (_) {
        _prefixFiles.remove(system);
        _delete(kept);
      }
      return;
    }
    final dir = await prefixDir?.call();
    if (dir == null) return;
    try {
      // The tokens of the system prompt: where the prompts for two
      // different user messages part.
      Future<List<int>> tokens(String user) async => engine.tokenize(
        (await engine.chatTemplate(_messages(system, user), enableThinking: false, responseFormat: responseFormat))
            .prompt,
      );
      final a = await tokens('a');
      final b = await tokens('b');
      var n = 0;
      while (n < a.length && n < b.length && a[n] == b[n]) {
        n++;
      }
      if (n < 32) return;
      _contextSystem = null;
      await engine
          .create(
            _messages(system, 'a'),
            params: const GenerationParams(maxTokens: 1, temp: 0),
            enableThinking: false,
          )
          .text();
      final path = '${dir.path}/llm-prefix-${system.hashCode.toUnsigned(32)}-${_prefixFiles.length}.kv';
      if (await engine.stateSaveFile(path, tokens: a.sublist(0, n))) {
        _prefixFiles[system] = path;
        _contextSystem = system;
      }
    } catch (_) {
      // Kept contexts only save time.
    }
  }

  /// Removes contexts kept by an earlier run that ended without [unload].
  Future<void> _sweep() async {
    try {
      final dir = await prefixDir?.call();
      if (dir == null || !dir.existsSync()) return;
      for (final f in dir.listSync().whereType<File>()) {
        final name = f.uri.pathSegments.last;
        if (name.startsWith('llm-prefix-') && name.endsWith('.kv') && !_prefixFiles.containsValue(f.path)) {
          _delete(f.path);
        }
      }
    } catch (_) {}
  }

  static void _delete(String path) {
    try {
      File(path).deleteSync();
    } catch (_) {}
  }

  Future<void> unload() async {
    final e = _engine;
    _engine = null;
    _loadedPath = null;
    _contextSystem = null;
    for (final path in _prefixFiles.values) {
      _delete(path);
    }
    _prefixFiles.clear();
    await e?.dispose();
  }

  @override
  Future<void> dispose() => unload();
}
