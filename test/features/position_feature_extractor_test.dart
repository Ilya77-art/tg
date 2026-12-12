import 'dart:convert';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/feature_tags.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'feature_test_utils.dart';

void main() {
  const extractor = PositionFeatureExtractor();

  test('Evans gambit: pawn sacrifice by the side to move', () {
    const fen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
    final p = profile(fen, ['b2b4', 'c5b4', 'c2c3', 'b4a5', 'd2d4'], score: const EngineScore.cp(-15));
    final sac = p.material.sacrifices.single;
    expect(sac.byWhite, isTrue);
    expect(sac.kind, 'pawn');
    expect(sac.amount, 1);
    expect(sac.temporary, isFalse);
    expect(sac.atMove, '4. b4');
    expect(p.tags, contains(FeatureTags.pawnSacrifice));
    expect(p.tags, contains(FeatureTags.sharp));
    expect(p.material.balanceStart, 0);
    expect(p.material.balanceEnd, -1);
    expect(p.movesSan, '4. b4 Bxb4 5. c3 Ba5 6. d4');
  });

  test('queen trade into a pawn-up endgame', () {
    const fen = '3qk3/5ppp/8/8/8/8/4PPPP/3QK3 w - - 0 30';
    final p = profile(fen, ['d1d8', 'e8d8', 'e1d2'], score: const EngineScore.cp(150));
    expect(p.material.queensTraded, isTrue);
    expect(p.phaseEnd, 'endgame');
    expect(p.endgameType, 'pawn_endgame');
    expect(p.tags, containsAll([FeatureTags.queensTraded, FeatureTags.endgame, FeatureTags.extraPawn]));
    expect(p.tags, isNot(contains(FeatureTags.kingAttack)));
    expect(p.tactics.forcedExchanges, 1);
  });

  test('knight fork is detected and wins material', () {
    const fen = 'r3k3/8/8/3N4/8/8/8/4K3 w - - 0 1';
    final p = profile(fen, ['d5c7', 'e8d7', 'c7a8'], score: const EngineScore.cp(800));
    final forks = p.tactics.ofType('fork').toList();
    expect(forks, hasLength(1));
    expect(forks.first.text, '1. Nc7+ нападает сразу на Ra8, Ke8');
    expect(forks.first.text, contains('Ke8'));
    expect(forks.first.text, contains('Ra8'));
    expect(p.tags, containsAll([FeatureTags.fork, FeatureTags.materialAdvantage, FeatureTags.winning]));
  });

  test('pin created by a bishop move', () {
    const fen = '4k3/8/2n5/8/8/1B6/8/4K3 w - - 0 1';
    final p = profile(fen, ['b3a4'], score: const EngineScore.cp(300));
    final pins = p.tactics.ofType('pin').toList();
    expect(pins.single.text, 'Ba4 связывает Nc6 с Ke8');
    expect(pins.single.byWhite, isTrue);
    expect(p.tags, contains(FeatureTags.pin));
  });

  test('mate in line', () {
    const fen = 'r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 4 4';
    final p = profile(fen, ['h5f7'], score: const EngineScore.mate(1));
    expect(p.tactics.mateInLine, isTrue);
    expect(p.kingBlack.mated, isTrue);
    expect(p.tags, containsAll([FeatureTags.mate, FeatureTags.sharp]));
  });

  test('castling and king status', () {
    const fen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
    final p = profile(fen, ['e1g1', 'g8f6']);
    expect(p.kingWhite.castledInLine, isTrue);
    expect(p.kingWhite.status, 'castled_kingside');
    expect(p.kingWhite.pawnShield, 3);
    expect(p.kingBlack.status, 'uncastled');
    expect(p.tags, contains(FeatureTags.castles));
    expect(p.tags, contains(FeatureTags.quiet));
  });

  test('pawn structure: isolated, doubled, passed, opened files', () {
    // White: pawns a2 c2 c3 e4; Black: pawns b7 h7.
    const fen = '4k3/1p5p/8/8/4P3/2P5/P1P5/4K3 w - - 0 1';
    final p = profile(fen, ['e1d2']);
    expect(p.pawns.white.doubledFiles, ['c']);
    expect(p.pawns.white.isolated, containsAll(['a2', 'e4']));
    expect(p.pawns.white.passed, contains('e4'));
    expect(p.pawns.black.passed, contains('h7'));
    expect(p.pawns.openFilesEnd, containsAll(['d', 'f', 'g']));
  });

  test('exd5 recapture opens the centre', () {
    // 1.e4 d5 2.exd5 Qxd5
    const fen = 'rnbqkbnr/ppp1pppp/8/3p4/4P3/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 2';
    final p = profile(fen, ['e4d5', 'd8d5']);
    expect(p.pawns.centerPawnsStart, 4);
    expect(p.pawns.centerPawnsEnd, 2);
    expect(p.pawns.centerOpened, isTrue);
    expect(p.tags, contains(FeatureTags.centerOpened));
    // white's e-pawn is gone while black keeps e7: half-open e-file for White
    expect(p.pawns.filesOpened, contains('e'));
  });

  test('pawn storm against a castled king', () {
    const fen = 'r2q1rk1/ppp1bppp/2n2n2/8/8/2N1BN2/PPPQ1PPP/2KR3R w - - 0 15';
    final p = profile(fen, ['g2g4', 'a7a6', 'h2h4', 'b7b5', 'g4g5'], score: const EngineScore.cp(40));
    expect(p.pawns.white.stormMoves, 3);
    expect(p.pawns.stormBy, 'white');
    expect(p.tags, contains(FeatureTags.pawnStorm));
    expect(p.tags, contains(FeatureTags.kingAttack));
  });

  test('extractAll ranks lines and computes eval loss', () {
    const fen = kInitialFEN;
    final lines = [
      vline(fen, ['e2e4', 'e7e5'], score: const EngineScore.cp(30), id: 1),
      vline(fen, ['a2a3', 'e7e5'], score: const EngineScore.cp(-10), id: 2),
    ];
    final ps = extractor.extractAll(lines);
    expect(ps.map((p) => p.rank), [1, 2]);
    expect(ps[0].evalLossCp, 0);
    expect(ps[1].evalLossCp, 40);
    expect(ps[0].tags, contains(FeatureTags.bestLine));
  });

  test('JSON profiles are pruned and encodable', () {
    const fen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
    final p = profile(fen, ['b2b4', 'c5b4', 'c2c3', 'b4a5', 'd2d4'], score: const EngineScore.cp(-15));
    final full = p.toJson();
    expect(full['line_id'], 1);
    expect(full['eval_cp'], -15);
    expect(full['moves'], '4. b4 Bxb4 5. c3 Ba5 6. d4');
    expect(jsonEncode(full), isNot(contains('null')));
    final compact = jsonEncode(p.toCompactJson());
    expect(compact.length, lessThan(jsonEncode(full).length));
    expect(compact, contains('pawn_sacrifice'));
  });

  test('context of the starting position', () {
    final c = extractor.context(kInitialFEN);
    expect(c.phase, 'opening');
    expect(c.whiteToMove, isTrue);
    expect(c.materialBalance, 0);
    expect(c.kingWhite, 'uncastled');
    expect(c.materialSummary, 'Q+2R+2B+2N+8P vs Q+2R+2B+2N+8P');
  });

  group('motifs: the kinds of mate, double check, skewer', () {
    Set<String> types(String fen, List<String> uci) => {for (final m in profile(fen, uci).tactics.markers) m.type};

    test('a knight mates a king walled in by its own pieces: a smothered mate', () {
      final t = types('6rk/6pp/7N/8/8/8/8/6K1 w - - 0 1', ['h6f7']);
      expect(t, containsAll(['mate', 'smothered_mate']));
      expect(t, isNot(contains('back_rank_mate')));
    });

    test('a rook mates along the last rank', () {
      final t = types('6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1', ['a1a8']);
      expect(t, containsAll(['mate', 'back_rank_mate']));
      expect(t, isNot(contains('smothered_mate')));
    });

    test('the knight steps off the file and checks too: a double check', () {
      final t = types('4k3/8/8/8/4N3/8/8/4RK2 w - - 0 1', ['e4f6', 'e8f8']);
      // One checker is the knight that moved, so it is reported as the
      // double check, not as a plain discovered one.
      expect(t, contains('double_check'));
      expect(types('4k3/8/8/8/4N3/8/8/4RK2 w - - 0 1', ['e4c5']), isNot(contains('double_check')));
    });

    test('Bg5 pins the knight to the queen, though they are worth the same', () {
      final p = profile('r1bq1rk1/ppp2ppp/2np1n2/2b1p3/2B1P3/2PP1N2/PP3PPP/RNBQ1RK1 w - - 0 7', ['c1g5']);
      expect(p.tactics.ofType('pin').map((m) => m.byWhite), contains(true));
      // A rook in front of its queen is worth more than the bishop: it may
      // step aside and give the queen for the bishop and the rook.
      expect(types('4q2k/3r4/8/8/8/3B4/8/6K1 w - - 0 1', ['d3b5']), isNot(contains('pin')));
      // A knight there is pinned.
      expect(types('4q2k/3n4/8/8/8/3B4/8/6K1 w - - 0 1', ['d3b5']), contains('pin'));
    });

    test('a bishop checks the king and takes the rook behind it: a skewer', () {
      final p = profile('r7/8/2k5/8/8/8/2B5/6K1 w - - 0 1', ['c2e4', 'c6c5', 'e4a8']);
      final skewer = p.tactics.ofType('skewer').single;
      expect(skewer.byWhite, isTrue);
      expect(skewer.ply, 0);
      // Without the capture there is no skewer, just a check.
      expect(types('r7/8/2k5/8/8/8/2B5/6K1 w - - 0 1', ['c2e4', 'c6c5', 'g1g2']), isNot(contains('skewer')));
    });
  });

  group('regressions from real Stockfish lines', () {
    const iqp = 'r1bq1rk1/pp2bppp/2n2n2/3p4/3N4/2N1B3/PP2BPPP/R2Q1RK1 b - - 3 10';

    test('a plain exchange in the middle of a line is not a sacrifice', () {
      // 15... Nc4 16. Bxc4 Rxc4 and 15. Bg5 ... Nxf3+ 16. Nxf3 are trades.
      for (final san in [
        '10... Re8 11. Qb3 Bd6 12. h3 Na5 13. Qc2 Bd7 14. Rad1 Rc8 15. Qb1 Nc4 16. Bxc4 Rxc4 17. Bg5 Be5 18. Nf3',
        '10... Rb8 11. Qb3 Be6 12. Rad1 a6 13. Rfe1 Re8 14. Bf3 Ne5 15. Bg5 Nxf3+ 16. Nxf3 b5',
      ]) {
        final p = profile(iqp, sanToUci(iqp, san), score: const EngineScore.cp(-70));
        expect(p.material.sacrifices, isEmpty, reason: san);
      }
    });

    test('a capture left unanswered by the cut-off PV is resolved by SEE', () {
      // The PV stops at 18. Nxd6 — Black simply recaptures with the queen.
      const san = '10... Bd6 11. Qb3 Na5 12. Qc2 Ng4 13. Bxg4 Bxg4 14. h3 Be6 '
          '15. Rad1 Nc4 16. Nf5 Nxe3 17. fxe3 Rc8 18. Nxd6';
      final p = profile(iqp, sanToUci(iqp, san), score: const EngineScore.cp(-70));
      expect(p.material.sacrifices, isEmpty);
      expect(p.material.balanceEnd, p.material.balanceStart);
    });

    test('static exchange evaluation', () {
      Board b(String fen) => Setup.parseFen(fen).board;
      // Undefended knight on d5 attacked by a pawn: wins 3.
      expect(PositionFeatureExtractor.staticExchange(b('4k3/8/8/3n4/4P3/8/8/4K3 w - - 0 1'), Square.d5, Side.white), 3);
      // Pawn defended by pawn, attacked by queen: not worth taking.
      expect(PositionFeatureExtractor.staticExchange(b('4k3/8/2p5/3p4/8/8/8/3QK3 w - - 0 1'), Square.d5, Side.white), 0);
      // Knight defended by a pawn, attacked by a pawn: PxN, PxP wins 3 - 1 = 2.
      expect(PositionFeatureExtractor.staticExchange(b('4k3/8/4p3/3n4/4P3/8/8/4K3 w - - 0 1'), Square.d5, Side.white), 2);
      // ...and with a rook behind, the rook wins the recapturing pawn too: 3.
      expect(PositionFeatureExtractor.staticExchange(b('4k3/8/4p3/3n4/4P3/8/8/3RK3 w - - 0 1'), Square.d5, Side.white), 3);
    });

    test('Bxf7+ that is not won back is a real piece sacrifice', () {
      const fen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
      final p = profile(fen, sanToUci(fen, '4. Bxf7+ Kxf7 5. Ng5+ Ke8 6. d3 h6'), score: const EngineScore.cp(-20));
      final sac = p.material.sacrifices.single;
      expect(sac.byWhite, isTrue);
      expect(sac.kind, 'piece');
      expect(sac.atMove, '4. Bxf7+');
    });
  });
}
