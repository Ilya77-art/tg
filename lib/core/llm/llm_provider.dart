import '../cancel_token.dart';

/// Which language-model backend the user selected in settings.
enum LlmMode {
  localQwen('Локально (Qwen, оффлайн)'),
  gemini('Облако (Gemini API)'),
  off('Без LLM (только детерминированный ранжировщик)');

  const LlmMode(this.title);
  final String title;
}

enum LlmErrorKind {
  noApiKey,
  invalidApiKey,
  noModel,
  modelLoad,
  network,
  rateLimited,
  timeout,
  blocked,
  badResponse,
  cancelled,
  unknown,
}

class LlmException implements Exception {
  const LlmException(this.kind, this.message);

  final LlmErrorKind kind;

  /// User-facing (Russian) message.
  final String message;

  @override
  String toString() => 'LlmException(${kind.name}): $message';
}

enum LlmReadiness { ready, needsApiKey, needsModelDownload, loading, error }

class LlmStatus {
  const LlmStatus(this.readiness, [this.detail]);
  final LlmReadiness readiness;
  final String? detail;
  bool get isReady => readiness == LlmReadiness.ready;
}

/// Common interface of [LocalQwenProvider] and [GeminiProvider].
///
/// Providers only *generate text*; prompt construction, JSON validation and
/// grounding checks live in the matching layer so that both backends are held
/// to exactly the same rules.
abstract interface class LlmProvider {
  /// Display name, e.g. `Qwen2.5-1.5B · локально`.
  String get name;

  bool get isLocal;

  Future<LlmStatus> status();

  /// Returns raw model output that must be a JSON document matching
  /// [schema] (standard JSON Schema subset: object/array/string/integer,
  /// properties, required, minimum/maximum). Providers use their native
  /// structured-output mechanism (Gemini `responseSchema`, llama.cpp GBNF
  /// grammar) to enforce it.
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  });

  /// Free-form text generation (used for the detailed explanation).
  Future<String> generateText({
    required String system,
    required String user,
    int maxTokens = 700,
    CancelToken? cancel,
  });

  Future<void> dispose();
}
