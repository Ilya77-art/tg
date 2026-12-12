// Query-driven search with the REAL Stockfish binary: the query is turned
// into root moves that Stockfish examines with `searchmoves`, and only lines
// whose features contain the asked-for idea are shown.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter_test/flutter_test.dart';

import '../matching/matching_fixtures.dart';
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

Future<void> _run(AnalysisController c, String query) async {
  final percents = <int>[];
  void listen() {
    final p = c.searchPercent;
    if (p != null && (percents.isEmpty || percents.last != p)) percents.add(p);
  }

  c.addListener(listen);
  final sw = Stopwatch()..start();
  await c.search(query);
  c.removeListener(listen);
  final o = c.outcome;
  _log('«$query»: ${sw.elapsedMilliseconds} ms, error=${c.searchError}, exact=${o?.exact}, '
      'intents=${o?.intents.map((i) => i.label).join(', ')}');
  _log('  examined: ${o?.examined.join(', ')}');
  _log('  progress: ${percents.join(' ')}');
  for (final m in o?.matches ?? const []) {
    final p = c.profileFor(m.lineId)!;
    _log('  ${m.relevanceScore} ${m.title} | ${p.movesSan} | loss ${p.evalLossCp}');
  }
  expect(c.searchError, isNull);
  // Progress only goes forward.
  for (var i = 1; i < percents.length; i++) {
    expect(percents[i], greaterThanOrEqualTo(percents[i - 1]));
  }
}

void main() {
  final skip = _stockfish == null ? 'set STOCKFISH_PATH to run' : false;
  const timeout = Timeout(Duration(minutes: 4));

  test('a piece sacrifice the engine does not rank among its best moves is found', () async {
    final c = await _controller();
    expect(c.loadFen(evansFen), isNull);
    await _run(c, 'жертва фигуры');
    final o = c.outcome!;
    expect(o.exact, isTrue);
    expect(o.examined, contains('Bxf7+'));
    for (final m in o.matches) {
      final p = c.profileFor(m.lineId)!;
      final all = [...p.material.sacrifices, ...p.material.unsoundSacrifices];
      expect(all.any((s) => s.byWhite && (s.kind == 'piece' || s.kind == 'rook')), isTrue,
          reason: '${p.movesSan} must contain a white piece sacrifice');
    }
    expect(o.matches.map((m) => c.profileFor(m.lineId)!.sanList.first), contains('Bxf7+'));
    c.dispose();
  }, skip: skip, timeout: timeout);

  test('another wording of the same idea finds the same move', () async {
    final c = await _controller();
    expect(c.loadFen(evansFen), isNull);
    await _run(c, 'отдать слона на f7 ради атаки');
    final o = c.outcome!;
    expect(o.intents.map((i) => i.id), contains(Intents.pieceSacrifice));
    expect(o.matches.map((m) => c.profileFor(m.lineId)!.sanList.first), contains('Bxf7+'));
    c.dispose();
  }, skip: skip, timeout: timeout);

  test('a pawn sacrifice: the Evans gambit itself', () async {
    final c = await _controller();
    expect(c.loadFen(evansFen), isNull);
    await _run(c, 'гамбит, пожертвовать пешку за развитие');
    final o = c.outcome!;
    expect(o.exact, isTrue);
    for (final m in o.matches) {
      final p = c.profileFor(m.lineId)!;
      final all = [...p.material.sacrifices, ...p.material.unsoundSacrifices];
      expect(all.any((s) => s.byWhite && s.kind == 'pawn'), isTrue, reason: p.movesSan);
    }
    c.dispose();
  }, skip: skip, timeout: timeout);

  test('a plan that starts later: minority attack in the Carlsbad', () async {
    final c = await _controller();
    expect(
      c.loadPgn('1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. cxd5 exd5 5. Bg5 Be7 6. e3 c6 7. Bd3 O-O 8. Qc2 Nbd7 '
          '9. Nf3 Re8 10. O-O Nf8 *'),
      isNull,
    );
    await _run(c, 'атака меньшинства');
    final o = c.outcome!;
    expect(o.exact, isTrue, reason: 'b4 must be found at the root or in a probe');
    for (final m in o.matches) {
      final plan = c.profileFor(m.lineId)!.strategy.white.minorityAttack;
      expect(plan, matches(RegExp(r'\d+\. b(4|5|x)')));
    }
    c.dispose();
  }, skip: skip, timeout: timeout);

  test('opening a file and a queen trade', () async {
    final c = await _controller();
    expect(c.loadFen(evansFen), isNull);
    await _run(c, 'разменять ферзей');
    final o = c.outcome!;
    if (o.exact == true) {
      for (final m in o.matches) {
        expect(c.profileFor(m.lineId)!.material.queensTraded, isTrue);
      }
    }
    c.dispose();
  }, skip: skip, timeout: timeout);
}
