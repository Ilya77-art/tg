// Ideas a query could not ask for before, searched with the REAL Stockfish:
// every card shown as an exact answer must contain the idea.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e/new_intents_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/features/position_features.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter_test/flutter_test.dart';

import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];

// ignore: avoid_print
void _log(Object o) => print(o);

Future<AnalysisController> _controller() async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(LlmMode.off);
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 4, depth: 16, threads: 1, hashMb: 64); // one thread: reproducible
  await settings.setEngineEnabled(false);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(settings: settings, keyStore: MemoryKeyStore(), models: models);
  final engine = StockfishService(ProcessUciTransport(_stockfish!));
  return AnalysisController(engine: engine, settings: settings, llm: llm, runner: inlineRunner);
}

/// Searches [query] after [pgn] and returns the shown lines' profiles.
Future<(bool, List<LineProfile>)> _search(String pgn, String query, String intent) async {
  final c = await _controller();
  expect(c.loadPgn(pgn), isNull);
  final sw = Stopwatch()..start();
  await c.search(query);
  final o = c.outcome!;
  expect(c.searchError, isNull);
  expect(o.intents.map((i) => i.id), contains(intent), reason: 'the rules read «$query»');
  _log('«$query»: ${sw.elapsedMilliseconds} ms, exact=${o.exact}, '
      'intents=${o.intents.map((i) => i.label).join(', ')}, examined: ${o.examined.join(', ')}');
  final profiles = [for (final m in o.matches) c.profileFor(m.lineId)!];
  for (var k = 0; k < o.matches.length; k++) {
    final p = profiles[k];
    _log('  ${o.matches[k].relevanceScore} ${o.matches[k].title} | ${p.movesSan} | loss ${p.evalLossCp} '
        '| $intent ${HeuristicRanker.intentScore(QueryIntent(intent), p).toStringAsFixed(2)}');
  }
  c.dispose();
  return (o.exact == true, profiles);
}

void main() {
  final skip = _stockfish == null ? 'set STOCKFISH_PATH to run' : false;
  const timeout = Timeout(Duration(minutes: 4));
  double fit(String id, LineProfile p) => HeuristicRanker.intentScore(QueryIntent(id), p);

  test('«поймать короля в центре»: the Fried Liver king', () async {
    final (exact, lines) = await _search(
      '1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng5 d5 5. exd5 Nxd5 *',
      'поймать короля в центре',
      Intents.kingInCenter,
    );
    expect(exact, isTrue);
    for (final p in lines) {
      expect(fit(Intents.kingInCenter, p), greaterThanOrEqualTo(0.6), reason: p.movesSan);
    }
  }, skip: skip, timeout: timeout);

  test('«разменять ладьи» on the open file', () async {
    final (exact, lines) = await _search(
      '[FEN "3rk3/pp3pp1/2p4p/8/8/2P4P/PP3PP1/3RK3 w - - 0 1"] *',
      'разменять ладьи',
      Intents.rookTrade,
    );
    expect(exact, isTrue);
    for (final p in lines) {
      expect(p.material.rookTrades, greaterThanOrEqualTo(1), reason: p.movesSan);
    }
  }, skip: skip, timeout: timeout);

  test('«быстрее развить фигуры» in the opening', () async {
    final (exact, lines) = await _search('1. e4 e5 *', 'быстрее развить фигуры', Intents.development);
    expect(exact, isTrue);
    for (final p in lines) {
      expect(p.strategy.of(true).developed, greaterThanOrEqualTo(1), reason: p.movesSan);
    }
  }, skip: skip, timeout: timeout);

  test('«захват пространства» in the French', () async {
    final (exact, lines) = await _search('1. e4 e6 2. d4 d5 *', 'захват пространства', Intents.space);
    expect(exact, isTrue);
    for (final p in lines) {
      final w = p.strategy.of(true);
      expect(w.advancedEnd, greaterThan(w.advancedStart), reason: p.movesSan);
    }
  }, skip: skip, timeout: timeout);

  test('«вскрыть диагональ для слона»', () async {
    final (exact, lines) = await _search('1. d4 d5 2. c4 e6 3. Nc3 Nf6 *', 'вскрыть диагональ для слона', Intents.diagonalOpened);
    if (exact) {
      for (final p in lines) {
        expect(fit(Intents.diagonalOpened, p), greaterThanOrEqualTo(0.6), reason: p.movesSan);
      }
    }
  }, skip: skip, timeout: timeout);
}
