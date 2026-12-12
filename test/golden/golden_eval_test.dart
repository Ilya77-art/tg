// The golden set as a regression floor: the ranker, the parser and the
// offline router must not get worse than what tool/golden/REPORT.md shows.
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:flutter_test/flutter_test.dart';

import 'golden_eval.dart';

void main() {
  final set = GoldenSet.load();

  test('the set: 180 puzzles, a solution line in each, a train/test split', () {
    expect(set.examples, hasLength(180));
    for (final e in set.examples) {
      expect(e.lines[e.target].pvUci, isNotEmpty, reason: e.id);
      expect(e.solution.uci, isNotEmpty, reason: e.id);
    }
    final train = set.examples.where((e) => e.train).length;
    expect(train, inInclusiveRange(90, 125));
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
    expect(all.n, 160);
    expect(all.p1, greaterThanOrEqualTo(0.54));
    expect(all.p3, greaterThanOrEqualTo(0.78));
    expect(all.mrr, greaterThanOrEqualTo(0.70));
    expect(r['mate']!.p1, 1.0);
    expect(r['quiet']!.mrr, greaterThan(0.55), reason: '«тихий ход» is understood');
  });

  test('theme detection keeps its F1', () {
    final t = GoldenEval.themes(set);
    expect(t['mate']!.recall, 1.0);
    expect(GoldenEval.macroF1(t), greaterThanOrEqualTo(0.6));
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
