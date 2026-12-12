import 'package:chess_lens/core/agent/rule_router.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/match_models.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/matching/scenario_matcher_service.dart';
import 'package:chess_lens/core/search/candidate_selector.dart';
import 'package:chess_lens/core/search/move_facts.dart';
import 'package:chess_lens/core/search/search_plan.dart';
import 'package:chess_lens/core/search/targeted_search.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import '../features/feature_test_utils.dart';
import '../matching/fake_llm_provider.dart';
import '../matching/matching_fixtures.dart';

void main() {
  final parse = QueryIntentParser.parse;
  final evans = evansProfiles();
  List<QueryIntent> hard(String q) => SearchPlan(intents: parse(q)).hard;

  test('OR keeps common conditions and scores only the matching arm', () {
    final castle = evans.first;
    final options = hard('рокировка или мат без жертв');
    expect(options, hasLength(3));
    final restored = options.map(intentToJson).map(intentFromJson).toList();
    expect(restored, options);
    expect(QueryIntent.describe(restored), 'рокировка или мат, избегать: жертва');
    expect(TargetedSearch.isExact(options, castle), isTrue);
    expect(TargetedSearch.isExact(hard('рокировка и мат'), castle), isFalse);
    expect(TargetedSearch.isExact(hard('castle or mate without sacrifices'), evans[1]), isFalse);
    expect(HeuristicRanker.scoreLine(options, castle).score,
        HeuristicRanker.scoreLine(hard('рокировка без жертв'), castle).score);
    final moves = MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(evansFen)));
    final move = moves.singleWhere((f) => f.castle);
    expect(CandidateSelector.score(hard('castle or mate'), move), 1);
    expect(TargetedSearch.isExact(hard('длинная рокировка'), castle), isFalse);
    expect(TargetedSearch.isExact(hard('короткая рокировка'), castle), isTrue);
  });

  test('fork actor is verified at the motif, not inferred from its targets', () {
    const fen = 'r3k3/8/8/3N4/8/8/7K/8 w - - 0 1';
    final fork = profile(fen, ['d5c7']);
    expect(TargetedSearch.isExact(hard('вилка конём'), fork), isTrue);
    expect(TargetedSearch.isExact(hard('queen fork'), fork), isFalse);
    expect(parse('вилка на ферзя и ладью').single.arg, isNull);
    final move = MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(fen))).singleWhere((m) => m.uci == 'd5c7');
    expect(CandidateSelector.score(hard('вилка ферзём'), move), 0);
    expect(CandidateSelector.score(hard('knight fork'), move), greaterThan(0));
  });

  test('one check, multiple checks and distance to mate', () {
    final check = profile(evansFen, ['c4f7']);
    expect(TargetedSearch.isExact(hard('дать шах'), check), isTrue);
    expect(TargetedSearch.isExact(hard('серия шахов'), check), isFalse);
    const fen = '6rk/6pp/8/6N1/8/8/8/6K1 w - - 0 1';
    final mate = profile(fen, ['g5f7']);
    expect(TargetedSearch.isExact(hard('мат в один ход'), mate), isTrue);
    expect(TargetedSearch.isExact(hard('mate in 2'), mate), isFalse);
    expect(TargetedSearch.isExact(hard('checkmate in two'), mate), isFalse);
    final pv = profile(evansFen, ['c4f7'], score: const EngineScore.mate(3));
    expect(TargetedSearch.isExact(hard('мат в три хода'), pv), isTrue);
    expect(TargetedSearch.isExact(hard('мат за 2'), pv), isFalse);
  });

  test('promotion matches the requested piece and side', () {
    const fen = '7k/P7/8/8/8/8/8/7K w - - 0 1';
    final intents = hard('превратить пешку в ладью');
    final rook = profile(fen, ['a7a8r']);
    final queen = profile(fen, ['a7a8q']);
    expect(TargetedSearch.isExact(intents, rook), isTrue);
    expect(TargetedSearch.isExact(intents, queen), isFalse);
    final moves = MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(fen)));
    expect(CandidateSelector.select(intents: intents, moves: moves).first.uci, 'a7a8r');
    final reply = profile('7k/P7/8/8/8/8/8/7K b - - 0 1', ['h8g7', 'a7a8q']);
    expect(TargetedSearch.isExact(hard('promotion'), reply), isFalse);
  });

  test('exclusions apply before model ranking, top-up and fallback', () async {
    const matcher = ScenarioMatcherService();
    final fake = FakeLlmProvider(
      jsonResponse: '{"matches":[{"line_id":2,"relevance_score":100,"title":"Гамбит","explanation":"Пешка."}]}',
    );
    for (final model in [null, fake]) {
      final result = await matcher.match(
        query: 'без жертвы пешки',
        context: evansContext(),
        profiles: evans,
        provider: model,
      );
      expect(result.matches, isNotEmpty);
      expect(result.matches.map((m) => m.lineId), isNot(contains(2)));
    }
    expect(SearchPlanner.merge(parse('без жертв'), [Intents.pawnSacrifice], [], null),
        [const QueryIntent(Intents.sacrifice, negated: true)]);
  });

  test('conversational expressions, negation scope and false positives', () {
    Set<String> ids(String q) => {for (final i in parse(q)) (i.negated ? '!' : '') + i.id};
    expect(ids('подорвать центр'), contains(Intents.centerOpened));
    expect(ids('накат пешками'), contains(Intents.pawnStorm));
    expect(ids('вечняк'), {Intents.perpetual});
    expect(ids('конём на две фигуры'), {Intents.fork});
    expect(ids('double attack'), {Intents.fork});
    expect(ids('без жертв и разменов'), {'!sacrifice', '!simplification'});
    expect(ids('без жертв или шахов'), {'!sacrifice', '!checks'});
    expect(ids('не только вилка'), {Intents.fork});
    expect(ids('выиграть ладью'), {Intents.materialAdvantage});
    expect(ids('сдвоение ладей'), isNot(contains(Intents.doubledPawns)));
    expect(ids('улучшить коня'), isNot(contains(Intents.best)));
    expect(ids('удержать инициативу'), {Intents.initiative});
    expect(parse('открыть линию с').single.arg, 'c');
    expect(ids('линия e4'), isNot(contains(Intents.openFile)));
    expect(RuleRouter.whyNotMove('Как насчёт Bxf7+?', evansFen), 'c4f7');
    expect(RuleRouter.whyNotMove('Что будет, если я сыграю Ng5?', evansFen), 'f3g5');
  });
}
