import 'dart:io';

import 'package:chess_lens/core/agent/chess_agent.dart';
import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter_test/flutter_test.dart';

import '../agent/fake_tool_llm.dart';
import '../engine/fake_uci_transport.dart';
import '../plans/plan_fixtures.dart';

Future<(AnalysisController, AppSettings)> _controller(FakeToolLlm fast, FakeToolLlm writer) async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(LlmMode.gemini);
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 2, depth: 18, threads: 1, hashMb: 16);
  await settings.setEngineEnabled(false);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(
    settings: settings,
    keyStore: MemoryKeyStore('k'),
    models: models,
    geminiFactory: (_) => fast,
    reasoningFactory: (_) => writer,
  );
  final c = AnalysisController(
    engine: StockfishService(FakeUciTransport(infoLinesFor: (fen) => fen == breyer ? breyerInfo() : const [])),
    settings: settings,
    llm: llm,
    runner: inlineRunner,
    session: MemoryKvStore(),
  );
  return (c, settings);
}

void main() {
  test('the fast model picks the plans; the reasoning model answers from them, checked', () async {
    final fast = FakeToolLlm(calls: [const LlmToolCall('compare_plans', {})]);
    final writer = FakeToolLlm(
      texts: [
        // Invented: 14. Qh5 is in none of the plans.
        'Главный план белых — 14. Qh5 с атакой.',
        'Главный план белых — манёвр конём b1–d2–f1–g3: после 13. Nf1 конь идёт на g3 и усиливает королевский фланг.',
      ],
    );
    final (c, _) = await _controller(fast, writer);
    c.loadFen(breyer);
    final seen = <bool>[];
    c.addListener(() => seen.add(c.answering));
    await c.search('куда тут направить игру белым?');
    expect(c.searchError, isNull);
    expect(c.plansResult!.plans.first.title, 'Манёвр конём b1–d2–f1–g3');
    final route = c.agentRoute!;
    expect(route.tool, AgentTool.comparePlans);
    expect(route.byModel, isTrue);
    expect(fast.toolRequests.single.user, contains('Запрос: «куда тут направить игру белым?»'));

    final a = c.agentAnswer!;
    expect(a.text, startsWith('Главный план белых — манёвр конём'));
    expect(a.rewritten, isTrue);
    expect(seen, contains(true), reason: 'the card shows that the answer is being written');
    expect(c.answering, isFalse);
    expect(writer.textRequests.first, contains('"plan":"А"'));
    expect(writer.textRequests[1], contains('ходов Qh5 нет в данных инструмента'));

    c.closeResults();
    expect(c.agentRoute, isNull);
    expect(c.agentAnswer, isNull);
    c.dispose();
  });

  test('explicit requests skip the model; routing off, the rules route; no reasoning model, no answer', () async {
    final fast = FakeToolLlm();
    final writer = FakeToolLlm(
      texts: ['Главный план — манёвр конём на g3 через d2 и f1, это усиливает королевский фланг.'],
    );
    final (c, settings) = await _controller(fast, writer);
    c.loadFen(breyer);
    await c.search('какие здесь планы?');
    expect(fast.toolRequests, isEmpty);
    expect(c.agentRoute!.byModel, isFalse);
    expect(c.agentAnswer!.text, startsWith('Главный план'));

    await settings.setReasoningModel('');
    await settings.setAgentRouting(false);
    await c.search('куда тут направить игру белым?');
    expect(fast.toolRequests, isEmpty);
    expect(c.agentRoute!.tool, AgentTool.findLines);
    expect(c.agentAnswer, isNull);
    c.dispose();
  });

  group('while the fast model picks the tool, the query is read for the search for lines', () {
    test('picked find_lines: the reading is used, not asked again', () async {
      final fast = _SlowRouter(const LlmToolCall('find_lines', {}));
      final (c, _) = await _controller(fast, FakeToolLlm());
      c.loadFen(breyer);
      await c.search('вскрыть центр');
      expect(c.searchError, isNull);
      expect(c.agentRoute!.tool, AgentTool.findLines);
      expect(fast.events.take(3), unorderedEquals(['route start', 'plan start', 'route end']));
      expect(fast.events[2], 'route end', reason: 'both asked before the tool is picked');
      expect(fast.plans, hasLength(1), reason: 'the query read once');
      expect(fast.plans.single.isCancelled, isFalse);
      c.dispose();
    });

    test('picked another tool: the reading is cancelled', () async {
      final fast = _SlowRouter(const LlmToolCall('compare_plans', {}));
      final (c, _) = await _controller(fast, FakeToolLlm());
      c.loadFen(breyer);
      await c.search('куда тут направить игру белым?');
      expect(c.agentRoute!.tool, AgentTool.comparePlans);
      expect(fast.plans.single.isCancelled, isTrue);
      c.dispose();
    });
  });
}

/// A router that takes a while to pick [call]; records when it was asked
/// and the readings of the query for the search (with their tokens).
class _SlowRouter extends FakeToolLlm {
  _SlowRouter(LlmToolCall call) : super(calls: [call]);

  final events = <String>[];
  final plans = <CancelToken>[];

  @override
  Future<LlmToolCall> callTool({
    required String system,
    required String user,
    required List<LlmTool> tools,
    List<LlmToolTurn> turns = const [],
    CancelToken? cancel,
  }) async {
    events.add('route start');
    await Future<void>.delayed(const Duration(milliseconds: 50));
    events.add('route end');
    return super.callTool(system: system, user: user, tools: tools, turns: turns, cancel: cancel);
  }

  @override
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  }) async {
    final properties = schema['properties'];
    if (properties is Map && properties.containsKey('meaning')) {
      events.add('plan start');
      plans.add(cancel ?? CancelToken());
      return '{"meaning":"","avoid":"","file":"","candidate_moves":[]}';
    }
    return super.generateJson(system: system, user: user, schema: schema, maxTokens: maxTokens, cancel: cancel);
  }
}
