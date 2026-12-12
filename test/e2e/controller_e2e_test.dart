// The new controller features with the REAL Stockfish binary: whole-game
// search, "continue the line", strategic concepts and the variation tree.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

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
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];

// ignore: avoid_print
void _log(Object o) => print(o);

Future<AnalysisController> _controller() async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(LlmMode.off);
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 4, depth: 14, threads: 1, hashMb: 64); // one thread: reproducible
  await settings.setEngineEnabled(false);
  final keys = MemoryKeyStore();
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(settings: settings, keyStore: keys, models: models);
  final engine = StockfishService(ProcessUciTransport(_stockfish!));
  return AnalysisController(engine: engine, settings: settings, llm: llm, runner: inlineRunner);
}

void main() {
  test(
    'whole-game search finds the missed knight sacrifice on f7',
    () async {
      final c = await _controller();
      // Two Knights: 6. Nxf7 (Fried Liver) was possible, d4 was played.
      expect(c.loadPgn('1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng5 d5 5. exd5 Nxd5 6. d4 exd4 7. O-O Be7 *'), isNull);
      final sw = Stopwatch()..start();
      await c.search('где белые упустили жертву фигуры за атаку на короля', scope: SearchScope.game);
      _log('scan: ${sw.elapsedMilliseconds} ms, error=${c.searchError}');
      for (final m in c.moments!) {
        _log(
          '  ${m.score} ${m.title} | ${m.line.formatted(maxPlies: 8)} | '
          '${m.missed ? 'в партии ${m.playedLabel}' : 'сыграно'}',
        );
      }
      expect(c.searchError, isNull);
      // 8. Nxf7 in the final position may be listed too: nothing was played
      // there yet, so it is not a missed moment.
      final f7 = c.moments!.where((m) => m.line.san.first == 'Nxf7' && m.missed).toList();
      expect(f7, isNotEmpty, reason: 'the missed 6. Nxf7 must be among the found moments');
      expect(f7.first.playedLabel, '6. d4');
      expect(f7.first.profile.evalLossCp, lessThanOrEqualTo(150), reason: 'a missed idea must be sound');
      c.dispose();
    },
    skip: _stockfish == null ? 'set STOCKFISH_PATH to run' : false,
    timeout: const Timeout(Duration(minutes: 5)),
  );

  test(
    'engine search, then Stockfish continues a line from its end',
    () async {
      final c = await _controller();
      c.loadFen('r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4');
      await c.search('жертва пешки за инициативу');
      expect(c.searchError, isNull);
      final m = c.outcome!.matches.first;
      final before = c.lineFor(m.lineId)!;
      _log('${m.title}: ${before.formatted()}');
      await c.extendLine(m.lineId);
      final after = c.lineFor(m.lineId)!;
      _log('досчитано: ${after.formatted()}');
      expect(after.san.length, greaterThan(before.san.length));
      expect(after.san.take(before.san.length), before.san);
      // Every move is legal from the start.
      Position pos = Chess.fromSetup(Setup.parseFen(after.startFen));
      for (final u in after.uci) {
        final mv = Move.parse(u)!;
        expect(pos.isLegal(mv), isTrue, reason: u);
        pos = pos.play(mv);
      }
      expect(c.profileFor(m.lineId)!.sanList, after.san);

      // Into the game as a variation, then a second line as another branch.
      c.openPreview(m.lineId);
      c.applyPreview();
      final first = c.tree.root.children.first;
      expect(first.san, before.san.first);
      c.toStart();
      c.openPreview(c.outcome?.matches.last.lineId ?? m.lineId);
      c.dispose();
    },
    skip: _stockfish == null ? 'set STOCKFISH_PATH to run' : false,
    timeout: const Timeout(Duration(minutes: 3)),
  );

  test(
    'new concepts on real engine lines: minority attack in the Carlsbad',
    () async {
      final c = await _controller();
      // QGD Exchange, Carlsbad structure, White to move.
      expect(
        c.loadPgn(
          '1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. cxd5 exd5 5. Bg5 Be7 6. e3 c6 7. Bd3 O-O 8. Qc2 Nbd7 '
          '9. Nf3 Re8 10. O-O Nf8 *',
        ),
        isNull,
      );
      _log(c.opening == null ? 'no opening' : '${c.opening!.eco} ${c.opening!.name}');
      await c.search('атака меньшинства');
      _log('error=${c.searchError}');
      for (final m in c.outcome?.matches ?? const []) {
        _log('  ${m.relevanceScore} ${m.title} | ${c.profileFor(m.lineId)?.movesSan}');
      }
      expect(c.searchError, isNull);
      // Whatever the engine plays, only a b-pawn advance or trade may be
      // called a minority attack.
      for (final m in c.outcome!.matches) {
        final plan = c.profileFor(m.lineId)!.strategy.white.minorityAttack;
        if (plan != null) expect(plan, matches(RegExp(r'\d+\. b(4|5|x)')));
      }
      c.dispose();
    },
    skip: _stockfish == null ? 'set STOCKFISH_PATH to run' : false,
    timeout: const Timeout(Duration(minutes: 3)),
  );
}
