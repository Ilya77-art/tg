// The golden evaluation set: Lichess puzzles (CC0) with Stockfish's lines,
// and the measures the ranker and the router are judged by. Used by
// golden_eval_test.dart (a regression floor) and tune_ranker_test.dart.
import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;

import 'package:chess_lens/core/agent/chess_agent.dart';
import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/features/position_features.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';

/// One puzzle: the position after the opponent's move, Stockfish's lines
/// there and which of them is the solution.
class GoldenExample {
  GoldenExample({
    required this.id,
    required this.bucket,
    required this.rating,
    required this.themes,
    required this.fen,
    required this.target,
    required this.lines,
  });

  factory GoldenExample.fromJson(Map<String, Object?> j) {
    final fen = j['fen']! as String;
    return GoldenExample(
      id: j['id']! as String,
      bucket: j['bucket']! as String,
      rating: j['rating']! as int,
      themes: (j['themes']! as String).split(' ').toSet(),
      fen: fen,
      target: j['target']! as int,
      lines: [
        for (final (i, l) in (j['lines']! as List).cast<Map<String, Object?>>().indexed)
          EngineLine(
            multipv: i + 1,
            depth: l['depth']! as int,
            score: l['mate'] != null ? EngineScore.mate(l['mate']! as int) : EngineScore.cp(l['cp']! as int),
            pvUci: (l['pv']! as String).split(' '),
          ),
      ],
    );
  }

  final String id;
  final String bucket;
  final int rating;

  /// Lichess themes of the puzzle.
  final Set<String> themes;
  final String fen;

  /// Index into [lines] of the solution.
  final int target;
  final List<EngineLine> lines;

  /// The lines as the app reads them (losses against the best of them).
  late final List<LineProfile> profiles = () {
    final validated = [for (final l in lines) LineValidator.validate(startFen: fen, line: l, maxPlies: 12)];
    final all = const PositionFeatureExtractor().extractAll(validated);
    return [for (final v in validated) all.firstWhere((p) => p.lineId == v.lineId)];
  }();

  LineProfile get solution => profiles[target];

  /// The other lines of the position.
  List<LineProfile> get alternatives => [
    for (final (i, p) in profiles.indexed)
      if (i != target) p,
  ];

  /// 60 % train, 40 % test, fixed by the id.
  bool get train => _hash(id) % 10 < 6;
}

/// A request a user would type, the intent it must be read as and the
/// Lichess themes that make a puzzle an answer to it.
class GoldenQuery {
  const GoldenQuery(this.bucket, this.query, this.intent, this.themes);
  final String bucket;
  final String query;
  final String intent;
  final Set<String> themes;
}

const goldenQueries = [
  GoldenQuery('mate', 'мат', Intents.mate, {'mate'}),
  GoldenQuery('fork', 'вилка', Intents.fork, {'fork'}),
  GoldenQuery('pin', 'связка', Intents.pin, {'pin'}),
  GoldenQuery('sacrifice', 'жертва', Intents.sacrifice, {'sacrifice'}),
  // «Атака на короля» is broader than Lichess's kingsideAttack: a mate or
  // an exposed king answers it too, so those are no distractors.
  GoldenQuery('kingside_attack', 'атака на короля', Intents.kingAttack, {
    'kingsideAttack',
    'queensideAttack',
    'exposedKing',
    'attackingF2F7',
    'mate',
  }),
  GoldenQuery('promotion', 'превращение пешки', Intents.promotion, {'promotion'}),
  GoldenQuery('quiet', 'тихий ход', Intents.quietMove, {'quietMove'}),
  GoldenQuery('endgame', 'эндшпиль', Intents.endgame, {'endgame'}),
  GoldenQuery('hanging', 'висящая фигура', Intents.hangingPiece, {'hangingPiece'}),
  GoldenQuery('smothered_mate', 'спёртый мат', Intents.smotheredMate, {'smotheredMate'}),
  GoldenQuery('back_rank_mate', 'мат по последней горизонтали', Intents.backRankMate, {'backRankMate'}),
  GoldenQuery('double_check', 'двойной шах', Intents.doubleCheck, {'doubleCheck'}),
  GoldenQuery('skewer', 'линейный удар', Intents.skewer, {'skewer'}),
  // A double check is always discovered as well.
  GoldenQuery('discovered_attack', 'вскрытое нападение', Intents.discoveredAttack, {'discoveredAttack', 'doubleCheck'}),
  GoldenQuery('trapped_piece', 'поймать фигуру', Intents.trappedPiece, {'trappedPiece'}),
];

