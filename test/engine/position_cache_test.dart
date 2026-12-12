import 'dart:io';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/position_cache.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/engine/zobrist.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import 'fake_uci_transport.dart';

String _after(String moves, {String fen = kInitialFEN}) {
  Position pos = Chess.fromSetup(Setup.parseFen(fen));
  for (final san in moves.split(' ')) {
    pos = pos.play(pos.parseSan(san)!);
  }
  return pos.fen;
}

const _cfg = EngineConfig(threads: 1, hashMb: 16, multiPv: 3, depth: 16);

AnalysisResult _result(String fen, {int depth = 16, int lines = 3, List<String> searchMoves = const []}) {
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final moves = [
    for (final e in pos.legalMoves.entries)
      for (final to in e.value.squares) NormalMove(from: e.key, to: to).uci,
  ]..sort();
  return AnalysisResult(
    fen: fen,
    config: _cfg.copyWith(depth: depth, multiPv: lines, searchMoves: searchMoves),
    lines: [
      for (var i = 0; i < lines && i < moves.length; i++)
        EngineLine(
          multipv: i + 1,
          depth: depth,
          score: EngineScore.cp(30 - 10 * i),
          pvUci: [moves[i]],
          wdl: const Wdl(200, 700, 100),
        ),
    ],
  );
}

