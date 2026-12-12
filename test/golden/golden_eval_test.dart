// The golden set as a regression floor: the ranker, the parser and the
// offline router must not get worse than what tool/golden/REPORT.md shows.
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:flutter_test/flutter_test.dart';

import 'golden_eval.dart';

void main() {
  final set = GoldenSet.load();

  test('the set: 300 puzzles, a solution line in each, a train/test split', () {
    // 180 from the general themes, 120 from six motif buckets
    // (tool/golden/puzzles_motifs.csv).
    expect(set.examples, hasLength(300));
    for (final e in set.examples) {
      expect(e.lines[e.target].pvUci, isNotEmpty, reason: e.id);
      expect(e.solution.uci, isNotEmpty, reason: e.id);
    }
    final train = set.examples.where((e) => e.train).length;
    expect(train, inInclusiveRange(150, 210));
  });

  test('every request is read as the intent it stands for', () {
    for (final q in goldenQueries) {
      final ids = [
        for (final i in QueryIntentParser.parse(q.query))
          if (!i.negated) i.id,
      ];
      expect(ids, contains(q.intent), reason: q.query);
    }
  });

  test('ranking does not fall under the measured floor', () {
    final r = GoldenEval.ranking(set, RankerWeights.defaults);
    final all = GoldenEval.overall(r);
    // ignore: avoid_print
    print('golden: $all');
    expect(all.n, 300);
    expect(all.p1, greaterThanOrEqualTo(0.68));
    expect(all.p3, greaterThanOrEqualTo(0.86));
    expect(all.mrr, greaterThanOrEqualTo(0.78));
    expect(r['mate']!.p1, 1.0);
    expect(r['quiet']!.mrr, greaterThan(0.45), reason: '«тихий ход» is understood');
    // The motifs the extractor learned to see: before them each of these
    // queries found the puzzle first in 14–52 % of cases.
    expect(r['smothered_mate']!.p1, 1.0);
    expect(r['double_check']!.p1, 1.0);
    expect(r['back_rank_mate']!.p1, greaterThanOrEqualTo(0.9));
    expect(r['hanging']!.p1, greaterThanOrEqualTo(0.9));
    expect(r['trapped_piece']!.p1, greaterThanOrEqualTo(0.85));
    expect(r['skewer']!.p1, greaterThanOrEqualTo(0.75));
    expect(r['discovered_attack']!.p1, greaterThanOrEqualTo(0.5));
  });

  test('theme detection keeps its F1', () {
    final t = GoldenEval.themes(set);
    expect(t['mate']!.recall, 1.0);
    expect(t['smothered_mate']!.precision, 1.0);
    expect(t['double_check']!.recall, 1.0);
    expect(t['skewer']!.precision, greaterThanOrEqualTo(0.9));
    expect(GoldenEval.macroF1(t), greaterThanOrEqualTo(0.7));
  });

  test('the app scenarios hold with the current weights', () {
    for (final a in appScenarios) {
      expect(a.check(RankerWeights.defaults), isNull);
    }
  });

  test('the offline router sends every request of the routing set right', () {
    expect(GoldenEval.routingErrors(), isEmpty);
  });
}
