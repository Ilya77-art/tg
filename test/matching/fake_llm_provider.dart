import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';

class FakeLlmProvider implements LlmProvider {
  FakeLlmProvider({this.jsonResponse, this.textResponse = 'Объяснение.', this.error, this.isLocal = false});

  String? jsonResponse;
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
    if (error != null) throw error!;
    return jsonResponse!;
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
