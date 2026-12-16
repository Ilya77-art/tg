import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:chess_lens/core/plans/strategy_lab.dart';
import 'package:chess_lens/core/plans/study_session.dart';
import 'package:chess_lens/core/plans/strategy_goal.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/review/game_review.dart';
import 'package:chess_lens/core/review/playing_style.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'plan_fixtures.dart';

const _cfg = EngineConfig(threads: 1, hashMb: 16, depth: 12, multiPv: 3);
const _opening = 'e4 e5 Nf3 Nc6 Bb5 a6 Ba4 Nf6 O-O Be7 Re1 b5 Bb3 d6 c3 O-O h3 Nb8 d4 Nbd7 Nbd2 Bb7 Bc2 Re8 Nf1 Bf8 Ng3 g6 a4 c5';

AnalysisResult _result(String fen, String san) => AnalysisResult(fen: fen, config: _cfg, lines: [
  EngineLine(multipv: 1, depth: 12, score: const EngineScore.cp(20), pvUci: uciOf(fen, san)),
]);

StrategyLab _lab() => StrategyLab(config: _cfg, cancel: CancelToken(),
    extract: (lines, _) async => const PositionFeatureExtractor().extractAll(lines),
    analyse: (fen, cfg, {onProgress, cancel}) async {
      if (fen == Chess.initial.fen) return _result(fen, 'e4 e5 Nf3 Nc6');
      if (fen == fenAfter('e4')) return _result(fen, 'c5 Nf3 d6');
      if (fen == fenAfter('e4 e5')) return _result(fen, 'Nf3 Nc6 Bb5 a6');
      throw StateError('Unexpected $fen');
    });

