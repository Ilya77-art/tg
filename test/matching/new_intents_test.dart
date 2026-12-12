// The ideas a query could not ask for before (a king caught in the centre,
// development, space, trades of particular pieces…): each is scored on real
// lines, against a line that does not have it.
import 'package:chess_lens/core/features/feature_tags.dart';
import 'package:chess_lens/core/features/position_features.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import '../features/feature_test_utils.dart';

double score(String id, LineProfile p, {String? arg}) => HeuristicRanker.intentScore(QueryIntent(id, arg: arg), p);

String fenAfter(String san) {
  Position pos = Chess.initial;
  for (final m in sanToUci(Chess.initial.fen, san)) {
    pos = pos.play(Move.parse(m)!);
  }
  return pos.fen;
}

void main() {
  test('development: knights and bishops out, ahead of the opponent', () {
    final fen = fenAfter('e4 e5');
    final out = profile(fen, sanToUci(fen, 'Nf3 Nc6 Bc4'));
    final idle = profile(fen, sanToUci(fen, 'a3 a6 h3'));
    expect(out.strategy.of(true).developed, 2);
    expect(score(Intents.development, out), 1);
    expect(score(Intents.development, idle), 0);
  });

  test('space: a pawn on the fifth rank', () {
    final fen = fenAfter('e4 e6 d4 d5');
    final push = profile(fen, sanToUci(fen, 'e5 c5 c3'));
    final trade = profile(fen, sanToUci(fen, 'exd5 exd5 Nf3'));
    expect(score(Intents.space, push), 1);
    expect(score(Intents.space, trade), lessThan(0.6));
  });

  test('centralisation: pieces come to the centre', () {
    final fen = fenAfter('e4 e5');
    final central = profile(fen, sanToUci(fen, 'Nf3 Nc6 Nc3'));
    final edge = profile(fen, sanToUci(fen, 'Nh3 Na6 Na3'));
    expect(score(Intents.centralization, central), 1);
    expect(score(Intents.centralization, edge), 0);
  });

  test('trades of particular pieces', () {
    const rooks = '3rk3/5ppp/8/8/8/8/5PPP/3RK3 w - - 0 1';
    final rookTrade = profile(rooks, ['d1d8', 'e8d8']);
    expect(rookTrade.material.rookTrades, 1);
    expect(score(Intents.rookTrade, rookTrade), 1);
    expect(score(Intents.minorTrade, rookTrade), 0);

    const bishops = '4k3/5ppp/4p3/3b4/8/8/B4PPP/4K3 w - - 0 1';
    final minorTrade = profile(bishops, ['a2d5', 'e6d5']);
    expect(score(Intents.minorTrade, minorTrade), 1);
    expect(score(Intents.rookTrade, minorTrade), 0);
  });

  test('stalemate in the line', () {
    const fen = '7k/8/5K2/8/8/8/8/6Q1 w - - 0 1';
    final stalemate = profile(fen, ['g1g6']);
    expect(stalemate.tactics.stalemateInLine, isTrue);
    expect(score(Intents.stalemate, stalemate), 1);
    expect(score(Intents.stalemate, profile(fen, ['g1g7'])), 0);
  });

  test('the opponent\'s king caught in the centre', () {
    // Fried Liver: after Nxf7 Kxf7 the black king cannot castle any more.
    final fen = fenAfter('e4 e5 Nf3 Nc6 Bc4 Nf6 Ng5 d5 exd5 Nxd5');
    final caught = profile(fen, sanToUci(fen, 'Nxf7 Kxf7 Qf3+ Ke6'));
    expect(caught.tags, contains(FeatureTags.enemyKingInCenter));
    expect(score(Intents.kingInCenter, caught), 1);
    final calm = profile(fen, sanToUci(fen, 'O-O Be7 d3 O-O'));
    expect(score(Intents.kingInCenter, calm), 0);
  });

  test('a long diagonal opened for an own bishop', () {
    // d4–d5 clears a1–h8 for the bishop on b2.
    const fen = '6k1/5p1p/8/8/3P4/8/1B3PPP/6K1 w - - 0 1';
    expect(score(Intents.diagonalOpened, profile(fen, ['d4d5', 'g8f8'])), 1);
    expect(score(Intents.diagonalOpened, profile(fen, ['h2h3', 'g8f8'])), 0);
    // 1.e4 opens only short diagonals (f1–a6, d1–h5): it counts less.
    final start = Chess.initial.fen;
    expect(score(Intents.diagonalOpened, profile(start, ['e2e4', 'e7e5'])), lessThan(0.6));
  });

  test('half-open file gained by a pawn capture', () {
    final fen = fenAfter('d4 d5 c4 e6 Nc3 Nf6');
    final exchange = profile(fen, sanToUci(fen, 'cxd5 exd5'));
    expect(exchange.delta!.side(true).halfOpenFilesGained, contains('c'));
    expect(score(Intents.halfOpenFile, exchange, arg: 'c'), 1);
    expect(score(Intents.halfOpenFile, exchange), 1);
    expect(score(Intents.halfOpenFile, profile(fen, sanToUci(fen, 'Nf3 Be7'))), 0);
  });

  test('a backward pawn for the opponent', () {
    const fen = '4k3/8/3pp3/8/2P5/8/8/4K3 w - - 0 1';
    final backward = profile(fen, ['e1d2', 'e6e5']);
    expect(backward.delta!.side(false).backwardGained, ['d6']);
    expect(score(Intents.backwardPawn, backward), 1);
    expect(score(Intents.backwardPawn, profile(fen, ['e1d2', 'd6d5'])), 0);
  });

  test('a pawn majority pushed', () {
    // Three pawns against two on the queenside.
    const fen = '4k3/pp3ppp/8/8/8/8/PPP2PPP/4K3 w - - 0 1';
    final push = profile(fen, ['b2b4', 'e8d7', 'a2a4']);
    final elsewhere = profile(fen, ['h2h3', 'e8d7', 'g2g3']);
    expect(push.delta!.side(true).majorityAfter, startsWith('queenside'));
    expect(score(Intents.pawnMajority, push), greaterThan(score(Intents.pawnMajority, elsewhere)));
  });

  test('a temporary sacrifice: the piece comes back', () {
    // 1.e4 e5 2.Nc3 Nf6 3.Bc4 Nxe4! 4.Nxe4 d5: the fork wins the piece back.
    final fen = fenAfter('e4 e5 Nc3 Nf6 Bc4');
    final fork = profile(fen, sanToUci(fen, 'Nxe4 Nxe4 d5 Bd3 dxe4 Bxe4'));
    expect(score(Intents.temporarySacrifice, fork), 1);
    expect(score(Intents.temporarySacrifice, profile(fen, sanToUci(fen, 'Bc5 d3 O-O'))), 0);
  });

  test('ranking: «размен ладей» puts the rook trade first', () {
    const fen = '3rk3/5ppp/8/8/8/8/5PPP/3RK3 w - - 0 1';
    final lines = [
      profile(fen, ['g2g3', 'g7g6'], id: 1),
      profile(fen, ['d1d8', 'e8d8'], id: 2),
    ];
    final r = HeuristicRanker.rank(QueryIntentParser.parse('разменять ладьи'), lines);
    expect(r.first.lineId, 2);
    final keep = HeuristicRanker.rank(QueryIntentParser.parse('не меняться ладьями'), lines);
    expect(keep.first.lineId, 1);
  });
}
