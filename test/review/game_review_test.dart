import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/review/game_review.dart';
import 'package:flutter_test/flutter_test.dart';

/// White's evaluation and the engine's best move for each position of
/// 1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6?? 4. Qxf7#.
const _scholar = [
  (cp: 30, best: 'e2e4'),
  (cp: 30, best: 'e7e5'),
  (cp: 30, best: 'g1f3'),
  (cp: 0, best: 'b8c6'),
  (cp: 0, best: 'f1c4'),
  (cp: 0, best: 'g7g6'),
  (cp: null, best: 'h5f7'), // mate in 1 for White
];

GameTree _tree(String pgn) => GameTree.fromPgn(pgn);

const _config = EngineConfig(threads: 1, hashMb: 16, multiPv: 3, depth: 16);

AnalysisResult _result(String fen, {int? cp, String? best, String? terminal, int? bestSince}) {
  if (terminal != null) return AnalysisResult(fen: fen, lines: const [], config: _config, terminal: terminal);
  final white = fen.split(' ')[1] == 'w';
  // The engine speaks for the side to move.
  final score = cp == null ? EngineScore.mate(white ? 1 : -1) : EngineScore.cp(white ? cp : -cp);
  return AnalysisResult(
    fen: fen,
    lines: [
      EngineLine(multipv: 1, depth: 16, score: score, pvUci: [best!]),
    ],
    config: _config,
    bestSince: bestSince,
  );
}

void main() {
  test('lichess win % and move accuracy', () {
    expect(GameReview.winPercent(const EngineScore.cp(0), white: true), 50);
    expect(GameReview.winPercent(const EngineScore.cp(300), white: true), closeTo(75.1, 0.2));
    expect(GameReview.winPercent(const EngineScore.cp(300), white: false), closeTo(24.9, 0.2));
    expect(GameReview.winPercent(const EngineScore.mate(3), white: true), 100);
    expect(GameReview.moveAccuracy(50, 50), 100);
    expect(GameReview.moveAccuracy(50, 60), 100);
    expect(GameReview.moveAccuracy(60, 40), closeTo(41.0, 0.3));
    expect(GameReview.moveAccuracy(100, 0), 0);
  });

  test('judgements by the drop of the winning chances', () {
    expect(MoveJudgement.of(4.9), isNull);
    expect(MoveJudgement.of(5), MoveJudgement.inaccuracy);
    expect(MoveJudgement.of(12), MoveJudgement.mistake);
    expect(MoveJudgement.of(40), MoveJudgement.blunder);
    expect(MoveJudgement.blunder.glyph, '??');
    expect(MoveJudgement.inaccuracy.glyph, '?!');
  });

  test('a review of the scholar\'s mate: the blunder, its refutation and the accuracy', () {
    final tree = _tree('1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# *');
    final line = tree.mainline();
    final fens = [tree.root.fen, for (final n in line) n.fen];
    final known = <String, ReviewEval>{
      for (final (i, e) in _scholar.indexed)
        GameReview.keyOf(fens[i]): ReviewEval.of(_result(fens[i], cp: e.cp, best: e.best, bestSince: i == 5 ? 9 : 4)),
      GameReview.keyOf(fens.last): ReviewEval.of(_result(fens.last, terminal: 'checkmate')),
    };

    // Half done: no accuracy yet, the graph knows what it knows.
    final half = GameReview.build(
      rootFen: tree.root.fen,
      mainline: line,
      evalOf: (f) => fens.indexOf(f) < 4 ? known[GameReview.keyOf(f)] : null,
    );
    expect(half.total, 8);
    expect(half.done, 4);
    expect(half.complete, isFalse);
    expect(half.accuracy, (null, null));
    expect(half.moves, hasLength(3));

    final r = GameReview.build(rootFen: tree.root.fen, mainline: line, evalOf: (f) => known[GameReview.keyOf(f)]);
    expect(r.complete, isTrue);
    expect(r.scores.last, const EngineScore.mate(1), reason: 'White mated Black');
    final nf6 = r.moveOf(line[5])!;
    expect(nf6.white, isFalse);
    expect(nf6.judgement, MoveJudgement.blunder);
    expect(nf6.bestSan, 'g6');
    expect(nf6.bestSince, 9, reason: 'how deep the engine had to look for g6');
    expect(nf6.lossCp, 1000, reason: 'a mate counts as ten pawns');
    expect(r.marked(white: false), [nf6]);
    expect(r.marked(white: true), isEmpty);
    // Engine moves are never marked.
    expect(r.moveOf(line[0])!.playedBest, isTrue);
    expect(r.moveOf(line[6])!.playedBest, isTrue);
    final (w, b) = r.accuracy;
    expect(w, greaterThan(80), reason: '2. Qh5 cost White a little');
    expect(b, lessThan(w!));
  });

  test('castling written as king takes rook is the same move', () {
    final tree = _tree('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O *');
    final line = tree.mainline();
    final fens = [tree.root.fen, for (final n in line) n.fen];
    final r = GameReview.build(
      rootFen: tree.root.fen,
      mainline: line,
      evalOf: (f) {
        final i = fens.indexOf(f);
        // Before 4. O-O the engine says e1h1 (Chess960 style).
        return ReviewEval.of(_result(f, cp: 20, best: i == 6 ? 'e1h1' : 'a2a3'));
      },
    );
    expect(r.moveOf(line[6])!.playedBest, isTrue);
  });
}