void main() {
  test('two boards keep the original prefix, player, goal and undo point for Black', () async {
    final f=fenAfter('e4');
    final study=StudySession(line(f,1,0,'e5 Nf3 Nc6 Bb5'),request:StrategyGoal.parse('Без жертвы фигуры'));
    final lab=StrategyLab(config:_cfg,cancel:CancelToken(),
      extract:(lines,_) async=>const PositionFeatureExtractor().extractAll(lines),
      analyse:(fen,config,{cancel,onProgress}) async {
        if(fen==fenAfter('e4 e5')) return _result(fen,'Bc4 Nc6');
        if(fen==fenAfter('e4 e5 Bc4')) return _result(fen,'Nc6 Nf3');
        throw StateError('Wrong side or position');
      });
    expect(study.turn,'чёрных');
    await study.ask('А если он сыграет …Сc4?',lab);
    expect(study.line.san,['e5','Bc4','Nc6','Nf3']);
    expect(study.line.startFen,f);
    expect(study.ply,3);
    expect(study.comparison.after,fenAfter('e4 e5 Bc4 Nc6'));
    final why=await study.ask('Почему?',lab);
    expect(why,contains('Nc6'));
    expect(study.goal.requiredIdeas.any((i)=>i.negated),isTrue);
    await expectLater(study.ask('А если он сыграет e6?',lab),throwsFormatException);
    expect(study.history.length,2);
    study.undo();
    expect(study.line.san,['e5','Nf3','Nc6','Bb5']);
    expect(study.canUndo,isFalse);
  });

  test('adding a constraint retains squares, limits and contingency without mutating the old goal',(){
    final start=StrategyGoal.parse('Через три хода конь на f3, потеря до 0,40, иначе эндшпиль');
    final next=start.refine('А без размена ферзей?');
    expect(next.requiredIdeas.map((q)=>q.id),contains(Intents.queensKept));
    expect(start.requiredIdeas,isEmpty);
    expect(next.squares,start.squares);
    expect(next.limitCp,40);
    expect(next.latest,3);
    expect(next.fallback.first.id,Intents.endgame);
    expect(()=>next.refine('без коня на f3'),throwsFormatException);
  });

  test('a cancelled dialogue does not replace the game or append history',() async {
    final lab=_lab()..cancel.cancel();
    final study=StudySession(line(Chess.initial.fen,1,0,'e4 e5'));
    await expectLater(study.ask('Что дальше?',lab),throwsStateError);
    expect(study.history,isEmpty);
    expect(study.line.san,['e4','e5']);
  });

  test('pinning an intermediate ply changes the material comparison and clamps backward navigation',(){
    final study=StudySession(line(Chess.initial.fen,1,0,'e4 d5 exd5 Qxd5'));
    study.pin=2;
    study.seek(3);
    expect(study.comparison.delta.materialBefore,0);
    expect(study.comparison.delta.materialAfter,1);
    study.seek(0);
    expect(study.ply,2);
    study.seek(4);
    expect(study.comparison.delta.materialAfter,0);
  });

  test('builds three stages over 15 turns, keeping root score and legal moves', () async {
    final seed = line(Chess.initial.fen, 1, 52, 'e4 e5');
    final h = await Horizon.build(seed, (fen, cfg, {onProgress, cancel}) async {
      expect(fen, seed.endFen);
      return _result(fen, _opening.substring(6));
    }, _cfg, CancelToken());
    expect(h.turns, 15);
    expect(h.line.endFen, fenAfter(_opening));
    expect(h.line.score.cp, 52);
    expect(h.stages.map((s) => s.ply), [0, 10, 20]);
    expect(h.stages.every((s) => s.detail.isNotEmpty && s.change.isNotEmpty), isTrue);
  });

  test('mate, cycles, cancellation and invalid continuations never pad the line', () async {
    final mate = line(Chess.initial.fen, 1, 0, 'f3 e5 g4 Qh4#');
    final cycle = line(Chess.initial.fen, 1, 0, 'Nf3 Nf6 Ng1 Ng8 Nf3 Nf6 Ng1 Ng8');
    final never = _lab().analyse;
    expect((await Horizon.build(mate, never, _cfg, CancelToken())).stop, 'Мат');
    expect((await Horizon.build(cycle, never, _cfg, CancelToken())).turns, 4);
    await expectLater(Horizon.build(mate, never, _cfg, CancelToken()..cancel()), throwsStateError);
    final short = line(Chess.initial.fen, 1, 0, 'e4');
    final h = await Horizon.build(short, (fen, cfg, {onProgress, cancel}) async =>
        AnalysisResult(fen: fen, config: cfg, lines: const [
          EngineLine(multipv: 1, depth: 10, score: EngineScore.cp(0), pvUci: ['e2e4']),
        ]), _cfg, CancelToken());
    expect(h.line.san, ['e4']);
    expect(h.stop, contains('проверку'));
  });

  test('checks each decision after best defence and stops at an impossible next step', () async {
    final lab = _lab();
    final own = await lab.check(Chess.initial.fen, moves: ['e4', 'Кf3']);
    expect(own.steps, hasLength(2));
    expect(own.line.san.take(4), ['e4', 'e5', 'Nf3', 'Nc6']);
    final blocked = await lab.check(Chess.initial.fen, moves: ['e4', 'e5']);
    expect(blocked.steps, hasLength(1));
    expect(blocked.note, contains('не получается'));
    await expectLater(lab.check(Chess.initial.fen, moves: ['e5']), throwsFormatException);
    final counter = await CounterPlan.after(fenAfter('e4'), lab.analyse, _cfg, lab.cancel);
    expect(counter.single.goal, isNotEmpty);
    expect(counter.single.defence, contains('Nf3'));
  });

  test('dialogue follows the selected branch and an alternative by the other side', () async {
    final lab = _lab();
    final chat = PlanDialogue(Chess.initial.fen)..select(line(Chess.initial.fen, 1, 0, 'e4 e5 Nf3 Nc6'));
    Future<String> ask(String q) => chat.ask(q, lab, style: 'профиль', plan: 'план', watch: 'осторожно');
    expect(await ask('Что дальше?'), contains('e4 e5'));
    expect(await ask('Почему?'), contains('e4 e5'));
    expect(await ask('Что дальше?'), contains('Nf3 Nc6'));
    await ask('Сначала');
    expect(await ask('А если он сыграет c5?'), contains('c5'));
    expect(chat.branch!.startFen, fenAfter('e4'));
    expect(chat.opponent, isTrue);
    expect(await ask('Мой стиль'), 'профиль');
    expect(await ask('Какой риск?'), contains('c5'));
    expect(chat.history, hasLength(7));
  });

  test('map marks a legal lever, a route, replies, passed and isolated pawns', () {
    final l = line(fenAfter('e4 e5'), 1, 0, 'd4 exd4');
    final marks = strategyMap(l, 0);
    expect(marks.any((m) => m.layer == MapLayer.breaks && m.to?.name == 'd4'), isTrue);
    expect(marks.any((m) => m.layer == MapLayer.reply && m.note.contains('exd4')), isTrue);
    expect(strategyMap(l, 2).where((m) => m.layer == MapLayer.route), isEmpty);
    final p = line('7k/8/8/3P4/8/8/8/K7 w - - 0 1', 1, 0, 'd6');
    final squares = strategyMap(p, 0).where((m) => m.from.name == 'd5');
    expect(squares.map((m) => m.layer), containsAll([MapLayer.key, MapLayer.weak, MapLayer.route]));
  });

  test('style projection uses only my moves, is idempotent and can be disabled or cleared', () async {
    final game = GameTree();
    var node = game.root;
    final evals = <String, ReviewEval>{};
    for (final m in uciOf(game.rootFen, _opening)) {
      evals[node.fen] = ReviewEval.of(AnalysisResult(fen: node.fen, config: _cfg, lines: [
        EngineLine(multipv: 1, depth: 12, score: const EngineScore.cp(0), pvUci: [m]),
      ]));
      node = game.addMove(node, Move.parse(m)!)!;
    }
    final r = GameReview.build(rootFen: game.rootFen, mainline: game.mainline(), evalOf: (f) => evals[f]);
    final store = MemoryKvStore();
    final profile = PlayingStyle(store);
    expect(profile.preference, isNull);
    profile.observe(r, true);
    expect(profile.count, 15);
    expect(profile.preference, isNotNull);
    expect(profile.summary, contains('Точность'));
    await profile.save();
    final restored = PlayingStyle(store);
    await restored.read();
    restored.observe(r, true);
    expect(restored.count, profile.count);
    expect(restored.active, profile.active);
    restored.enabled = false;
    expect(restored.preference, isNull);
    await restored.clear();
    await profile.read();
    expect(profile.count, 0);
  });
}
