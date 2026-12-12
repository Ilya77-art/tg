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
  /// Display name, e.g. `Qwen3-4B · локально`.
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

/// A function the model may call: its name, what it does and a JSON Schema
/// (the same subset as [LlmProvider.generateJson]) of its arguments.
class LlmTool {
  const LlmTool({required this.name, required this.description, this.parameters});

  final String name;
  final String description;

  /// `null` for a tool without arguments.
  final Map<String, Object?>? parameters;
}

/// The model's call of an [LlmTool].
class LlmToolCall {
  const LlmToolCall(this.name, this.args, {this.raw});

  final String name;
  final Map<String, Object?> args;

  /// The provider's own record of the call (Gemini's part with its thought
  /// signature), sent back verbatim when the conversation goes on.
  final Map<String, Object?>? raw;
}

/// An earlier round of a tool conversation: the call the model made and
/// the answer it got (for a rejected call, the error that says why).
class LlmToolTurn {
  const LlmToolTurn(this.call, this.response);

  final LlmToolCall call;
  final Map<String, Object?> response;
}

/// A provider with native function calling (Gemini). The on-device model
/// has none: offline, requests are routed by rules instead, so the phone
/// does not spend seconds on an extra prompt.
abstract interface class ToolCallingProvider implements LlmProvider {
  /// Asks the model to call exactly one of [tools]. [turns] carry the
  /// earlier calls and their answers, so a rejected call can be corrected.
  Future<LlmToolCall> callTool({
    required String system,
    required String user,
    required List<LlmTool> tools,
    List<LlmToolTurn> turns = const [],
    CancelToken? cancel,
  });
}
