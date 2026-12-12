import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_uci_transport.dart';

const _cfg = EngineConfig(threads: 2, hashMb: 64, multiPv: 3, depth: 12);

List<String> _lines(String fen) => [
      'info depth 1 multipv 1 score cp 20 pv e2e4',
      'info depth 1 multipv 2 score cp 10 pv d2d4',
      'info depth 2 multipv 1 score cp 30 lowerbound pv e2e4 e7e5',
      'info depth 2 multipv 1 score cp 25 pv e2e4 e7e5',
      'info depth 2 multipv 2 score cp 15 pv d2d4 d7d5',
      'info depth 2 multipv 3 score cp 5 pv g1f3 g8f6',
      'info string some debug text',
    ];

void main() {
  test('handshake, options and multipv collection', () async {
    final t = FakeUciTransport(infoLinesFor: _lines);
    final s = StockfishService(t);
    final progress = <AnalysisProgress>[];
    final r = await s.analyse(kInitialFEN, _cfg, onProgress: progress.add);

    expect(s.engineName, 'FakeFish 1');
    expect(t.sent, containsAllInOrder([
      'uci',
      'isready',
      'setoption name Threads value 2',
      'setoption name Hash value 64',
      'setoption name MultiPV value 3',
      'isready',
      'position fen $kInitialFEN',
      'go depth 12',
    ]));
    expect(r.lines.map((l) => l.multipv), [1, 2, 3]);
    // the exact depth-2 score replaces the lowerbound one
    expect(r.lines.first.score, const EngineScore.cp(25));
    expect(r.lines.first.pvUci, ['e2e4', 'e7e5']);
    expect(r.depth, 2);
    expect(r.bestMove, 'e2e4');
    expect(r.cancelled, isFalse);
    expect(progress, isNotEmpty);
  });

  test('options are not re-sent when unchanged', () async {
    final t = FakeUciTransport(infoLinesFor: _lines);
    final s = StockfishService(t);
    await s.analyse(kInitialFEN, _cfg);
    t.sent.clear();
    await s.analyse(kInitialFEN, _cfg);
    expect(t.sent.where((c) => c.startsWith('setoption')), isEmpty);
    await s.analyse(kInitialFEN, _cfg.copyWith(multiPv: 8));
    expect(t.sent, contains('setoption name MultiPV value 8'));
  });

  test('black to move scores are normalized to white POV', () async {
    const fen = 'rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1';
    final t = FakeUciTransport(
      infoLinesFor: (_) => ['info depth 10 multipv 1 score cp 40 pv e7e5'],
    );
    final r = await StockfishService(t).analyse(fen, _cfg);
    expect(r.lines.single.score, const EngineScore.cp(-40));
  });

  test('a new search stops the running one', () async {
    final t = FakeUciTransport(infoLinesFor: _lines, holdSearch: true);
    final s = StockfishService(t);
    final first = s.analyse(kInitialFEN, _cfg);
    await Future<void>.delayed(const Duration(milliseconds: 20));
    t.holdSearch = false;
    final second = s.analyse(kInitialFEN, _cfg);
    final r1 = await first;
    final r2 = await second;
    expect(r1.cancelled, isTrue);
    expect(r1.lines, isNotEmpty);
    expect(r2.cancelled, isFalse);
    expect(t.sent.where((c) => c == 'stop').length, 1);
  });

  test('cancel token stops the search', () async {
    final t = FakeUciTransport(infoLinesFor: _lines, holdSearch: true);
    final s = StockfishService(t);
    final token = CancelToken();
    final f = s.analyse(kInitialFEN, _cfg, cancel: token);
    await Future<void>.delayed(const Duration(milliseconds: 20));
    token.cancel();
    final r = await f;
    expect(r.cancelled, isTrue);
  });

  test('terminal positions do not hit the engine', () async {
    // Fool's mate: white is checkmated.
    const fen = 'rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq - 1 3';
    final t = FakeUciTransport(infoLinesFor: _lines);
    final r = await StockfishService(t).analyse(fen, _cfg);
    expect(r.terminal, 'checkmate');
    expect(t.sent, isEmpty);
  });

  test('invalid FEN throws EngineException', () async {
    final t = FakeUciTransport(infoLinesFor: _lines);
    expect(
      () => StockfishService(t).analyse('not a fen', _cfg),
      throwsA(isA<EngineException>()),
    );
  });
}