void main() {
  group('Zobrist', () {
    test('one key per position: move orders and counters do not matter; side, castling and ep do', () {
      final a = _after('Nf3 Nf6 g3');
      final b = _after('g3 Nf6 Nf3');
      expect(a, isNot(b), reason: 'the halfmove clocks differ');
      expect(Zobrist.key(a), Zobrist.key(b));
      expect(Zobrist.key(_after('Nf3 Nf6 Ng1 Ng8')), Zobrist.key(kInitialFEN), reason: 'counters left out');
      expect(Zobrist.key(kInitialFEN.replaceFirst(' w ', ' b ')), isNot(Zobrist.key(kInitialFEN)));
      expect(Zobrist.key(kInitialFEN.replaceFirst('KQkq', 'Kkq')), isNot(Zobrist.key(kInitialFEN)));

      // After 1. e4 FEN may name e3, but no black pawn can take there.
      const withEp = 'rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1';
      const withoutEp = 'rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1';
      expect(Zobrist.key(withEp), Zobrist.key(withoutEp));
      // After 1. e4 c5 2. e5 d5 the pawn on e5 can take on d6.
      final ep = _after('e4 c5 e5 d5');
      expect(ep.split(' ')[3], 'd6');
      expect(Zobrist.key(ep), isNot(Zobrist.key(ep.replaceFirst(' d6 ', ' - '))));
    });

    test('the keys are fixed, so a cache kept on the phone stays valid', () {
      expect(Zobrist.key(kInitialFEN), Zobrist.key(kInitialFEN));
      expect(Zobrist.key(kInitialFEN), hasLength(16));
      expect(Zobrist.key(kInitialFEN), '83b5b61d7b4a95ce');
    });
  });

  group('PositionCache', () {
    test('a deep and wide enough search answers; a deeper or wider request does not', () {
      final cache = PositionCache();
      final fen = _after('Nf3 Nf6 g3');
      cache.store(_result(fen, depth: 18, lines: 4));
      final hit = cache.lookup(_after('g3 Nf6 Nf3'), _cfg)!;
      expect(hit.fromCache, isTrue);
      expect(hit.lines, hasLength(3));
      expect(hit.lines.first.wdl, const Wdl(200, 700, 100));
      expect(hit.fen, _after('g3 Nf6 Nf3'));
      expect(cache.lookup(fen, _cfg.copyWith(depth: 20)), isNull);
      expect(cache.lookup(fen, _cfg.copyWith(multiPv: 5)), isNull);
      expect(cache.lookup(fen, _cfg.copyWith(depth: null, movetimeMs: 1000, clearDepth: true)), isNull);
      // A restricted search is another entry.
      expect(cache.lookup(fen, _cfg.copyWith(searchMoves: ['e2e4'])), isNull);
      expect((cache.hits, cache.misses), (1, 3));

      // A shallower search does not replace a deeper one.
      cache.store(_result(fen, depth: 12, lines: 2));
      expect(cache.lookup(fen, _cfg.copyWith(depth: 18, multiPv: 4)), isNotNull);
    });

    test('all legal moves count as wide enough; cancelled searches and positions near fifty moves are not kept', () {
      final cache = PositionCache();
      const oneMove = '7k/5K2/8/8/8/8/8/8 b - - 0 1';
      cache.store(_result(oneMove, lines: 6));
      expect(cache.lookup(oneMove, _cfg.copyWith(multiPv: 6))!.lines, hasLength(1));
      final r = _result(kInitialFEN);
      cache.store(AnalysisResult(fen: r.fen, lines: r.lines, config: r.config, cancelled: true));
      expect(cache.lookup(kInitialFEN, _cfg), isNull);
      const late = 'r4rk1/pp3ppp/2n5/3q4/3P4/5N2/P4PPP/R2Q1RK1 w - - 70 41';
      cache.store(_result(late));
      expect(cache.length, 1);
    });

    test('least recently used goes first', () {
      final cache = PositionCache(capacity: 2);
      final a = _after('e4'), b = _after('d4'), c = _after('c4');
      cache.store(_result(a));
      cache.store(_result(b));
      expect(cache.lookup(a, _cfg), isNotNull);
      cache.store(_result(c));
      expect(cache.lookup(b, _cfg), isNull);
      expect(cache.lookup(a, _cfg), isNotNull);
      expect(cache.lookup(c, _cfg), isNotNull);
    });

    test('kept in a file between runs; a broken file is ignored', () async {
      final dir = Directory.systemTemp.createTempSync('position-cache');
      addTearDown(() => dir.deleteSync(recursive: true));
      final f = File('${dir.path}/cache.json');
      final first = PositionCache(file: () async => f);
      first.store(_result(_after('e4 e5 Nf3'), lines: 3));
      first.store(
        AnalysisResult(
          fen: _after('e4 e5 Qh5 Nc6 Bc4 Nf6'),
          config: _cfg.copyWith(multiPv: 1),
          lines: const [
            EngineLine(multipv: 1, depth: 16, score: EngineScore.mate(1), pvUci: ['h5f7']),
          ],
        ),
      );
      await first.flush();
      first.dispose();

      final second = PositionCache(file: () async => f);
      await second.load();
      expect(second.length, 2);
      final hit = second.lookup(_after('e4 e5 Nf3'), _cfg)!;
      expect(hit.lines.map((l) => l.score.cp), [30, 20, 10]);
      expect(second.lookup(_after('e4 e5 Qh5 Nc6 Bc4 Nf6'), _cfg.copyWith(multiPv: 1))!.lines.single.score.mate, 1);

      f.writeAsStringSync('{"v":1,"entries":[{"k":');
      final third = PositionCache(file: () async => f);
      await third.load();
      expect(third.length, 0);
    });

    test('Stockfish is not asked again for a position it has searched', () async {
      final transport = FakeUciTransport(
        infoLinesFor: (fen) => const [
          'info depth 16 multipv 1 score cp 20 pv d2d4 d7d5',
          'info depth 16 multipv 2 score cp 15 pv c2c4 e7e5',
          'info depth 16 multipv 3 score cp 10 pv b1c3 d7d5',
        ],
      );
      final engine = StockfishService(transport, cache: PositionCache());
      int goes() => transport.sent.where((c) => c.startsWith('go ')).length;

      final first = await engine.analyse(_after('Nf3 Nf6 g3 g6'), _cfg);
      expect(first.fromCache, isFalse);
      expect(goes(), 1);
      final progress = <AnalysisProgress>[];
      final again = await engine.analyse(_after('g3 g6 Nf3 Nf6'), _cfg, onProgress: progress.add);
      expect(again.fromCache, isTrue);
      expect(again.lines.first.pvUci, ['d2d4', 'd7d5']);
      expect(progress.single.lines, hasLength(3));
      expect(goes(), 1, reason: 'the transposition came from the cache');
      await engine.analyse(_after('g3 g6 Nf3 Nf6'), _cfg.copyWith(depth: 20));
      expect(goes(), 2, reason: 'deeper than remembered: searched');
      await engine.dispose();
    });
  });
}
