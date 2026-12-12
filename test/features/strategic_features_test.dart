import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/feature_tags.dart';
import 'package:chess_lens/core/matching/feature_narrator.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:flutter_test/flutter_test.dart';

import 'feature_test_utils.dart';

void main() {
  test('knight on an outpost', () {
    const fen = 'r1bq1rk1/pp2bppp/3p1n2/4p3/4P3/2N5/PPP1BPPP/R1BQ1RK1 w - - 0 10';
    final p = profile(fen, ['c3d5', 'c8e6']);
    expect(p.strategy.white.outposts, ['Nd5']);
    expect(p.tags, contains(FeatureTags.outpost));
    expect(FeatureNarrator.planTitle(p, Intents.outpost), 'Форпост на d5: 10. Nd5');
  });

  test('minority attack in the Carlsbad structure', () {
    const fen = 'r1bq1rk1/pp1nbppp/2p1pn2/3p4/3P4/2NBPN2/PP3PPP/R2Q1RK1 w - - 0 9';
    final p = profile(fen, ['b2b4', 'a7a6', 'a2a4']);
    expect(p.strategy.white.minorityAttack, '9. b4');
    expect(p.tags, contains(FeatureTags.minorityAttack));
    final intents = QueryIntentParser.parse('атака меньшинства на ферзевом фланге');
    expect(intents.map((i) => i.id), [Intents.minorityAttack]);
    expect(HeuristicRanker.scoreLine(intents, p).score, greaterThanOrEqualTo(85));
  });

  test('recapturing a piece towards the centre is not a minority attack (real engine line)', () {
    final fen = GameTree.fromPgn('1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. cxd5 exd5 5. Bg5 Be7 6. e3 c6 7. Bd3 O-O '
            '8. Qc2 Nbd7 9. Nf3 Re8 10. O-O Nf8 *')
        .mainline()
        .last
        .fen;
    final p = profile(fen, sanToUci(fen, '11. Rae1 Ne4 12. Bf4 Bb4 13. a3 Bxc3 14. bxc3 Bf5 15. c4 dxc4 16. Bxc4'));
    expect(p.strategy.white.minorityAttack, isNull);
    expect(p.tags, isNot(contains(FeatureTags.minorityAttack)));
  });

  test('opposite-coloured and bad bishops', () {
    const fen = '4k3/8/4b3/1p1p1p1p/1P1P1P1P/4K3/8/2B5 w - - 0 40';
    final p = profile(fen, ['e3d3', 'e8d7']);
    expect(p.strategy.oppositeBishops, isTrue);
    expect(p.strategy.black.badBishop, isTrue);
    expect(p.strategy.white.badBishop, isTrue);
    expect(p.tags, containsAll([FeatureTags.oppositeBishops, FeatureTags.enemyBadBishop, FeatureTags.badBishop]));
  });

  test('king walk in a pawn endgame', () {
    const fen = '8/5k2/5p2/8/8/5P2/5K2/8 w - - 0 50';
    final p = profile(fen, ['f2e3', 'f7e6', 'e3d4', 'e6d6']);
    expect(p.strategy.white.kingWalk, '50. Ke3');
    expect(p.tags, contains(FeatureTags.kingWalk));
    expect(QueryIntentParser.parse('поход короля в центр').map((i) => i.id), contains(Intents.kingWalk));
  });

  test('perpetual check', () {
    const fen = '6k1/5p1p/6p1/8/8/8/5PPP/3Q2K1 w - - 0 1';
    final p = profile(fen, ['d1d8', 'g8g7', 'd8d4', 'g7g8', 'd4d8', 'g8g7', 'd8d4']);
    expect(p.strategy.perpetualBy, 'white');
    expect(p.tags, contains(FeatureTags.perpetual));
    final intents = QueryIntentParser.parse('спастись вечным шахом');
    expect(intents.map((i) => i.id), contains(Intents.perpetual));
    expect(intents.map((i) => i.id), isNot(contains(Intents.checks)));
  });

  test('prophylaxis: luft against a back-rank mate', () {
    const fen = '4r1k1/1B3ppp/8/8/8/8/5PPP/6K1 w - - 0 1';
    final p = profile(fen, ['h2h3', 'g8f8']);
    expect(p.strategy.prophylaxis, '1. h3 — снимает угрозу Re1#');
    expect(p.tags, contains(FeatureTags.prophylaxis));
    expect(QueryIntentParser.parse('профилактический ход').map((i) => i.id), [Intents.prophylaxis]);
  });

  test('a piece that runs away is not prophylaxis', () {
    const fen = '4k3/8/8/3p4/4N3/8/8/4K3 w - - 0 1';
    final p = profile(fen, ['e4c3', 'e8d7']);
    expect(p.strategy.prophylaxis, isNull);
  });

  test('holding a pawn down: fortress', () {
    const fen = '8/5pk1/6p1/7p/8/6P1/1r3PK1/R7 w - - 0 40';
    final p = profile(
      fen,
      ['a1a4', 'g7f6', 'a4a5', 'f6e6', 'a5a4', 'e6f6', 'a4a5', 'f6g7'],
      score: const EngineScore.cp(-30),
    );
    expect(p.tags, contains(FeatureTags.fortress));
    expect(QueryIntentParser.parse('крепость без пешки').map((i) => i.id), contains(Intents.fortress));
  });

  test('pawn moves leave holes in the opponent camp', () {
    const fen = 'rnbqkbnr/ppp2ppp/3pp3/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 3';
    final p = profile(fen, ['g1f3', 'c7c5', 'b1c3', 'e6e5']);
    expect(p.strategy.black.newHoles, contains('d5'));
    expect(p.tags, contains(FeatureTags.weakSquares));
    expect(QueryIntentParser.parse('ослабить поля соперника').map((i) => i.id), contains(Intents.weakSquares));
  });
}
