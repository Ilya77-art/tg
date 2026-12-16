// Plan comparison with the REAL Stockfish binary.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e/plans_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';
import 'package:chess_lens/core/plans/compass.dart';
import 'package:chess_lens/core/plans/strategy_review.dart';
import 'package:chess_lens/core/plans/position_lens.dart';
import 'package:chess_lens/core/plans/study_session.dart';
import 'package:chess_lens/core/plans/strategy_goal.dart';
import 'package:dartchess/dartchess.dart' show Chess;
import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/plans/strategy_lab.dart';

import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/review/game_review.dart';
import 'package:chess_lens/core/review/training.dart';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:flutter_test/flutter_test.dart';

import '../plans/plan_fixtures.dart';
import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];

// ignore: avoid_print
void _log(Object o) => print(o);

void main() {
  final skip = _stockfish == null ? 'set STOCKFISH_PATH to run' : false;
  late StockfishService engine;
  late PlanComparer comparer;

  setUp(() {
    engine = StockfishService(ProcessUciTransport(_stockfish!));
    comparer = PlanComparer(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 64, multiPv: 1, depth: 18),
    );
  });
  tearDown(() => engine.dispose());

  test('real game review creates a mate prevention exercise only for the responsible side', () async {
    final game = GameTree.fromPgn('1. f3 e5 2. g4 Qh4# 0-1');
    const config = EngineConfig(threads: 1, hashMb: 32, depth: 12, multiPv: 3);
    final evals = <String, ReviewEval>{};
    for (final n in [game.root, ...game.mainline()]) {
      evals[n.fen] = ReviewEval.of(await engine.analyse(n.fen, config));
    }
    final review = GameReview.build(rootFen: game.rootFen, mainline: game.mainline(), evalOf: (f) => evals[f]);
    final tasks = ExerciseBuilder.fromReview(review, true, (f) => evals[f]);
    final lost = tasks.singleWhere((t) => t.played == 'g4');
    expect(lost.theme, 'Защита от мата');
    expect(lost.reply, contains('Qh4#'));
    expect(lost.answers.first.san.first, isNot('g4'));
    expect(ExerciseBuilder.fromReview(review, false, (f) => evals[f]).any((t) => t.played == 'g4'), isFalse);
  }, skip: skip);

  test('strategy study calculates replies, checks a thematic plan and rejects a mating blunder', () async {
    final token = CancelToken();
    final lab = StrategyLab(analyse: comparer.analyse, config: comparer.config.copyWith(depth: 13),
      cancel: token, extract: (lines, _) async => const PositionFeatureExtractor().extractAll(lines));
    final result = await lab.check(fenAfter('f3 e5'), moves: ['g4']);
    expect(result.summary, contains('Qh4#'));
    expect(result.critical.lossCp, greaterThan(250));
    final enemy = await CounterPlan.after(result.line.fens.first, lab.analyse, lab.config, token);
    expect(enemy.first.line.san.first, 'Qh4#');
    expect(enemy.first.defence, contains('Мат'));
    final mate = await lab.check(fenAfter('f3 e5 g4'), goal: 'мат ферзём');
    expect(mate.line.san.first, 'Qh4#');
    expect(mate.note, contains('признаки цели'));
    final h = await Horizon.build(line(breyer, 1, 25, 'Nbd2 Bb7'), lab.analyse, lab.config, token);
    expect(h.turns, inInclusiveRange(10, 15));
    expect(h.line.truncated, isFalse);
    expect(h.stages.length, 3);
    _log('study · ${result.summary} / ${mate.note} / ${h.line.formatted()}');
  }, skip: skip, timeout: const Timeout(Duration(minutes: 2)));

  test('compass compares replies, tests a future board and expands legal branches', () async {
    final lab=StrategyLab(analyse:comparer.analyse,config:comparer.config.copyWith(depth:11),
        cancel:CancelToken(),extract:(lines,_) async=>const PositionFeatureExtractor().extractAll(lines));
    final compass=Compass(lab,(_){});
    final goal=StrategyGoal.parse('Через 2 хода конь на f3, потеря до 0,45');
    final r=await compass.run(Chess.initial.fen,goal);
    expect(r.confirmed,isTrue);
    final o=r.options.first;
    expect(o.path.main.exact,isTrue);
    expect(o.path.line.uci.length,4);
    expect(o.cost,lessThanOrEqualTo(45));
    expect(o.replies,hasLength(3));
    expect(o.direct, o.replies.where((n)=>goal.evaluate(n.path.line,cost:n.path.cost).exact).length);
    expect(o.withFallback,0);
    expect(o.covered,o.direct);
    expect(o.plan.routes.where((r)=>!r.conditional).every((r)=>r.evidence!=null),isTrue);
    expect(o.myDifficulty,inInclusiveRange(1,10));
    expect(o.pressure,inInclusiveRange(1,10));
    expect(o.plan.routes.map((v)=>v.style),PlanRisk.values);
    for(final n in o.replies) {
      expect(n.path.line.uci.first,o.plan.line.uci.first);
      expect(n.path.line.truncated,isFalse);
      expect(n.path.line.uci[1],n.answer.line.uci.first);
    }
    final sub=await compass.expand(o.replies.first,goal);
    expect(sub.length,3);
    expect(sub.first.path.line.uci.take(3),o.path.line.uci.take(3));
    final review=StrategyReview(compass,PlanChoice.main(o),goal);
    final checks=await review.test();
    expect(checks.checks.length,greaterThanOrEqualTo(3));
    expect(checks.checks.every((t)=>!t.line.truncated && t.line.uci.first==o.path.line.uci.first),isTrue);
    expect(checks.checks.map((t)=>t.reply).toSet().length,checks.checks.length);
    final sequence=await review.order();
    expect(sequence.length,2);
    expect(sequence.first.swap,isNotNull);
    expect(sequence.every((s)=>s.line.startFen==Chess.initial.fen),isTrue);
    final insight=await PositionReport.probe(PositionLens(breyer),compass);
    expect(insight.lines.length,greaterThanOrEqualTo(3));
    expect(insight.chain,isNotEmpty);
    expect(insight.responses,hasLength(3));
    expect(insight.responses.every((l)=>l.startFen==breyer && !l.truncated && l.uci.first==insight.first!.uci.first),isTrue);
    expect(insight.responses.map((l)=>l.uci[1]).toSet(),hasLength(3));
    expect(insight.destination,isNotEmpty);
    final study=StudySession(line(Chess.initial.fen,1,25,'e4 e5 Nf3 Nc6'));
    await study.investigate(lab);
    expect(study.replies.length,3);
    expect(study.replies.every((r)=>r.full.san.first=='e4' && !r.full.truncated),isTrue);
    final answer=await study.ask('А если он сыграет …с5?',lab);
    expect(answer,contains('c5'));
    expect(study.line.san.take(2),['e4','c5']);
    expect(study.line.uci.length,greaterThan(2));
    expect(study.undo(),isTrue);
    expect(study.line.san[1],'e5');
    _log('compass · ${r.examined} roots · ${o.path.line.formatted()} · ${o.covered}/${o.replies.length} · pressure ${o.pressure}');
  }, skip:skip,timeout:const Timeout(Duration(minutes:3)));

  void show(PlanComparison r) {
    for (final p in r.plans) {
      _log('${p.letter}: ${p.title} (${p.line.score.format()}, ${p.risk.label})');
      _log('   ${p.idea}');
      _log('   ${p.line.formatted(maxPlies: 12)}');
    }
  }

  void common(PlanComparison r) {
    expect(r.plans.length, greaterThanOrEqualTo(2));
    expect(r.plans.map((p) => p.title).toSet(), hasLength(r.plans.length), reason: 'different ideas');
    for (final p in r.plans) {
      expect(p.line.san.length, inInclusiveRange(8, 12), reason: '${p.letter}: ${p.line.san}');
      expect(p.keyMoves, isNotEmpty);
      expect(p.keyMoves.first, startsWith('11.'));
      expect(p.idea, isNotEmpty);
      expect(p.routes.map((v) => v.style), PlanRisk.values);
      for (final route in p.routes) {
        expect(route.line.truncated, isFalse);
        expect(route.line.uci.first, p.line.uci.first);
        _log('   ${route.style.name} · ${route.branchMove ?? 'общая линия'} · ${route.line.formatted()}');
      }
    }
    expect(r.plans.any((p) => p.routes.where((v) => !v.conditional)
        .map((v) => v.branchMove).toSet().length == 3), isTrue);
    expect(r.plans.first.lossCp, 0);
  }

  test(
    'the Breyer: plans of a closed Ruy Lopez',
    () async {
      final r = await comparer.compare(breyer);
      show(r);
      common(r);
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 3)),
  );

  test(
    'the Carlsbad: the minority attack is among the plans',
    () async {
      final r = await comparer.compare(carlsbad);
      show(r);
      common(r);
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 3)),
  );
}
