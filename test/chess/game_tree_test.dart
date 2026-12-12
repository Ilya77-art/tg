import 'dart:io';

import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/chess/openings.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('GameTree', () {
    test('PGN with variations, comments and glyphs survives a round trip', () {
      const pgn = r'1. e4 e5 (1... c5 $5 {Сицилианская} 2. Nf3) 2. Nf3 $1 {План} Nc6 (2... d6 $6) 3. Bc4 *';
      final t = GameTree.fromPgn(pgn);
      final e4 = t.root.children.single;
      expect(e4.children.map((n) => n.san), ['e5', 'c5']);
      final c5 = e4.children[1];
      expect(c5.assessment, Nag.interesting);
      expect(c5.comment, 'Сицилианская');
      expect(c5.startsVariation, isTrue);
      expect(c5.isMainline, isFalse);
      expect(t.mainline().map((n) => n.san), ['e4', 'e5', 'Nf3', 'Nc6', 'Bc4']);
      final nf3 = t.mainline()[2];
      expect(nf3.assessment, Nag.good);
      expect(nf3.comment, 'План');
      expect(nf3.children[1].assessment, Nag.dubious);

      final again = GameTree.fromPgn(t.toPgn());
      expect(again.toPgn(), t.toPgn());
      expect(again.root.children.single.children[1].comment, 'Сицилианская');
    });

    test('playing a different move from an existing position adds a branch', () {
      final t = GameTree();
      final e4 = t.addMove(t.root, Move.parse('e2e4')!)!;
      final e5 = t.addMove(e4, Move.parse('e7e5')!)!;
      expect(t.addMove(e4, Move.parse('e7e5')!), same(e5), reason: 'an existing move is reused');
      final c5 = t.addMove(e4, Move.parse('c7c5')!)!;
      expect(e4.children, [e5, c5]);
      expect(t.addMove(e4, Move.parse('e2e4')!), isNull, reason: 'illegal');

      final end = t.addLine(c5, ['g1f3', 'd7d6', 'd2d4']);
      expect(end.san, 'd4');
      expect(t.pathTo(end).map((n) => n.san), ['e4', 'c5', 'Nf3', 'd6', 'd4']);
      expect(t.endOfLine(e4).san, 'e5');
    });

    test('castling from engine (e1g1) and from PGN (O-O) is the same move', () {
      final t = GameTree.fromPgn('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O *');
      final end = t.endOfLine(t.root);
      expect(end.san, 'O-O');
      expect(end.uci, 'e1g1');
      expect(t.addLine(end.parent!, ['e1g1']), same(end));
      expect(t.addLine(end.parent!, ['e1h1']), same(end));
    });

    test('promote makes a variation the main line; delete removes a branch', () {
      final t = GameTree.fromPgn('1. e4 e5 (1... c5 2. Nf3 (2. Nc3) d6) 2. Nf3 *');
      final e4 = t.root.children.single;
      final nc3 = e4.children[1].children[1];
      expect(nc3.san, 'Nc3');
      t.promote(nc3);
      // Only the nearest branching point changes.
      expect(e4.children.first.san, 'e5');
      expect(e4.children[1].children.first.san, 'Nc3');
      expect(nc3.isMainline, isFalse);
      // Promoting again lifts the whole branch one level up.
      t.promote(nc3);
      expect(e4.children.first.san, 'c5');
      expect(nc3.isMainline, isTrue);

      final parent = t.delete(e4.children.first);
      expect(parent, same(e4));
      expect(e4.children.map((n) => n.san), ['e5']);
    });

    test('setNag keeps one move assessment', () {
      final t = GameTree.fromPgn('1. e4 *');
      final e4 = t.root.children.single;
      t.setNag(e4, Nag.good);
      t.setNag(e4, Nag.blunder);
      expect(e4.nags.where(Nag.isMoveAssessment), [Nag.blunder]);
      t.setNag(e4, null);
      expect(e4.assessment, isNull);
      expect(Nag.symbol(Nag.blunder), '??');
      expect(Nag.symbol(Nag.interesting), '!?');
    });

    test('a game from a set-up position keeps its FEN', () {
      const fen = '8/5pk1/6p1/7p/8/6P1/1r3PK1/R7 w - - 0 40';
      final t = GameTree(fen);
      t.addLine(t.root, ['a1a7', 'b2b4']);
      final pgn = t.toPgn();
      expect(pgn, contains('[FEN "$fen"]'));
      expect(pgn, contains('40. Ra7 Rb4'));
      final back = GameTree.fromPgn(pgn);
      expect(back.rootFen, fen);
      expect(back.mainline().map((n) => n.san), ['Ra7', 'Rb4']);
    });

    test('garbage is rejected', () {
      expect(() => GameTree.fromPgn('1. e5 e4 *'), throwsFormatException);
    });
  });

  group('OpeningBook', () {
    final book = OpeningBook.parse(File('assets/openings.tsv').readAsStringSync());

    test('names positions by ECO, also after move-order transpositions', () {
      final t = GameTree.fromPgn('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. b4 *');
      final o = book.at(t.endOfLine(t.root))!;
      expect(o.eco, 'C51');
      expect(o.name, contains('Evans Gambit'));

      // Same position reached through another order.
      final tr = GameTree.fromPgn('1. Nf3 Nc6 2. e4 e5 3. Bc4 Bc5 4. b4 *');
      expect(book.at(tr.endOfLine(tr.root))!.eco, 'C51');
    });

    test('out of book the last named position is kept; counters are ignored', () {
      final t = GameTree.fromPgn('1. d4 d5 2. c4 e6 3. Nc3 c5 4. a3 a6 5. h3 h6 *');
      final o = book.at(t.endOfLine(t.root))!;
      expect(o.eco, startsWith('D'));
      expect(o.name, contains('Tarrasch'));
      expect(book.lookup('rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1'), isNotNull);
      expect(book.lookup('rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 5 9'), isNotNull);
      expect(OpeningBook.empty.at(t.root), isNull);
    });
  });
}
