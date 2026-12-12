import 'package:chess_lens/core/features/feature_tags.dart';
import 'package:chess_lens/core/matching/feature_narrator.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:flutter_test/flutter_test.dart';

import 'matching_fixtures.dart';

void main() {
  final profiles = evansProfiles();

  test('fixtures have the expected features', () {
    expect(profiles[0].tags, contains(FeatureTags.castles));
    expect(profiles[1].tags, contains(FeatureTags.pawnSacrifice));
    expect(profiles[2].tactics.checksWhite, greaterThanOrEqualTo(2));
  });

  test('pawn sacrifice query ranks the gambit first', () {
    final r = HeuristicRanker.rank(QueryIntentParser.parse('жертва пешки'), profiles);
    expect(r.first.lineId, 2);
    expect(r.first.score, greaterThan(70));
  });

  test('quiet query ranks castling first', () {
    final r = HeuristicRanker.rank(QueryIntentParser.parse('спокойная надёжная игра без жертв'), profiles);
    expect(r.first.lineId, 1);
  });

  test('king attack with checks ranks the Bxf7 line first', () {
    final r = HeuristicRanker.rank(QueryIntentParser.parse('атака на короля с шахами'), profiles);
    expect(r.first.lineId, 3);
  });

  test('no intents: ordered by soundness (engine rank)', () {
    final r = HeuristicRanker.rank(const [], profiles);
    expect(r.map((e) => e.lineId).first, 1);
  });

  test('narrator produces grounded Russian text', () {
    final gambit = profiles[1];
    expect(FeatureNarrator.title(gambit), startsWith('Жертва пешки'));
    final e = FeatureNarrator.explanation(gambit);
    expect(e, contains('4. b4'));
    expect(e, contains('Белые жертвуют пешку'));
    expect(FeatureNarrator.facts(gambit), isNotEmpty);
  });
}
