import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';

class FakeLlmProvider implements LlmProvider {
  FakeLlmProvider({
    this.jsonResponse,
    this.jsonFor,
    this.textResponse = 'Объяснение.',
    this.error,
    this.isLocal = false,
  });

  String? jsonResponse;

  /// Answers by the call: given the schema and the user prompt (for fakes
  /// that play several roles in one search). Takes precedence.
  String Function(Map<String, Object?> schema, String user)? jsonFor;

  /// Every JSON call, in order.
  final List<({String system, String user, Map<String, Object?> schema})> jsonCalls = [];
  String textResponse;
  LlmException? error;

  @override
  final bool isLocal;

  String? lastSystem;
  String? lastUser;
  Map<String, Object?>? lastSchema;
  int calls = 0;

  @override
  String get name => isLocal ? 'FakeQwen · локально' : 'FakeGemini';

  @override
  Future<LlmStatus> status() async => const LlmStatus(LlmReadiness.ready);

  @override
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  }) async {
    calls++;
    lastSystem = system;
    lastUser = user;
    lastSchema = schema;
    jsonCalls.add((system: system, user: user, schema: schema));
    if (error != null) throw error!;
    return jsonFor?.call(schema, user) ?? jsonResponse!;
  }

  @override
  Future<String> generateText({
    required String system,
    required String user,
    int maxTokens = 700,
    CancelToken? cancel,
  }) async {
    calls++;
    lastSystem = system;
    lastUser = user;
    if (error != null) throw error!;
    return textResponse;
  }

  @override
  Future<void> dispose() async {}
}
