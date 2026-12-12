import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_delta.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('Tarrasch: dxc5 leaves Black an isolani on d5 and opens the d-file for White', () {
    final d = PositionDelta.compute(
      'rnbqkbnr/pp3ppp/8/2pp4/3P4/2N5/PP2PPPP/R1BQKBNR w KQkq - 0 5',
      'rnbqkbnr/pp3ppp/8/2Pp4/8/2N5/PP2PPPP/R1BQKBNR b KQkq - 0 5',
    );
    expect(d.black.isolatedGained, ['d5']);
    expect(d.white.halfOpenFilesGained, contains('d'));
    expect(d.black.halfOpenFilesGained, contains('c'));
    expect(d.materialAfter - d.materialBefore, 1);
    final text = d.describe().join(' ');
    expect(text, contains('У чёрных изолированная пешка d5.'));
    expect(text, contains('У белых полуоткрытая вертикаль d для ладей.'));
    expect(d.keySquares.map((k) => (k.square.name, k.kind)), contains(('d5', 'isolated')));
    expect(d.structureAfter, 'Изолированная пешка d5 (за чёрных)');
  });

  test('Fried Liver: the knight for a pawn, and the black king drawn out to e6', () {
    final d = PositionDelta.compute(
      'r1bqkb1r/ppp2ppp/2n5/3np1N1/2B5/8/PPPP1PPP/RNBQK2R w KQkq - 0 6',
      'r1bq1b1r/ppp3pp/2n1k3/3np3/2B5/5Q2/PPPP1PPP/RNB1K2R w KQ - 2 8',
    );
    expect(d.black.kingDrawnOut, isTrue);
    expect(d.white.kingDrawnOut, isFalse);
    final text = d.describe();
    expect(text, contains('Материал: было поровну, стало +2 у чёрных.'));
    expect(text, contains('Король чёрных вытянут на e6.'));
    expect(d.black.holesGained, isNot(contains('e5')), reason: 'a square with an own pawn is not a hole');
  });

  test('Najdorf: …e5 gives White the outpost d5 and Black a backward d6', () {
    final d = PositionDelta.compute(
      'rnbqkb1r/1p2pppp/p2p1n2/8/3NP3/2N5/PPP2PPP/R1BQKB1R b KQkq - 1 6',
      'rnbqkb1r/1p3ppp/p2p1n2/4p3/3NP3/2N5/PPP2PPP/R1BQKB1R w KQkq - 0 7',
    );
    expect(d.white.outpostsGained, contains('d5'));
    expect(d.black.holesGained, contains('d5'));
    expect(d.black.backwardGained, ['d6']);
    final text = d.describe().join(' ');
    expect(text, contains('форпост d5'));
    expect(text, contains('отсталая пешка d6'));
    expect(d.keySquares.where((k) => k.kind == 'outpost' && k.white).map((k) => k.square.name), contains('d5'));
  });

  test('trading the centre pawns opens the long diagonal for the fianchettoed bishop', () {
    final d = PositionDelta.compute('8/8/8/4p3/3P4/8/1B6/K6k w - - 0 1', '8/8/8/8/8/8/1B6/K6k w - - 0 2');
    expect(d.diagonals.map((g) => (g.name, g.opened, g.piece)), [('a1–h8', true, 'Bb2')]);
    expect(d.describe(), contains('Открылась диагональ a1–h8 для слона b2 (белые).'));
  });

  test('…exd4 cxd4 gives Black a queenside majority and White an isolani', () {
    final d = PositionDelta.compute('4k3/ppp5/8/4p3/3P4/2P5/PP6/4K3 b - - 0 1', '4k3/ppp5/8/8/3P4/8/PP6/4K3 b - - 0 2');
    expect(d.black.majorityBefore, isNull);
    expect(d.black.majorityAfter, 'queenside 3:2');
    expect(d.white.isolatedGained, ['d4']);
    expect(d.describe(), contains('У чёрных пешечное большинство на ферзевом фланге (3 против 2).'));
    expect(d.toJson()['black'], containsPair('majority', 'queenside 3:2'));
  });

  test('sharpness: the gap between the best and the second move of the side to move', () {
    EngineLine line(int pv, int cp, String move) =>
        EngineLine(multipv: pv, depth: 18, score: EngineScore.cp(cp), pvUci: [move]);
    const fenW = 'r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3';
    final only = Sharpness.fromLines(fenW, [line(2, -150, 'a2a3'), line(1, 50, 'f1b5')], san: (u) => 'Bb5')!;
    expect(only.gapCp, 200);
    expect(only.onlyMove, isTrue);
    expect(only.bestSan, 'Bb5');

    const fenB = 'r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R b KQkq - 2 3';
    final black = Sharpness.fromLines(fenB, [line(1, -50, 'g8f6'), line(2, 120, 'a7a6')])!;
    expect(black.gapCp, 170);
    expect(black.label, 'единственный ход');
    final calm = Sharpness.fromLines(fenB, [line(1, 20, 'g8f6'), line(2, 35, 'f8c5')])!;
    expect(calm.onlyMove, isFalse);
    expect(calm.label, 'спокойная');
    expect(Sharpness.fromLines(fenB, [line(1, 20, 'g8f6')]), isNull);

    final d = PositionDelta.compute(fenW, fenW).withEngine(
      scoreBefore: const EngineScore.cp(30),
      scoreAfter: const EngineScore.cp(120),
      wdlBefore: const Wdl(300, 600, 100),
      wdlAfter: const Wdl(550, 400, 50),
      sharpness: only,
    );
    final text = d.describe();
    expect(text.first, 'Оценка +0,30 → +1,20 (шансы белых 30 % → 55 %, ничья 60 % → 40 %).');
    expect(text[1], 'У белых единственный ход Bb5: остальные хуже на 2,0.');
    expect(d.isQuiet, isTrue, reason: 'nothing changed on the board itself');
  });
}
