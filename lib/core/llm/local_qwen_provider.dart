import 'dart:async';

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
///   [unload] / [dispose] (e.g. when the user switches to Gemini).
class LocalQwenProvider implements LlmProvider {
  LocalQwenProvider({
    required this.spec,
    required this.modelPath,
    this.contextSize = 6144,
  });

  final QwenModelSpec spec;

  /// Returns the path of the downloaded GGUF or `null` if not installed.
  final Future<String?> Function() modelPath;
  final int contextSize;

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
      GenerationParams(maxTokens: maxTokens, temp: 0.15, topP: 0.9, penalty: 1.05),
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
      final text = await engine
          .create(
            [
              LlamaChatMessage.fromText(role: LlamaChatRole.system, text: system),
              LlamaChatMessage.fromText(role: LlamaChatRole.user, text: user),
            ],
            params: params,
            responseFormat: responseFormat,
            enableThinking: false,
          )
          .text();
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

  Future<void> unload() async {
    final e = _engine;
    _engine = null;
    _loadedPath = null;
    await e?.dispose();
  }

  @override
  Future<void> dispose() => unload();
}
