import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/game_tree.dart';
import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../engine/zobrist.dart';

/// One position of the game as the background review saw it: Stockfish's
/// evaluation (White's point of view), its best move and the whole search,
/// which other features reuse instead of searching again.
class ReviewEval {
  ReviewEval({required this.result, required this.score, this.terminal});

  /// The engine's answer for a position with moves.
  factory ReviewEval.of(AnalysisResult r) {
    if (r.terminal != null) {
      final whiteToMove = r.fen.split(' ')[1] == 'w';
      // The side to move is mated (or it is a stalemate).
      final score = r.terminal == 'checkmate' ? EngineScore.mate(whiteToMove ? -1 : 1) : const EngineScore.cp(0);
      return ReviewEval(result: r, score: score, terminal: r.terminal);
    }
    return ReviewEval(result: r, score: r.lines.first.score);
  }

  final AnalysisResult result;
  final EngineScore score;

  /// `checkmate` / `stalemate`.
  final String? terminal;

  int get depth => terminal != null ? 99 : result.depth;
  String? get bestUci => result.lines.firstOrNull?.pvUci.firstOrNull;
  int? get bestSince => result.bestSince;

  List<ValidatedLine>? _validated;

  /// The lines, checked and in SAN (once).
  List<ValidatedLine> get lines => _validated ??= LineValidator.validateAll(startFen: result.fen, lines: result.lines);
}

/// What a move was, by how much it lowered the mover's chances.
enum MoveJudgement {
  inaccuracy('неточность', Nag.dubious),
  mistake('ошибка', Nag.mistake),
  blunder('грубая ошибка', Nag.blunder);

  const MoveJudgement(this.label, this.nag);
  final String label;
  final int nag;

  String get glyph => Nag.symbol(nag);

  /// Lichess thresholds on the drop of the mover's winning chances
  /// (−1…1): 0.1 / 0.2 / 0.3, that is 5 / 10 / 15 points of win %.
  static MoveJudgement? of(double winDrop) => winDrop >= 15
      ? blunder
      : winDrop >= 10
      ? mistake
      : winDrop >= 5
      ? inaccuracy
      : null;
}

/// One move of the main line with the evaluations around it.
class ReviewedMove {
  const ReviewedMove({
    required this.node,
    required this.index,
    required this.white,
    required this.before,
    required this.after,
    required this.winBefore,
    required this.winAfter,
    required this.accuracy,
    required this.lossCp,
    this.judgement,
    this.bestUci,
    this.bestSan,
    this.bestSince,
  });

  final MoveNode node;

  /// Index in the main line, 0 for the first move.
  final int index;

  /// Played by White.
  final bool white;

  /// White's evaluations before and after the move.
  final EngineScore before;
  final EngineScore after;

  /// The mover's win % (lichess) before and after.
  final double winBefore;
  final double winAfter;

  /// Lichess move accuracy, 0…100.
  final double accuracy;

  /// Centipawns the move gave away against the best one (mover's view,
  /// mates capped at ±10 pawns).
  final int lossCp;
  final MoveJudgement? judgement;

  /// The engine's choice when the move played was not it.
  final String? bestUci;
  final String? bestSan;

  /// How deep Stockfish had to look to settle on [bestUci].
  final int? bestSince;

  bool get playedBest => bestUci == null;
}

/// The main line analysed once in the background: evaluations of every
/// position, marks of inaccuracies, mistakes and blunders and the accuracy
/// of both sides — the way lichess computes them.
class GameReview {
  const GameReview({required this.scores, required this.moves, required this.total});

  /// Builds the review of [mainline] (the moves, first to last) from what is
  /// known about each position.
  factory GameReview.build({
    required String rootFen,
    required List<MoveNode> mainline,
    required ReviewEval? Function(String fen) evalOf,
  }) {
    final fens = [rootFen, for (final n in mainline) n.fen];
    final evals = [for (final f in fens) evalOf(f)];
    final moves = <ReviewedMove>[];
    for (var i = 0; i < mainline.length; i++) {
      final a = evals[i], b = evals[i + 1];
      if (a == null || b == null) continue;
      final node = mainline[i];
      final white = fens[i].split(' ')[1] == 'w';
      final wb = winPercent(a.score, white: white);
      final wa = winPercent(b.score, white: white);
      final drop = math.max(0.0, wb - wa);
      final best = a.bestUci;
      final playedBest = best == null || best == node.uci || _sameCastling(fens[i], best, node.uci);
      int pov(EngineScore s) => s.pov(white: white).sortValue.clamp(-1000, 1000);
      moves.add(
        ReviewedMove(
          node: node,
          index: i,
          white: white,
          before: a.score,
          after: b.score,
          winBefore: wb,
          winAfter: wa,
          accuracy: moveAccuracy(wb, wa),
          lossCp: playedBest ? 0 : math.max(0, pov(a.score) - pov(b.score)),
          judgement: playedBest ? null : MoveJudgement.of(drop),
          bestUci: playedBest ? null : best,
          bestSan: playedBest ? null : _san(fens[i], best),
          bestSince: a.bestSince,
        ),
      );
    }
    return GameReview(scores: [for (final e in evals) e?.score], moves: moves, total: fens.length);
  }

