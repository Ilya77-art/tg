import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/uci_parser.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('UciParser.parseInfo', () {
    test('parses a full multipv line and normalizes score for black to move', () {
      final info = UciParser.parseInfo(
        'info depth 20 seldepth 28 multipv 2 score cp 35 nodes 123456 nps 456000 '
        'hashfull 10 tbhits 0 time 789 pv e7e5 g1f3 b8c6',
        whiteToMove: false,
      )!;
      expect(info.depth, 20);
      expect(info.seldepth, 28);
      expect(info.multipv, 2);
      expect(info.score, const EngineScore.cp(-35));
      expect(info.nodes, 123456);
      expect(info.nps, 456000);
      expect(info.timeMs, 789);
      expect(info.pv, ['e7e5', 'g1f3', 'b8c6']);
      expect(info.bound, ScoreBound.exact);
      expect(info.hasLine, isTrue);
    });

    test('parses mate scores and bounds', () {
      final info = UciParser.parseInfo(
        'info depth 12 multipv 1 score mate -3 upperbound nodes 10 pv d8h4',
        whiteToMove: true,
      )!;
      expect(info.score, const EngineScore.mate(-3));
      expect(info.bound, ScoreBound.upperbound);
      expect(info.pv, ['d8h4']);
    });

    test('lowerbound with white to move keeps the sign', () {
      final info = UciParser.parseInfo(
        'info depth 5 score cp 120 lowerbound pv e2e4',
        whiteToMove: true,
      )!;
      expect(info.score, const EngineScore.cp(120));
      expect(info.bound, ScoreBound.lowerbound);
      expect(info.multipv, 1);
    });

    test('ignores info string and non-info lines', () {
      expect(UciParser.parseInfo('info string NNUE evaluation enabled', whiteToMove: true), isNull);
      expect(UciParser.parseInfo('readyok', whiteToMove: true), isNull);
    });

    test('currmove lines have no pv', () {
      final info = UciParser.parseInfo(
        'info depth 18 currmove e2e4 currmovenumber 1',
        whiteToMove: true,
      )!;
      expect(info.hasLine, isFalse);
    });

    test('promotion moves in pv are kept', () {
      final info = UciParser.parseInfo(
        'info depth 3 score cp 900 pv a7a8q b8a8',
        whiteToMove: true,
      )!;
      expect(info.pv, ['a7a8q', 'b8a8']);
    });
  });

  group('UciParser.parseBestMove', () {
    test('with ponder', () {
      final bm = UciParser.parseBestMove('bestmove e2e4 ponder e7e5')!;
      expect(bm.move, 'e2e4');
      expect(bm.ponder, 'e7e5');
    });

    test('(none)', () {
      final bm = UciParser.parseBestMove('bestmove (none)')!;
      expect(bm.move, isNull);
    });

    test('not a bestmove line', () {
      expect(UciParser.parseBestMove('info depth 1'), isNull);
    });
  });

  group('EngineScore', () {
    test('format and ordering', () {
      expect(const EngineScore.cp(45).format(), '+0.45');
      expect(const EngineScore.cp(-120).format(), '-1.20');
      expect(const EngineScore.cp(0).format(), '0.00');
      expect(const EngineScore.mate(3).format(), '#3');
      expect(const EngineScore.mate(1).sortValue > const EngineScore.mate(3).sortValue, isTrue);
      expect(const EngineScore.mate(-1).sortValue < const EngineScore.mate(-3).sortValue, isTrue);
      expect(const EngineScore.cp(500).sortValue < const EngineScore.mate(10).sortValue, isTrue);
    });
  });
}
