// The novelty hunter with the REAL Stockfish and the REAL Maia network.
// The game databases are not reachable from the test machine: rarity is
// left unknown here (it is covered with recorded explorer answers in
// test/novelty/novelty_hunter_test.dart).
//
//   STOCKFISH_PATH=/usr/games/stockfish MAIA_DIR=/dir/with/maia-1500.pb.gz \
//     flutter test test/e2e/novelty_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:chess_lens/core/novelty/novelty_hunter.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];
final _maiaDir = Platform.environment['MAIA_DIR'];

// ignore: avoid_print
void _log(Object o) => print(o);

List<String> _fens(String san) {
  Position pos = Chess.initial;
  final out = [pos.fen];
  for (final s in san.split(RegExp(r'\s+')).where((w) => w.isNotEmpty && !RegExp(r'^\d+\.').hasMatch(w))) {
    pos = pos.play(pos.parseSan(s)!);
    out.add(pos.fen);
  }
  return out;
}

void main() {
  final skip = _stockfish == null || _maiaDir == null ? 'set STOCKFISH_PATH and MAIA_DIR to run' : false;

  test(
    'Italian, 3... Bc5: sound moves, people\'s replies and their cost',
    () async {
      final engine = StockfishService(ProcessUciTransport(_stockfish!));
      addTearDown(engine.dispose);
      final maia = await MaiaWorker.spawn(MaiaLevel.r1500, '$_maiaDir/${MaiaLevel.r1500.fileName}');
      addTearDown(maia.dispose);
      final hunter = NoveltyHunter(
        analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
        config: const EngineConfig(threads: 2, hashMb: 64, multiPv: 1, depth: 16),
        human: maia.predict,
      );
      final fens = _fens('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5');
      final sw = Stopwatch()..start();
      final stages = <String>[];
      final hunt = await hunter.hunt(fens.last, history: fens, onProgress: (_, s) => stages.add(s));
      _log('${sw.elapsedMilliseconds} ms');
      for (final n in hunt.novelties) {
        _log(
          '${n.label} (${n.kind}, ${n.risk.label}, −${n.lossCp} cp, poison ${n.poison.round()}, '
          'trap ${(n.trapChance * 100).round()}%): ${n.title}',
        );
        for (final r in n.replies) {
          _log('   ${r.label} ${humanPercent(r.p)} → −${r.lossCp}${r.punish == null ? '' : ' (${r.punish})'}');
        }
        if (n.trapText != null) _log('   ${n.trapText}');
      }
      expect(hunt.novelties, isNotEmpty);
      for (final n in hunt.novelties) {
        expect(n.lossCp, lessThanOrEqualTo(40));
        expect(n.replies, isNotEmpty, reason: 'Maia answered for ${n.label}');
        expect(n.rarityText, 'Нет данных баз партий.');
      }
      expect(stages, contains(startsWith('Проверяю ответы людей')));
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 4)),
  );
}