  /// White's evaluation of every position of the main line (the start
  /// position first); null where it is not analysed yet.
  final List<EngineScore?> scores;
  final List<ReviewedMove> moves;

  /// Positions in the main line.
  final int total;

  int get done => scores.where((s) => s != null).length;
  bool get complete => done == total;
  double get fraction => total == 0 ? 1 : done / total;

  ReviewedMove? moveOf(MoveNode node) {
    for (final m in moves) {
      if (identical(m.node, node)) return m;
    }
    return null;
  }

  /// Moves marked ?!, ? or ?? for [white] (or both).
  List<ReviewedMove> marked({bool? white}) => [
    for (final m in moves)
      if (m.judgement != null && (white == null || m.white == white)) m,
  ];

  /// Accuracy of White and Black, 0…100, once every position is analysed.
  (double?, double?) get accuracy {
    if (!complete || moves.length < 2) return (null, null);
    final wins = [for (final s in scores) winPercent(s!, white: true)];
    final window = (moves.length ~/ 10).clamp(2, 8);
    // Lichess: moves in volatile stretches weigh more.
    final windows = <List<double>>[
      for (var i = 0; i < math.min(window, wins.length) - 2; i++) wins.take(window).toList(),
      for (var i = 0; i + window <= wins.length; i++) wins.sublist(i, i + window),
    ];
    final weights = [for (final w in windows) _stdDev(w).clamp(0.5, 12.0)];
    double? side(bool white) {
      final acc = <double>[], wts = <double>[];
      for (final m in moves) {
        if (m.white != white) continue;
        acc.add(m.accuracy);
        wts.add(m.index < weights.length ? weights[m.index] : 0.5);
      }
      if (acc.isEmpty) return null;
      var ws = 0.0, w = 0.0, inv = 0.0;
      for (var i = 0; i < acc.length; i++) {
        ws += acc[i] * wts[i];
        w += wts[i];
        inv += 1 / math.max(acc[i], 0.01);
      }
      final weighted = ws / w;
      final harmonic = acc.length / inv;
      return (weighted + harmonic) / 2;
    }

    return (side(true), side(false));
  }

  /// Lichess win %: 50 + 50 × winning chances, for [white] or Black.
  static double winPercent(EngineScore s, {required bool white}) => 50 + 50 * s.pov(white: white).winningChances;

  /// Lichess move accuracy from the mover's win % before and after.
  static double moveAccuracy(double before, double after) {
    if (after >= before) return 100;
    final raw = 103.1668100711649 * math.exp(-0.04354415386753951 * (before - after)) - 3.166924740191411;
    return (raw + 1).clamp(0, 100).toDouble();
  }

  static double _stdDev(List<double> xs) {
    if (xs.isEmpty) return 0;
    final mean = xs.reduce((a, b) => a + b) / xs.length;
    final v = xs.map((x) => (x - mean) * (x - mean)).reduce((a, b) => a + b) / xs.length;
    return math.sqrt(v);
  }

  /// e1h1 and e1g1 are the same castling.
  static bool _sameCastling(String fen, String a, String b) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final ma = Move.parse(a), mb = Move.parse(b);
    if (ma == null || mb == null) return false;
    try {
      return pos.makeSan(ma).$2 == pos.makeSan(mb).$2;
    } catch (_) {
      return false;
    }
  }

  static String? _san(String fen, String? uci) {
    if (uci == null) return null;
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final m = Move.parse(uci);
    if (m == null || !pos.isLegal(m)) return null;
    return pos.makeSan(m).$2;
  }

  /// The key the review keeps a position under (moves order does not
  /// matter, move counters do not either).
  static String keyOf(String fen) => Zobrist.identity(fen);
}
