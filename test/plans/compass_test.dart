import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/features/motifs.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/plans/compass.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:chess_lens/core/plans/strategy_goal.dart';
import 'package:chess_lens/core/plans/strategy_lab.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'plan_fixtures.dart';

void main() {
  test('style words, word boundaries and deadlines are independent', () {
    for(final s in ['Хочу построить пешечный центр','Как построить батарею на линии e?',
      'сравни три степени риска','высокая активность','средняя игра','атака в центре']) {
      expect(PlanRisk.requested(s), isNull, reason:s);
    }
    for(final s in ['Не хочу рисковать','надёжно','без лишнего риска','не хочу острой игры']) {
      expect(PlanRisk.requested(s),PlanRisk.low,reason:s);
    }
    expect(PlanRisk.requested('сравни варианты с умеренным риском'),PlanRisk.medium);
    expect(PlanRisk.requested('я готов рискнуть'),PlanRisk.high);
    expect(StrategyGoal.routes('Не хочу рисковать'),isTrue);
    final g=StrategyGoal.parse('Найди спокойный план за три хода');
    expect((g.style,g.earliest,g.latest),(PlanRisk.low,1,3));
    final exact=StrategyGoal.parse('через пять своих ходов конь на e5');
    expect((exact.earliest,exact.latest),(5,5));
    expect(()=>StrategyGoal.parse('за шестнадцать ходов конь на d5'),throwsFormatException);
    final combined=StrategyGoal.parse('Хочу зажать соперника за три хода, без риска, желательно без размена ферзей, иначе перейти в эндшпиль');
    expect(combined.requiredIdeas.map((q)=>q.id),contains('space_control'));
    expect(combined.preferred.map((q)=>q.id),contains(Intents.queensKept));
    expect(combined.fallback.map((q)=>q.id),contains(Intents.endgame));
    expect(combined.style,PlanRisk.low);
    expect(combined.limitCp,isNull);
  });

  test('a pawn centre must survive the reply at the requested turn', () {
    final g=StrategyGoal.parse('Хочу построить пешечный центр через два хода');
    expect(g.requiredIdeas.map((q)=>q.id),contains('central_duo'));
    expect(g.evaluate(line(Chess.initial.fen,1,0,'d4 Nf6 e4 e6'),cost:0).exact,isTrue);
    expect(g.evaluate(line(Chess.initial.fen,1,0,'d4 Nf6 e4 Nxe4'),cost:0).exact,isFalse);
  });

  test('risk follows the continuation, even when every move is quiet', () {
    BranchEvidence sample({int loss=0,int checks=0,bool dip=false,bool reply=true}) =>
        BranchEvidence(loss:loss,checks:checks,materialDip:dip,shield:false,exchanges:false,
          depth:12,hasReply:reply,mate:false);
    expect(sample(loss:5).risk,PlanRisk.low);
    expect(sample(loss:30).risk,PlanRisk.medium);
    expect(sample(checks:1,dip:true).risk,PlanRisk.high);
    expect(sample(reply:false).risk,isNull);
    expect(sample(loss:70).risk,PlanRisk.high);
  });

  test('compound request preserves exclusions, secondary goals and decimal cap', () {
    final g=StrategyGoal.parse('Атака на короля без жертвы фигуры, желательно форпост, с возможностью перейти в выгодный эндшпиль, если атака не получится. Допустимая потеря оценки — 0,4 пешки.');
    expect(g.limitCp,40);
    expect(g.requiredIdeas.where((q)=>!q.negated).map((q)=>q.id),contains(Intents.kingAttack));
    expect(g.requiredIdeas.where((q)=>q.negated).map((q)=>q.id),contains(Intents.pieceSacrifice));
    expect(g.preferred.map((q)=>q.id),contains(Intents.outpost));
    expect(g.fallback.map((q)=>q.id),contains(Intents.endgame));
    expect(g.profitableFallback,isTrue);
    final b=StrategyGoal.parse('через 8–10 ходов сильного коня против плохого слона и изолированную пешку у соперника');
    expect((b.earliest,b.latest),(8,10));
    expect(b.requiredIdeas.map((q)=>q.id),containsAll(['knight_v_bad','enemy_iso']));
    expect(StrategyGoal.parse('Цена до 35 cp').limitCp,35);
    expect(()=>StrategyGoal.parse('через 20 ходов конь на f3'),throwsFormatException);
  });

  test('endpoint rejects transient square, loss above budget, wrong side and wrong time', () {
    final g=StrategyGoal.parse('через 2 хода конь на f3, потеря до 0.40');
    final short=line(Chess.initial.fen,1,25,'Nf3 d5');
    final ok=line(Chess.initial.fen,1,25,'Nf3 d5 d4 Nf6');
    final back=line(Chess.initial.fen,1,25,'Nf3 d5 Ng1 Nf6');
    expect(g.evaluate(short,cost:0).exact,isFalse);
    expect(g.evaluate(ok,cost:40).exact,isTrue);
    expect(g.evaluate(ok,cost:41).exact,isFalse);
    expect(StrategyGoal.parse('через 2 хода конь на f6 у соперника').evaluate(ok,cost:0).exact,isTrue);
    expect(StrategyGoal.parse('через 2 хода без коня на f3').evaluate(ok,cost:0).exact,isFalse);
    expect(StrategyGoal.parse('через 2 хода без коня на f3').evaluate(back,cost:0).exact,isTrue);
    expect(g.evaluate(back,cost:0).exact,isFalse);
    expect(StrategyGoal.parse('через 2 хода конь на f6').evaluate(ok,cost:0).exact,isFalse);
    expect(StrategyGoal.parse('через 2 хода полный контроль малого центра').evaluate(back,cost:0).exact,isFalse);
    expect(StrategyGoal.parse('через 2 хода конь на f6')
        .evaluate(line(fenAfter('d4'),1,0,'Nf6 c4 e6 Nc3'),cost:0).exact,isTrue);
  });

  test('fallback is evaluated independently and uses the side-to-move score', () {
    final g=StrategyGoal.parse('мат ферзём, иначе выгодный ладейный эндшпиль');
    const f='6k1/4r3/8/8/8/8/4R3/6K1 b - - 0 1';
    final l=line(f,1,-50,'Ra7');
    expect(g.evaluate(l,cost:0).exact,isFalse);
    expect(g.evaluate(l,cost:0,reserve:true).exact,isTrue);
    expect(g.evaluate(l.copyWith(score:const EngineScore.cp(50)),cost:0,reserve:true).exact,isFalse);
  });

  test('a second plan after the same reply respects the cumulative cost limit', () async {
    final engine=Compass(StrategyLab(cancel:CancelToken(),
      config:const EngineConfig(threads:1,hashMb:16,multiPv:3,depth:12),
      analyse:(f,c,{onProgress,cancel}) async {
        final variations=f==fenAfter('Nf3') ? ['d5 Nc3 Nf6'] :
            f==fenAfter('Nf3 d5') ? ['Nc3 Nf6','d4 Nf6'] : ['Nf6'];
        return AnalysisResult(fen:f,config:c,lines:[
          for(final (i,san) in variations.indexed)
            EngineLine(multipv:i+1,depth:12,score:EngineScore.cp(20-20*i),pvUci:uciOf(f,san)),
        ]);
      },
      extract:(l,b) async=>const PositionFeatureExtractor().extractAll(l)),(_){});
    final first=line(Chess.initial.fen,1,20,'Nf3');
    final g=StrategyGoal.parse('через 2 хода конь на c3, иначе продвижение центральной пешки, потеря до 0,30');
    final node=(await engine.branches(first,g,10)).single;
    expect(node.path.main.exact,isTrue);
    expect(node.path.backup!.exact,isFalse);
    expect(node.reserveLine!.line.san,['Nf3','d5','d4','Nf6']);
    expect(node.reserveLine!.cost,30);
    expect((await engine.branches(first,g,11)).single.reserveLine,isNull);
  });

  test('geometric resources require a real cause and the correct player', () {
    const f='4r1k1/5ppp/8/8/8/8/3N4/3Q2K1 w - - 0 1';
    final p=Chess.fromSetup(Setup.parseFen(f));
    expect(Motifs.read(p,Side.white),isNot(contains('full_shield')));
    expect(Motifs.read(p,Side.black),contains('full_shield'));
    expect(Motifs.read(p,Side.white),isNot(contains('two_wings')));
  });

  test('new terms are ranked from the replay and compose with alternatives', () {
    final a=line(Chess.initial.fen,1,0,'e4 d5 exd5 Qxd5 Nc3');
    final p=const PositionFeatureExtractor().extract(a);
    expect(HeuristicRanker.intentScore(const QueryIntent('central_advance'),p),1);
    expect(HeuristicRanker.intentScore(const QueryIntent('rank_double'),p),0);
    final intents=QueryIntentParser.parse('перегрузка защитника или матовая сеть, без размена ферзей');
    expect(intents.where((i)=>i.alternative!=null).map((i)=>i.id),['overload','king_net']);
    expect(intents.map((i)=>i.id),contains(Intents.queensKept));
  });

  test('pressure distinguishes only legal move from a quiet only good move', () {
    final f=Chess.initial.fen;
    final a=line(f,1,30,'d4'), b=line(f,2,-130,'c4');
    final high=Decision.measure(f,[a,b]);
    final low=Decision.measure(f,[a,b.copyWith(score:const EngineScore.cp(22))]);
    expect(high.difficulty,greaterThan(low.difficulty));
    expect(high.good,1);
    expect(Decision.measure(f,[a]).difficulty,0);
    expect(Compass.loss(const EngineScore.cp(-50),const EngineScore.cp(20),false),70);
  });

  test('limited horizon is cut before a later match, and cancellation stops extension', () async {
    final token=CancelToken();
    final engine=Compass(StrategyLab(cancel:token,
      config:const EngineConfig(threads:1,hashMb:16,multiPv:3,depth:12),
      analyse:(f,c,{onProgress,cancel}) async=>throw StateError('unexpected search'),
      extract:(l,b) async=>const PositionFeatureExtractor().extractAll(l)),(_){});
    final l=line(Chess.initial.fen,1,0,'e4 e5 Nf3 Nc6');
    final path=await engine.assess(l,StrategyGoal.parse('через 1 ход конь на f3'),0);
    expect(path.main.exact,isFalse);
    expect(path.line.san,['e4','e5']);
    final interval=StrategyGoal.parse('через 1–2 хода конь на g1');
    expect((await engine.assess(l,interval,0)).main.exact,isTrue);
    final afterReply=await engine.assess(l,interval,0,minPlies:4);
    expect(afterReply.line.san,['e4','e5','Nf3','Nc6']);
    expect(afterReply.main.exact,isFalse);
    token.cancel();
    await expectLater(engine.assess(l,StrategyGoal.parse('через 4 хода конь на f3'),0),throwsStateError);
  });
}
