import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/plans/compass.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:chess_lens/core/plans/strategy_goal.dart';
import 'package:chess_lens/core/plans/strategy_lab.dart';
import 'package:chess_lens/core/plans/strategy_review.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'plan_fixtures.dart';

PlanChoice choiceOf(ValidatedLine l){
  final p=plansOf(l.startFen,[l]).first;
  final path=PathResult(l,StrategyGoal.parse('').evaluate(l,cost:0),null,0);
  return PlanChoice.main(StrategyOption(p,0,[],path));
}

Compass scripted(Map<String,List<(String,int)>> positions) {
  return Compass(StrategyLab(cancel:CancelToken(),config:const EngineConfig(
    threads:1,hashMb:16,depth:12,multiPv:4),
    extract:(lines,_) async=>const PositionFeatureExtractor().extractAll(lines),
    analyse:(f,cfg,{cancel,onProgress}) async {
      final rows=positions[f]??(throw StateError('Unexpected $f'));
      return AnalysisResult(fen:f,config:cfg,lines:[
        for(final (i,row) in rows.indexed)
          EngineLine(multipv:i+1,depth:12,score:EngineScore.cp(row.$2),pvUci:uciOf(f,row.$1)),
      ]);
    }),(_){});
}

void main(){
  final f=Chess.initial.fen;
  test('duel respects shorter horizon, perspective and three honest risk slots',(){
    final a=choiceOf(line(f,1,65,'e4 d5 exd5 Qxd5'));
    final b=choiceOf(line(f,2,20,'d4 d5 c4'));
    final duel=PlanDuel(a,b);
    expect(duel.limit,3);
    expect(duel.split,1);
    expect(duel.contrast,contains('А'));
    expect(duel.rows(30,null,null).firstWhere((r)=>r.$1=='Материал за вас').$2,'+1');
    expect(a.plan.routes.map((r)=>r.style),PlanRisk.values);
    expect(a.plan.routes.every((r)=>PlanChoice.unavailable(a.option,r,StrategyGoal.parse(''))!=null),isTrue);
    final other=choiceOf(line(fenAfter('e4'),1,-30,'e5 Nf3'));
    final third=choiceOf(line(fenAfter('e4'),2,50,'c5 Nf3'));
    expect(PlanDuel(other,third).contrast,contains('плана А'));
    expect(()=>PlanDuel(a,other),throwsFormatException);
  });

  test('a change in reply prevents the planned capture even without a goal',() async {
    final a=choiceOf(line(f,1,10,'e4 d5 exd5 Qxd5'));
    final engine=scripted({fenAfter('e4 c5'):[('Nf3 d6',20),('Nc3 Nc6',10)]});
    final review=StrategyReview(engine,a,StrategyGoal.parse(''));
    final result=await review.evaluate(line(fenAfter('e4'),1,12,'c5 Nf3'),[],0);
    expect(result.decision,Reaction.switchPlan);
    expect(result.detail,contains('невозможен'));
    expect(result.line.san,['e4','c5','Nf3','d6']);
    expect(result.original,isNull);
    expect(Resilience([result]).ratio,'0 / 1');
  });

  test('replay the planned move and exclude weak resistance from the ratio',() async {
    final a=choiceOf(line(f,1,10,'e4 e5 Nf3 Nc6'));
    final engine=scripted({fenAfter('e4 c5'):[('Nc3 Nc6',25),('Nf3 d6',5)]});
    final review=StrategyReview(engine,a,StrategyGoal.parse(''));
    final keep=await review.evaluate(line(fenAfter('e4'),1,15,'c5 Nf3'),[],0);
    expect(keep.decision,Reaction.hold);
    expect(keep.gap,20);
    expect(keep.line.san[2],'Nf3');
    final weak=await review.evaluate(line(fenAfter('e4'),1,15,'c5 Nf3'),[],90);
    expect(Resilience([keep,weak]).ratio,'1 / 1');
    final changed=await StrategyReview(engine,a,StrategyGoal.parse('Через 2 хода конь на c3'))
        .evaluate(line(fenAfter('e4'),1,15,'c5 Nf3'),[],0);
    expect(changed.decision,Reaction.adapt);
    expect(changed.line.san[2],'Nc3');
    expect(changed.original!.san[2],'Nf3');
  });

  test('black must drop an expensive continuation, even on a plausible reply',() async {
    final a=choiceOf(line(fenAfter('e4'),1,0,'e5 Nf3 Nc6 Bb5'));
    final engine=scripted({fenAfter('e4 e5 Bc4'):[('Nf6 d3',-15),('Nc6 Nf3',55)]});
    final change=await StrategyReview(engine,a,StrategyGoal.parse(''))
        .evaluate(line(fenAfter('e4 e5'),1,0,'Bc4 Nc6'),[],0);
    expect(change.gap,70);
    expect(change.decision,Reaction.switchPlan);
    expect(change.line.san,['e5','Bc4','Nf6','d3']);
    expect(change.original!.san[2],'Nc6');
  });

  test('coordinates can remain legal after the intended target moves away',() async {
    final a=choiceOf(line(f,1,20,'Nf3 e5 Nxe5 d6'));
    final engine=scripted({fenAfter('Nf3 d5'):[('Ne5 Nd7',10),('d4 e6',5)]});
    final change=await StrategyReview(engine,a,StrategyGoal.parse(''))
        .evaluate(line(fenAfter('Nf3'),1,12,'d5 Ne5'),[],0);
    expect(change.decision,Reaction.switchPlan);
    expect(change.detail,contains('прежней цели'));
    expect(change.line.san[2],'Ne5');
    expect(change.original,isNull);
  });

  test('a swap is calculated after a fresh best defence',() async {
    final a=choiceOf(line(f,1,10,'Nf3 d5 d4 Nf6'));
    final engine=scripted({
      f:[('Nf3 d5',30),('d4 Nf6',24)],
      fenAfter('d4'):[('Nf6 c4',23)],
      fenAfter('d4 Nf6'):[('c4 e6',22),('Nf3 d5',16)],
    });
    final result=await StrategyReview(engine,a,StrategyGoal.parse('')).reverse(0,await engine.variations(f,count:4));
    expect(result.$2!.san,['d4','Nf6','Nf3','d5']);
    expect(result.$1,contains('другой'));
    final blocked=choiceOf(line(f,1,0,'Nf3 d5 Ng5'));
    expect((await StrategyReview(engine,blocked,StrategyGoal.parse('')).reverse(0,[])).$2,isNull);
    engine.lab.cancel.cancel();
    await expectLater(StrategyReview(engine,a,StrategyGoal.parse('')).test(),throwsStateError);
  });
}