class GoldenSet {
  GoldenSet(this.examples);

  static GoldenSet load([String path = 'test/golden/golden_set.json']) {
    final j = jsonDecode(File(path).readAsStringSync()) as Map<String, Object?>;
    return GoldenSet([
      for (final e in (j['examples']! as List).cast<Map<String, Object?>>()) GoldenExample.fromJson(e),
    ]);
  }

  final List<GoldenExample> examples;
}

/// Where the solution landed in one pool: lines scored above it and lines
/// scored the same (ties are broken at random, so the measures below are
/// their expected values).
typedef PoolRank = ({int above, int ties});

/// Ranking measures over the pools of one or more queries.
class RankingMetrics {
  RankingMetrics(this.ranks);

  final List<PoolRank> ranks;

  int get n => ranks.length;

  /// Chance the solution is in the first [k].
  static double _atK(PoolRank r, int k) =>
      (math.min(k, r.above + r.ties + 1) - r.above).clamp(0, r.ties + 1) / (r.ties + 1);

  static double _rr(PoolRank r) {
    var s = 0.0;
    for (var i = r.above + 1; i <= r.above + r.ties + 1; i++) {
      s += 1 / i;
    }
    return s / (r.ties + 1);
  }

  /// The expected reciprocal rank of each pool.
  List<double> get reciprocal => [for (final r in ranks) _rr(r)];

  double get p1 => n == 0 ? 0 : ranks.fold(0.0, (a, r) => a + _atK(r, 1)) / n;
  double get p3 => n == 0 ? 0 : ranks.fold(0.0, (a, r) => a + _atK(r, 3)) / n;
  double get mrr => n == 0 ? 0 : ranks.fold(0.0, (a, r) => a + _rr(r)) / n;

  @override
  String toString() =>
      'n=$n P@1=${(p1 * 100).toStringAsFixed(1)}% P@3=${(p3 * 100).toStringAsFixed(1)}% '
      'MRR=${mrr.toStringAsFixed(3)}';
}

/// Precision and recall of one intent against the Lichess themes.
class ThemeMetrics {
  ThemeMetrics(this.tp, this.fp, this.fn);
  final int tp, fp, fn;
  double get precision => tp + fp == 0 ? 0 : tp / (tp + fp);
  double get recall => tp + fn == 0 ? 0 : tp / (tp + fn);

  @override
  String toString() =>
      'precision ${(precision * 100).toStringAsFixed(0)}% recall ${(recall * 100).toStringAsFixed(0)}% '
      '(tp $tp, fp $fp, fn $fn)';
}

abstract final class GoldenEval {
  /// Distractors per pool: solutions of puzzles that are not about the
  /// query (sound lines, so only the fit to the request tells them apart).
  static const distractors = 6;

  /// For every puzzle of a query's bucket, a pool of its solution, the
  /// other lines of its position and [distractors] other puzzles'
  /// solutions; the solution's place by [HeuristicRanker].
  static Map<String, RankingMetrics> ranking(
    GoldenSet set,
    RankerWeights weights, {
    bool? train,
    List<QueryIntent>? Function(GoldenQuery q)? intentsOf,
  }) {
    final out = <String, RankingMetrics>{};
    for (final q in goldenQueries) {
      final intents = intentsOf?.call(q) ?? QueryIntentParser.parse(q.query);
      final ranks = <PoolRank>[];
      for (final e in set.examples) {
        if (e.bucket != q.bucket || (train != null && e.train != train)) continue;
        final others = [
          for (final o in set.examples)
            if (o.themes.intersection(q.themes).isEmpty) o,
        ]..sort((a, b) => _hash('${e.id}${a.id}').compareTo(_hash('${e.id}${b.id}')));
        final pool = [...e.alternatives, for (final o in others.take(distractors)) o.solution];
        final mine = HeuristicRanker.scoreLine(intents, e.solution, weights: weights).score;
        final scores = [for (final p in pool) HeuristicRanker.scoreLine(intents, p, weights: weights).score];
        ranks.add((above: scores.where((x) => x > mine).length, ties: scores.where((x) => x == mine).length));
      }
      out[q.bucket] = RankingMetrics(ranks);
    }
    return out;
  }

  static RankingMetrics overall(Map<String, RankingMetrics> m) =>
      RankingMetrics([for (final v in m.values) ...v.ranks]);

