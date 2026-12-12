import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';

/// A model with function calling: answers from scripted queues and records
/// what it was asked.
class FakeToolLlm implements ToolCallingProvider {
  FakeToolLlm({List<LlmToolCall>? calls, List<String>? texts, this.jsonResponse = '{"matches":[]}'})
    : calls = calls ?? [],
      texts = texts ?? [];

  final List<LlmToolCall> calls;
  final List<String> texts;
  String jsonResponse;
  LlmException? toolError;

  final toolRequests = <({String user, List<LlmTool> tools, List<LlmToolTurn> turns})>[];
  final textRequests = <String>[];

  @override
  String get name => 'FakeGemini';

  @override
  bool get isLocal => false;

  @override
  Future<LlmStatus> status() async => const LlmStatus(LlmReadiness.ready);

  @override
  Future<LlmToolCall> callTool({
    required String system,
    required String user,
    required List<LlmTool> tools,
    List<LlmToolTurn> turns = const [],
    CancelToken? cancel,
  }) async {
    toolRequests.add((user: user, tools: tools, turns: List.of(turns)));
    if (toolError != null) throw toolError!;
    return calls.removeAt(0);
  }

  @override
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  }) async => jsonResponse;

  @override
  Future<String> generateText({
    required String system,
    required String user,
    int maxTokens = 700,
    CancelToken? cancel,
  }) async {
    textRequests.add(user);
    return texts.isEmpty ? 'Объяснение.' : texts.removeAt(0);
  }

  @override
  Future<void> dispose() async {}
}
