// End-to-end check of the whole pipeline with REAL components on the host:
// Stockfish binary → LineValidator → PositionFeatureExtractor →
// ScenarioMatcherService → local Qwen GGUF through llama.cpp.
//
// Skipped unless the paths are given:
//   STOCKFISH_PATH=/usr/games/stockfish \
//   QWEN_GGUF=/path/Qwen3-4B-Instruct-2507-Q4_K_M.gguf QWEN_SPEC=qwen3_4b \
//   flutter test test/e2e --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/llm/local_qwen_provider.dart';
import 'package:chess_lens/core/llm/qwen_model_catalog.dart';
import 'package:chess_lens/core/matching/match_models.dart';
import 'package:chess_lens/core/matching/scenario_matcher_service.dart';
import 'package:flutter_test/flutter_test.dart';

import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];
final _qwen = Platform.environment['QWEN_GGUF'];

/// `QWEN_SPEC=<catalog name>` (qwen3_4b, gemma3_4b, qwen3b, qwen3_17b).
final _spec = QwenModelSpec.byName(Platform.environment['QWEN_SPEC']) ?? QwenModelSpec.qwen3b;

const _cases = [
  (
    'Гамбит Эванса',
    'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4',
    'вариант с жертвой пешки за атаку на короля',
  ),
  (
    'Ладейный эндшпиль',
    '8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8 w - - 0 40',
    'сухой эндшпиль с лишней пешкой',
  ),
  (
    'Изолятор',
    'r1bq1rk1/pp2bppp/2n2n2/3p2B1/3N4/2N3P1/PP2PPBP/R2Q1RK1 b - - 0 10',
    'избежать размена ферзей и вскрыть центр',
  ),
];

void _print(MatchOutcome o, List<ValidatedLine> lines) {
  final byId = {for (final l in lines) l.lineId: l};
  // ignore: avoid_print
  print('  [${o.providerName}] fallback=${o.usedFallback} ${o.fallbackReason ?? ''} '
      'dropped=${o.droppedLineIds} ${o.elapsed.inMilliseconds} ms');
  for (final m in o.matches) {
    // ignore: avoid_print
    print('  #${m.lineId} ${m.relevanceScore} (llm ${m.llmScore}, heur ${m.heuristicScore}) '
        '${m.title}\n     ${byId[m.lineId]?.formatted()}\n     ${m.explanation}'
        '${m.unverifiedMoves.isEmpty ? '' : '\n     !! unverified: ${m.unverifiedMoves}'}');
  }
}

void main() {
  late StockfishService engine;
  LocalQwenProvider? qwen;

  setUpAll(() {
    if (_stockfish == null) return;
    engine = StockfishService(ProcessUciTransport(_stockfish!));
    if (_qwen != null) {
      qwen = LocalQwenProvider(spec: _spec, modelPath: () async => _qwen);
    }
  });

  tearDownAll(() async {
    if (_stockfish == null) return;
    await qwen?.dispose();
    await engine.dispose();
  });

  for (final (name, fen, query) in _cases) {
    test('$name: «$query»', () async {
      // One thread keeps the search deterministic, so the lines (and the
      // assertions below) do not change from run to run. MultiPV 15 is what
      // the "Глубокий анализ" preset uses.
      final result = await engine.analyse(
        fen,
        const EngineConfig(threads: 1, hashMb: 64, multiPv: 15, depth: 16),
      );
      expect(result.cancelled, isFalse);
      expect(result.lines.length, greaterThanOrEqualTo(5));

      final lines = LineValidator.validateAll(startFen: fen, lines: result.lines);
      expect(lines, isNotEmpty);
      for (final l in lines) {
        expect(l.truncated, isFalse, reason: 'Stockfish PV must be fully legal: ${l.uci}');
      }

      const extractor = PositionFeatureExtractor();
      final profiles = extractor.extractAll(lines);
      final context = extractor.context(fen);
      const matcher = ScenarioMatcherService();

      // ignore: avoid_print
      print('\n=== $name — «$query»\n  engine: ${lines.map((l) => '${l.lineId}:${l.score.format()} ${l.san.take(3).join(' ')}').join(' | ')}');

      final heuristic = await matcher.match(query: query, context: context, profiles: profiles);
      _print(heuristic, lines);
      expect(heuristic.matches, isNotEmpty);

      if (qwen != null) {
        final llm = await matcher.match(query: query, context: context, profiles: profiles, provider: qwen);
        _print(llm, lines);
        expect(llm.usedFallback, isFalse, reason: llm.fallbackReason);
        expect(llm.matches, isNotEmpty);
        final ids = lines.map((l) => l.lineId).toSet();
        expect(llm.matches.every((m) => ids.contains(m.lineId)), isTrue);
      }
    }, skip: _stockfish == null ? 'set STOCKFISH_PATH (and QWEN_GGUF) to run' : false,
        timeout: const Timeout(Duration(minutes: 10)));
  }
}