  /// Does the extractor see the theme in the solution line? Intent score
  /// ≥ [RankerWeights.matchedAt] against the puzzle's Lichess themes, over
  /// all puzzles.
  static Map<String, ThemeMetrics> themes(
    GoldenSet set, {
    RankerWeights weights = RankerWeights.defaults,
    bool? train,
  }) {
    final out = <String, ThemeMetrics>{};
    for (final q in goldenQueries) {
      final intent = QueryIntent(q.intent);
      var tp = 0, fp = 0, fn = 0;
      for (final e in set.examples) {
        if (train != null && e.train != train) continue;
        final yes = HeuristicRanker.intentScore(intent, e.solution) >= weights.matchedAt;
        final truth = e.themes.intersection(q.themes).isNotEmpty;
        if (yes && truth) tp++;
        if (yes && !truth) fp++;
        if (!yes && truth) fn++;
      }
      out[q.bucket] = ThemeMetrics(tp, fp, fn);
    }
    return out;
  }

  /// Mean F1 of the theme detection over the queries.
  static double macroF1(Map<String, ThemeMetrics> m) {
    var s = 0.0;
    for (final t in m.values) {
      final pr = t.precision + t.recall;
      s += pr == 0 ? 0 : 2 * t.precision * t.recall / pr;
    }
    return m.isEmpty ? 0 : s / m.length;
  }

  /// The offline router against [routingSet]: the cases it gets wrong.
  static List<String> routingErrors() {
    final wrong = <String>[];
    for (final c in routingSet) {
      final r = ChessAgent.byRules(c.query, c.fen);
      final tool = r?.tool.id ?? 'model';
      final move = r?.move;
      if (tool != c.tool || (c.move != null && move != c.move)) {
        wrong.add(
          '«${c.query}»: $tool${move == null ? '' : ' $move'}, expected ${c.tool}${c.move == null ? '' : ' ${c.move}'}',
        );
      }
    }
    return wrong;
  }
}

/// What the app must keep doing whatever the weights: a request for an
/// idea finds the line with it among the lines of a position, even when
/// the engine thinks less of it (puzzle solutions are always the engine's
/// best, so the puzzles alone cannot see this).
class AppScenario {
  const AppScenario(this.name, this.fen, this.lines, this.query, this.expected, {this.minScore = 30});
  final String name;
  final String fen;

  /// (UCI moves, White's centipawns).
  final List<(String, int)> lines;
  final String query;

  /// The first move of the line that must come first.
  final String expected;

  /// …with at least this score (the matcher drops lines under 25).
  final int minScore;

  /// Why it fails with [w], or null.
  String? check(RankerWeights w) {
    final validated = [
      for (final (i, (pv, cp)) in lines.indexed)
        LineValidator.validate(
          startFen: fen,
          line: EngineLine(multipv: i + 1, depth: 16, score: EngineScore.cp(cp), pvUci: pv.split(' ')),
        ),
    ];
    final intents = QueryIntentParser.parse(query);
    // As the targeted search does: the lines that carry the idea, ranked.
    final exact = [
      for (final p in const PositionFeatureExtractor().extractAll(validated))
        if (intents.every(
          (i) => i.negated ? HeuristicRanker.intentScore(i, p) < 0.5 : HeuristicRanker.intentScore(i, p) >= 0.6,
        ))
          p,
    ];
    if (exact.isEmpty) return '$name: no line carries the idea';
    final r = HeuristicRanker.rank(intents, exact, weights: w);
    final top = exact.firstWhere((p) => p.lineId == r.first.lineId);
    if (top.uci.first != expected) return '$name: ${top.uci.first} first, expected $expected';
    if (r.first.score < minScore) return '$name: score ${r.first.score} < $minScore';
    return null;
  }
}

const _evans = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
const _evansLines = [
  ('e1g1 g8f6 d2d3 d7d6', 25),
  ('b2b4 c5b4 c2c3 b4a5 d2d4', 5),
  ('d2d3 g8f6 c2c3 d7d6', 0),
  ('f3e5 c6e5 d2d4 c5d4 d1d4', -150),
  ('c4f7 e8f7 f3e5 c6e5 d1h5 g7g6 h5e5', -230),
];

