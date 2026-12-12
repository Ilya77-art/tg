// «А почему нельзя …?» with the REAL Stockfish binary.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e/why_not_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/search/why_not.dart';
import 'package:flutter_test/flutter_test.dart';

import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];

// ignore: avoid_print
void _log(Object o) => print(o);

void main() {
  final skip = _stockfish == null ? 'set STOCKFISH_PATH to run' : false;
  late StockfishService engine;
  late WhyNotService service;

  setUp(() {
    engine = StockfishService(ProcessUciTransport(_stockfish!));
    service = WhyNotService(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 64, multiPv: 1, depth: 16),
    );
  });
  tearDown(() => engine.dispose());

  void show(WhyNotResult r) {
    _log(r.headline);
    _log('  refutation: ${r.refutation}');
    for (final x in r.reasons) {
      _log('  [${x.kind}] ${x.text}');
    }
  }

  test(
    'castling asked as king-takes-rook (e1h1) is searched as e1g1',
    () async {
      const fen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
      final r = await service.explain(fen, 'e1h1');
      show(r);
      expect(r.san, 'O-O');
      expect(r.uci, 'e1g1');
      expect(r.verdict.index, lessThanOrEqualTo(WhyNotVerdict.fine.index), reason: 'castling is a good move here');
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 2)),
  );

  test(
    '3... Кf6?? against the queen on h5: mate',
    () async {
      const fen = 'r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3';
      final uci = WhyNotService.parseMove(fen, 'Кf6')!;
      final r = await service.explain(fen, uci);
      show(r);
      expect(r.verdict, WhyNotVerdict.blunder);
      expect(r.reasons.first.kind, 'mate');
      expect(r.reasons.first.text, 'Белые ставят мат в 1 ход: 4. Qxf7#.');
      expect(r.reasons.first.arrow, 'h5f7');
      expect(r.reasons, hasLength(1), reason: 'after a mate nothing else matters');
      expect(r.headline, '3... Nf6?? — грубая ошибка: мат в 1');
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 2)),
  );

  test(
    'a quiet inaccuracy: the reasons come from the extractor',
    () async {
      // 1. e4 e5 2. Nf3 d6 3. d4 Bg4 4. dxe5: 4... Qe7 instead of 4... Nc6.
      const fen = 'rn1qkbnr/ppp2ppp/3p4/4P3/4P1b1/5N2/PPP2PPP/RNBQKB1R b KQkq - 0 4';
      final r = await service.explain(fen, WhyNotService.parseMove(fen, 'Qe7')!);
      show(r);
      expect(r.lossCp, greaterThan(0));
      expect(r.reasons, isNotEmpty);
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 2)),
  );

  test(
    'Two Knights: 5... Nxd5?! allows 6. Nxf7 — the fork and the king on e6',
    () async {
      const fen = 'r1bqkb1r/ppp2ppp/2n2n2/3Pp1N1/2B5/8/PPPP1PPP/RNBQK2R b KQkq - 0 5';
      final r = await service.explain(fen, WhyNotService.parseMove(fen, 'Nxd5')!);
      show(r);
      expect(r.verdict.index, greaterThanOrEqualTo(WhyNotVerdict.inaccuracy.index));
      expect(r.refutation, startsWith('6. Nxf7'));
      expect(r.reasons.map((x) => x.kind), contains('tactic'));
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 2)),
  );
}
