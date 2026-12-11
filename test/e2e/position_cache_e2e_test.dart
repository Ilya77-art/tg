// The Zobrist cache with the REAL Stockfish: a position reached by another
// move order, and the same position after a restart (the cache file), are
// not searched again.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e/position_cache_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/position_cache.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];

// ignore: avoid_print
void _log(Object o) => print(o);

String _after(String moves) {
  Position pos = Chess.initial;
  for (final san in moves.split(' ')) {
    pos = pos.play(pos.parseSan(san)!);
  }
  return pos.fen;
}

void main() {
  test(
    'a transposition and a restart are answered from the cache, not searched',
    () async {
      final dir = Directory.systemTemp.createTempSync('cache-e2e');
      addTearDown(() => dir.deleteSync(recursive: true));
      final file = File('${dir.path}/position_cache.json');
      const cfg = EngineConfig(threads: 2, hashMb: 64, multiPv: 3, depth: 20);

      final cache = PositionCache(file: () async => file);
      final engine = StockfishService(ProcessUciTransport(_stockfish!), cache: cache);
      final sw = Stopwatch()..start();
      final first = await engine.analyse(_after('d4 Nf6 c4 e6 Nc3 Bb4'), cfg);
      final searched = sw.elapsedMilliseconds;
      sw.reset();
      final again = await engine.analyse(_after('c4 e6 Nc3 Nf6 d4 Bb4'), cfg);
      final cached = sw.elapsedMilliseconds;
      _log('Nimzo-Indian, depth 20: searched in $searched ms, transposition from the cache in $cached ms');
      expect(first.fromCache, isFalse);
      expect(again.fromCache, isTrue);
      expect(again.lines.map((l) => l.pvUci.first), first.lines.map((l) => l.pvUci.first));
      expect(cached, lessThan(50));
      await cache.flush();
      await engine.dispose();

      // A new run of the app: the file brings the position back.
      final reloaded = PositionCache(file: () async => file);
      await reloaded.load();
      final engine2 = StockfishService(ProcessUciTransport(_stockfish!), cache: reloaded);
      final after = await engine2.analyse(_after('d4 e6 c4 Nf6 Nc3 Bb4'), cfg.copyWith(multiPv: 2, depth: 18));
      expect(after.fromCache, isTrue);
      expect(after.lines, hasLength(2));
      _log('after a restart: ${after.lines.map((l) => '${l.pvUci.first} ${l.score.format()}').join(', ')}');
      await engine2.dispose();
    },
    skip: _stockfish == null ? 'set STOCKFISH_PATH to run' : false,
    timeout: const Timeout(Duration(minutes: 3)),
  );
}
