import 'package:chess_lens/core/plans/position_lens.dart';
import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/plans/strategy_lab.dart';
import 'package:chess_lens/core/plans/compass.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'plan_fixtures.dart';

void main() {
  test('structures keep side, game state and concrete weaknesses',(){
    final lens=PositionLens(carlsbad);
    expect(lens.structure?.id,'carlsbad');
    expect(lens.plan(Side.white),contains('меньшинства'));
    expect(lens.plan(Side.black),contains('королевском'));
    expect(PositionLens(fenAfter('e4 e6 d4 d5 e5')).structure?.id,'french');
    expect(PositionLens(fenAfter('f3 e5 g4 Qh4#')).question,contains('Мат'));
    expect(PositionLens(fenAfter('e4 e5 Bb5')).turn,'Ход чёрных');
    expect(PositionLens(fenAfter('e4 d5 Bb5+')).question,contains('шаха'));
    final end=PositionLens('7k/8/8/3P4/8/8/8/K7 b - - 0 1');
    expect(end.pieces,isEmpty);
    expect(end.question,contains('d5'));
    expect(end.pawns(Side.white),contains('d5'));
  });

  test('routes follow original pieces and compare the same ply after distinct replies',(){
    final f=Chess.initial.fen;
    final a=line(f,1,25,'Nf3 d5');
    final b=line(f,2,20,'d4 d5');
    final report=PositionReport(PositionLens(f),[b,a,a,line(fenAfter('e4'),1,60,'e5'),a.copyWith(truncated:true)],
        responses:[a,line(f,1,10,'Nf3 e5')]);
    expect(report.lines,[a,b]);
    expect(report.goal?.title,'g1 → f3');
    expect(report.targetPly,2);
    expect(report.support,Support.repeated);
    expect(report.matches,2);
    expect(report.reaches(b),isNull);
    expect(report.reaches(line(f,1,0,'Nf3')),isNull);
    expect(report.destination,contains('f3'));
    expect(report.chain.first.note,contains('e5'));
    expect(report.chain.last.label,contains('d5'));
    expect(report.contrast,contains('0,05'));
  });

  test('a captured knight cannot keep its route when another knight moves',(){
    final f=fenAfter('e4 e5 Nf3 Nc6');
    final a=line(f,1,5,'Nxe5 Nxe5 Nc3 d6');
    final report=PositionReport(PositionLens(f),[a]);
    expect(report.routes.where((r)=>r.piece.square.name=='f3'),isEmpty);
    expect(report.trades.single.given,Role.knight);
    expect(report.trades.single.taken,Role.pawn);
    expect(report.alternative(report.trades.first),isNull);
  });

  test('the black side sees the right sign and two real alternatives to an exchange',(){
    final f=fenAfter('e4 e5 Nf3 Nc6 Bb5 a6 Bxc6');
    final a=line(f,1,-45,'dxc6 O-O');
    final b=line(f,2,22,'bxc6 O-O');
    final report=PositionReport(PositionLens(f),[b,a]);
    expect(report.first,a);
    expect(report.cost(b),67);
    expect(report.trades,isEmpty);
    final root=fenAfter('e4 e5 Nf3 Nc6 Bb5 a6');
    final trade=line(root,1,-32,'Bxc6 dxc6');
    final keep=line(root,2,10,'Ba4 Nf6');
    final offers=PositionReport(PositionLens(root),[trade,keep]);
    expect(offers.trades.single.taken,Role.knight);
    expect(offers.alternative(offers.trades.single),keep);
    expect(offers.verdict(offers.trades.single),contains('слабее на 0,42'));
  });

  test('castling moves the correct rook and en passant is never a queen trade',(){
    final root=fenAfter('e4 e5 Nf3 Nc6 Bc4 Bc5');
    final a=line(root,1,10,'O-O Nf6');
    final report=PositionReport(PositionLens(root),[a]);
    expect(report.chain.first.note,contains('g1'));
    expect(report.routes.where((r)=>r.piece.square.name=='h1').every((r)=>r.after.square.name=='f1'),isTrue);
    final ep=fenAfter('e4 a6 e5 d5');
    final take=PositionReport(PositionLens(ep),[line(ep,1,0,'exd6 cxd6')]);
    expect(take.chain.first.note,contains('проходе'));
    expect(take.trades,isEmpty);
  });

  test('clearing d2 lets the bishop cover the loose knight on g5',(){
    final f=fenAfter('e4 e5 Nf3 Nc6 Bc4 Nf6 Ng5 d5 exd5 Nxd5');
    final report=PositionReport(PositionLens(f),[line(f,1,71,'d4 exd4 O-O Be7 Nxf7 Kxf7')]);
    expect(report.question,contains('g5'));
    expect(report.defenders(report.first!).single,(Square.fromName('c1'),Square.fromName('g5')));
    expect(report.chain.first.note,contains('c1 теперь защищает g5'));
    expect(report.trades.single.taken,Role.pawn);
    expect(PositionLens.topic('Какую фигуру улучшить?'),'pieces');
    expect(PositionLens.topic('Хочу сыграть без размена ферзей'),isNull);
    expect(report.response('summary'),contains('d4'));
  });

  test('cancelled search cannot publish a report',() async {
    final lab=StrategyLab(config:const EngineConfig(threads:1,hashMb:16,depth:10,multiPv:3),
        cancel:CancelToken()..cancel(),
        extract:(lines,_) async=>const PositionFeatureExtractor().extractAll(lines),
        analyse:(fen,config,{cancel,onProgress}) async=>throw StateError('Unexpected search'));
    await expectLater(PositionReport.probe(PositionLens(Chess.initial.fen),Compass(lab,(_){})),throwsStateError);
  });
}