const appScenarios = [
  // Bxf7+ gives the bishop for a pawn (−2.5 against the best), yet it is
  // what was asked for.
  AppScenario('Evans, «жертва фигуры»', _evans, _evansLines, 'жертва фигуры', 'c4f7'),
  AppScenario('Evans, «жертва пешки»', _evans, _evansLines, 'жертва пешки', 'b2b4', minScore: 70),
  AppScenario('Evans, «атака на короля с шахами»', _evans, _evansLines, 'атака на короля с шахами', 'c4f7'),
  AppScenario('Evans, «спокойная игра без жертв»', _evans, _evansLines, 'спокойная надёжная игра без жертв', 'e1g1'),
];

/// A request and where the offline router must send it: a tool (with the
/// move, UCI) or «model» — no rule applies, the model or the line search
/// takes it.
class RoutingCase {
  const RoutingCase(this.query, this.fen, this.tool, [this.move]);
  final String query;
  final String fen;
  final String tool;
  final String? move;
}

/// 1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6: White to move.
const _twoKnights = 'r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';

/// The Greek gift is on: Bxh7+.
const _greek = 'r1bq1rk1/pppn1ppp/4p3/3pP3/1b1P4/2NB1N2/PPP2PPP/R1BQK2R w KQ - 0 8';

/// 1. e4 e5 2. Nf3 Nc6 3. d4 exd4 4. Nxd4 Nf6: White to move, e5 en prise.
const _scotch = 'r1bqkb1r/pppp1ppp/2n2n2/8/3NP3/8/PPP2PPP/RNBQKB1R w KQkq - 1 5';

const routingSet = [
  RoutingCase('почему нельзя Ng5?', _twoKnights, 'why_not', 'f3g5'),
  RoutingCase('а если Кg5', _twoKnights, 'why_not', 'f3g5'),
  RoutingCase('что если взять на e5', _twoKnights, 'why_not', 'f3e5'),
  RoutingCase('почему не рокировка?', _twoKnights, 'why_not', 'e1h1'),
  RoutingCase('а что будет после Bxh7+?', _greek, 'why_not', 'd3h7'),
  RoutingCase('почему нельзя сразу d4?', _twoKnights, 'why_not', 'd2d4'),
  RoutingCase('почему плохо Фe2', _twoKnights, 'why_not', 'd1e2'),
  RoutingCase('можно ли пожертвовать слона на h7?', _greek, 'why_not', 'd3h7'),
  RoutingCase('можно ли сыграть Ng5?', _twoKnights, 'why_not', 'f3g5'),
  RoutingCase('стоит ли играть d4', _twoKnights, 'why_not', 'd2d4'),
  RoutingCase('Ng5 — хороший ход?', _twoKnights, 'why_not', 'f3g5'),
  RoutingCase('почему нельзя съесть пешку на e5?', _twoKnights, 'why_not', 'f3e5'),
  RoutingCase('какие здесь планы?', _greek, 'compare_plans'),
  RoutingCase('сравни планы', _greek, 'compare_plans'),
  RoutingCase('что делать?', _greek, 'compare_plans'),
  RoutingCase('что делать белым?', _greek, 'compare_plans'),
  RoutingCase('как играть дальше?', _greek, 'compare_plans'),
  RoutingCase('план за белых', _greek, 'compare_plans'),
  RoutingCase('лучший план', _greek, 'compare_plans'),
  RoutingCase('найди новинку', _twoKnights, 'hunt_novelty'),
  RoutingCase('есть ли тут редкий ход?', _twoKnights, 'hunt_novelty'),
  RoutingCase('сюрприз для соперника', _twoKnights, 'hunt_novelty'),
  RoutingCase('дебютная новинка за белых', _scotch, 'hunt_novelty'),
  RoutingCase('найди редкое продолжение', _scotch, 'hunt_novelty'),
  RoutingCase('жертва коня на f7', _twoKnights, 'model'),
  RoutingCase('атака на короля', _greek, 'model'),
  RoutingCase('вилка', _scotch, 'model'),
  RoutingCase('варианты с жертвой качества', _greek, 'model'),
  RoutingCase('покажи план атаки меньшинства', _greek, 'model'),
  RoutingCase('тихий ход с идеей', _greek, 'model'),
];

/// FNV-1a: a stable hash for the split and the distractors.
int fnv1a(String s) => _hash(s);

int _hash(String s) {
  var h = 0x811c9dc5;
  for (final c in s.codeUnits) {
    h = ((h ^ c) * 0x01000193) & 0xffffffff;
  }
  return h;
}
