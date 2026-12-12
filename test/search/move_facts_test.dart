import 'package:chess_lens/core/features/pawn_structures.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/search/candidate_selector.dart';
import 'package:chess_lens/core/search/move_facts.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

const evans = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
// A position where b4 runs straight into ...Bxb4: the facts must say so.
const qgdTension = 'r1bq1rk1/pp1nbppp/2p1pn2/3p4/3P4/2NBPN2/PP3PPP/R2Q1RK1 w - - 0 9';

Map<String, MoveFacts> factsOf(String fen) =>
    {for (final f in MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(fen)))) f.san: f};

void main() {
  group('MoveFacts', () {
    final f = factsOf(evans);

    test('Bxf7+ gives a piece for a pawn, with check', () {
      final m = f['Bxf7+']!;
      expect(m.uci, 'c4f7');
      expect(m.check, isTrue);
      expect(m.capture, isTrue);
      expect(m.sacrifice, 2);
      expect(m.sacrificeKind, 'piece');
      expect(m.describe(), contains('жертва фигуры'));
    });

    test('b4 is the Evans gambit pawn', () {
      expect(f['b4']!.sacrifice, 1);
      expect(f['b4']!.sacrificeKind, 'pawn');
    });

    test('d4 is a central break', () {
      expect(f['d4']!.centralBreak, isTrue);
    });

    test('castling is reported in standard UCI', () {
      expect(f['O-O']!.uci, 'e1g1');
      expect(f['O-O']!.castle, isTrue);
      expect(f['O-O']!.quiet, isTrue);
    });

    test('quiet moves are not sacrifices', () {
      expect(f['h3']!.sacrifice, 0);
      expect(f['h3']!.sacrificeKind, isNull);
    });

    test('b4 against the c6-d5 chain is a minority push', () {
      final m = factsOf(qgdTension)['b4']!;
      expect(m.minorityPush, isTrue);
      // ...Bxb4 wins it: the facts must not hide that.
      expect(m.sacrificeKind, 'pawn');
    });

    test('promotions are offered as queen and knight only', () {
      final pos = Chess.fromSetup(Setup.parseFen('8/P5k1/8/8/8/8/6K1/8 w - - 0 1'));
      final promos = MoveFactsAnalyzer.all(pos).where((m) => m.promotion).map((m) => m.san).toSet();
      expect(promos, {'a8=Q', 'a8=N'});
    });
  });

  group('CandidateSelector', () {
    final moves = MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(evans)));

    test('a piece sacrifice query puts the sacrifices first', () {
      final picked = CandidateSelector.select(intents: QueryIntentParser.parse('жертва фигуры'), moves: moves, limit: 4);
      expect(picked.map((c) => c.san), contains('Bxf7+'));
      expect(picked.first.facts.sacrificeKind, 'piece');
    });

    test("the model's moves come first, then fitting moves, then the engine's", () {
      final picked = CandidateSelector.select(
        intents: QueryIntentParser.parse('жертва пешки'),
        moves: moves,
        llmUci: ['b2b4'],
        engineUci: ['e1g1'],
        limit: 5,
      );
      expect(picked.first.uci, 'b2b4');
      expect(picked.first.fromLlm, isTrue);
      expect(picked.where((c) => c.fromEngine).map((c) => c.uci), contains('e1g1'));
      expect(picked.map((c) => c.uci).toSet().length, picked.length, reason: 'no duplicates');
    });

    test('excluded moves are not proposed again', () {
      final picked = CandidateSelector.select(
        intents: QueryIntentParser.parse('жертва фигуры'),
        moves: moves,
        exclude: {'c4f7'},
      );
      expect(picked.map((c) => c.uci), isNot(contains('c4f7')));
    });

    test('a negated theme pushes such moves down', () {
      final quiet = CandidateSelector.score(QueryIntentParser.parse('без жертв'), factsOf(evans)['O-O']!);
      final sac = CandidateSelector.score(QueryIntentParser.parse('без жертв'), factsOf(evans)['Bxf7+']!);
      expect(sac, lessThan(quiet));
    });
  });

  group('PawnStructureClassifier', () {
    String? id(String fen) => PawnStructureClassifier.classify(Setup.parseFen(fen).board)?.id;
    String? name(String fen) => PawnStructureClassifier.classify(Setup.parseFen(fen).board)?.name;

    test('Carlsbad after the QGD exchange', () {
      const fen = 'r1bqrnk1/pp2bppp/2p2n2/3p2B1/3P4/2NBP3/PPQ1NPPP/R4RK1 w - - 0 11';
      expect(id(fen), 'carlsbad');
      final s = PawnStructureClassifier.classify(Setup.parseFen(fen).board)!;
      expect(s.whitePlan, contains('меньшинства'));
    });

    test('the Caro-Kann exchange is a Carlsbad with colours reversed', () {
      const fen = 'r1bqkbnr/pp2pppp/2n5/3p4/3P4/2PB4/PP3PPP/RNBQK1NR b KQkq - 0 5';
      expect(id(fen), 'carlsbad');
      expect(name(fen), contains('за чёрных'));
    });

    test('isolated queen pawn, French chain, Maroczy, hanging pawns, Stonewall', () {
      expect(id('r1bq1rk1/pp2bppp/2n1pn2/8/3P4/2NB1N2/PP3PPP/R1BQ1RK1 w - - 0 9'), 'iqp');
      expect(id('rnbqkbnr/pp3ppp/4p3/2ppP3/3P4/8/PPP2PPP/RNBQKBNR w KQkq - 0 4'), 'french');
      expect(id('r1bqkb1r/pp2pp1p/2np1np1/8/2P1P3/2N2N2/PP2BPPP/R1BQK2R w KQkq - 0 7'), 'maroczy');
      expect(id('r2q1rk1/p3bppp/1p2pn2/8/2PP4/5N2/P3BPPP/R2Q1RK1 w - - 0 13'), 'hanging');
      expect(name('rnbq1rk1/ppp1b1pp/4pn2/3p1p2/2PP4/5NP1/PP2PPBP/RNBQ1RK1 w - - 0 7'), 'Стоунволл (за чёрных)');
    });

    test('no structure in the initial position', () {
      expect(id('rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1'), isNull);
    });
  });
}
