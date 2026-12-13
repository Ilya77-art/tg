import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/board_ideas.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:chess_lens/core/search/candidate_selector.dart';
import 'package:chess_lens/core/search/move_facts.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'plan_fixtures.dart';

void main() {
  test('all plan terms round trip through the query parser', () {
    for (final e in BoardIdeas.labels.entries) {
      expect(QueryIntentParser.parse(e.value).map((i) => i.id), contains(e.key), reason: e.value);
    }
    expect(QueryIntentParser.parse('блокада проходной').map((i) => i.id), ['blockade']);
    expect(QueryIntentParser.parse('без сдвоения ладей').single.negated, isTrue);
    expect(QueryIntentParser.parse('rook lift or fianchetto').map((i) => i.alternative), everyElement(isNotNull));
    expect(PlanRisk.requested('надёжный план'), PlanRisk.low);
    expect(PlanRisk.requested('план с высоким риском'), PlanRisk.high);
  });

  final cases = <String, (String, String)>{
    'doubled_rooks': ('6k1/8/8/8/8/R7/8/4R1K1 w - - 0 1', 'Rae3'),
    'seventh': ('6k1/8/8/8/8/R7/8/6K1 w - - 0 1', 'Ra7'),
    'pigs': ('6k1/3R4/8/8/8/R7/8/6K1 w - - 0 1', 'Raa7'),
    'rook_lift': ('3q2k1/8/8/8/8/8/8/R5K1 w - - 0 1', 'Ra3'),
    'open_rook': ('6k1/8/8/8/8/8/8/R5K1 w - - 0 1', 'Re1'),
    'behind_passer': ('6k1/8/8/4P3/8/8/8/R5K1 w - - 0 1', 'Re1'),
    'blockade': ('6k1/8/8/4p3/8/2N5/8/6K1 w - - 0 1', 'Ne4'),
    'protected_passer': ('6k1/8/8/8/3PP3/8/8/6K1 w - - 0 1', 'e5'),
    'connected_passers': ('6k1/8/8/8/3PP3/8/8/6K1 w - - 0 1', 'e5'),
    'passer_push': ('6k1/8/8/8/4P3/8/8/6K1 w - - 0 1', 'e5'),
    'outside_passer': ('6k1/6p1/8/8/P7/8/8/6K1 w - - 0 1', 'a5'),
    'opposition': ('8/7p/8/4k3/8/8/4K3/8 w - - 0 1', 'Ke3'),
    'cutoff': ('6k1/8/8/1P6/8/8/8/R5K1 w - - 0 1', 'Rd1'),
    'luft': ('6k1/8/8/8/8/8/5PPP/6K1 w - - 0 1', 'h3'),
    'fianchetto': (fenAfter('g3 d5'), 'Bg2'),
    'battery': ('6k1/8/8/8/8/3B4/8/3Q2K1 w - - 0 1', 'Qb1'),
    'central_knight': (fenAfter('e4 e5 Nf3 Nc6'), 'Nd4'),
    'en_passant': (fenAfter('e4 a6 e5 d5'), 'exd6'),
    'underpromotion': ('6k1/P7/8/8/8/8/8/6K1 w - - 0 1', 'a8=N'),
    'interpose': ('4r1k1/8/8/8/8/8/8/3BK3 w - - 0 1', 'Be2'),
  };
  for (final e in cases.entries) {
    test('root and replay agree on ${e.key}', () {
      final (fen, san) = e.value;
      final pos = Chess.fromSetup(Setup.parseFen(fen));
      final facts = MoveFactsAnalyzer.of(pos, pos.parseSan(san)! as NormalMove);
      final intent = QueryIntent(e.key);
      expect(CandidateSelector.moveRelevance(intent, facts), 1);
      final profile = const PositionFeatureExtractor().extractAll([line(fen, 1, 0, san)]).single;
      expect(HeuristicRanker.intentScore(intent, profile), 1);
      expect(profile.hasTag(e.key), isTrue);
    });
  }

  final combinations = {
    'deflection': ('7k/1q6/R7/8/1r6/8/8/1R4K1 w - - 0 1', 'Ra8+ Qxa8 Rxb4'),
    'remove_guard': ('7k/8/5n2/3r2B1/8/8/8/3R2K1 w - - 0 1', 'Bxf6+ Kg8 Rxd5'),
    'clearance': ('4k3/p7/8/8/8/8/8/1R2N1K1 w - - 0 1', 'Nf3 a6 Re1+'),
    'zwischenzug': ('4k3/8/8/5n2/8/2P1B3/8/5BK1 w - - 0 1', 'Bd4 Nxd4 Bb5+ Ke7 cxd4'),
  };
  for (final e in combinations.entries) {
    test('${e.key} requires the follow-up, not just the first move', () {
      final (fen, san) = e.value;
      final partial = san.substring(0, san.lastIndexOf(' '));
      final profiles = const PositionFeatureExtractor().extractAll([
        line(fen, 1, 0, san), line(fen, 2, 0, partial),
      ]);
      expect(profiles.first.hasTag(e.key), isTrue);
      expect(profiles.last.hasTag(e.key), isFalse);
    });
  }

  test('an opponent motif is not an exact match and a blocked file is not a rook pair', () {
    final fen = fenAfter('g3');
    final p = const PositionFeatureExtractor().extractAll([line(fen, 1, 0, 'd5 Bg2')]).single;
    expect(HeuristicRanker.intentScore(const QueryIntent('fianchetto'), p), 0);
    const blocked = '6k1/8/8/8/8/R7/4P3/4R1K1 w - - 0 1';
    final v = const PositionFeatureExtractor().extractAll([line(blocked, 1, 0, 'Re3')]).single;
    expect(v.hasTag('doubled_rooks'), isFalse);
  });

  test('three legal continuations for Black from the same pivot, reject a blunder and an illegal line', () async {
    final fen = fenAfter('e4');
    final pv = uciOf(fen, 'e5 Nf3');
    final pivot = fenAfter('e4 e5 Nf3');
    final result = await PlanComparer(
      candidates: 1, minPlies: 2,
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 14),
      analyse: (f, cfg, {onProgress, cancel}) async {
        expect(f, pivot);
        expect(cfg.multiPv, 6);
        EngineLine option(int id, int cp, String moves) => EngineLine(
          multipv: id, depth: 12, score: EngineScore.cp(cp), pvUci: uciOf(f, moves));
        return AnalysisResult(fen: f, config: cfg, lines: [
          option(1, 0, 'Nc6 Bb5 a6'), option(2, 15, 'Nf6 Nxe5 d6'),
          option(3, 35, 'd6 d4 Nd7'), option(4, 420, 'Qh4 Nxh4'),
          const EngineLine(multipv: 5, depth: 12, score: EngineScore.cp(-200), pvUci: ['a1a8']),
        ]);
      },
    ).compare(fen, lines: [EngineLine(multipv: 1, depth: 14, score: const EngineScore.cp(0), pvUci: pv)]);
    final routes = result.plans.single.routes;
    expect(routes.map((v) => v.style), PlanRisk.values);
    expect(routes.map((v) => v.cost).toSet(), {0, 15, 35});
    expect(routes.map((v) => v.branchMove).toSet(), hasLength(3));
    expect(routes.map((v) => v.steps).toSet(), hasLength(3));
    for (final v in routes) {
      expect(v.line.uci.take(2), pv);
      expect(v.reply, isNotNull);
      expect(v.line.truncated, isFalse);
      expect(v.branchMove, startsWith('2...'));
    }
  });

  test('a narrow first choice is carried forward to the next decision for the same player', () async {
    final fen = Chess.initial.fen;
    final calls = <String>[];
    final result = await PlanComparer(
      candidates: 1, minPlies: 2,
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 14),
      analyse: (f, cfg, {onProgress, cancel}) async {
        calls.add(f);
        final choices = calls.length == 1 ? ['Nf3 Nc6'] : ['Bc4 Bc5', 'Bb5 a6', 'd4 exd4'];
        return AnalysisResult(fen: f, config: cfg, lines: [
          for (final (i, san) in choices.indexed)
            EngineLine(multipv: i + 1, depth: 12, score: EngineScore.cp(-10 * i), pvUci: uciOf(f, san)),
        ]);
      },
    ).compare(fen, lines: [
      const EngineLine(multipv: 1, depth: 14, score: EngineScore.cp(0), pvUci: ['e2e4', 'e7e5']),
    ]);
    expect(calls, [fenAfter('e4 e5'), fenAfter('e4 e5 Nf3 Nc6')]);
    final routes = result.plans.single.routes;
    expect(routes.map((v) => v.pivot), everyElement(4));
    expect(routes.map((v) => v.line.san[4]).toSet(), {'Bc4', 'Bb5', 'd4'});
  });

  test('mate has only one line, three instructions and no invented alternatives', () {
    final fen = fenAfter('f3 e5 g4');
    final plan = plansOf(fen, [line(fen, 1, -999, 'Qh4#')]).single;
    expect(plan.routes.every((v) => v.conditional), isTrue);
    expect(plan.routes.map((v) => v.watch).toSet(), hasLength(3));
    expect(plan.routes.map((v) => v.line).toSet(), {plan.line});
  });
}
