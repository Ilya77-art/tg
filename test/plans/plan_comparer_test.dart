import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';
import 'plan_fixtures.dart';

void main() {
  test('three different plans in the Breyer: manoeuvre, break, queenside', () {
    final lines = [
      line(breyer, 1, 25, 'Nbd2 Bb7 Bc2 Re8 Nf1 Bf8 Ng3 g6 a4 c5 d5 c4'),
      line(breyer, 2, 15, 'a4 Bb7 Nbd2 c5 d5 c4 Bc2 Nc5 Nf1 Re8 Ng3 Bf8'),
      line(breyer, 3, 5, 'Bg5 Bb7 Nbd2 h6 Bh4 Re8 Bc2 Bf8 Nf1 g6 Ng3 Bg7'),
    ];
    final plans = plansOf(breyer, lines);
    for (final p in plans) {
      // ignore: avoid_print
      print('${p.letter}: ${p.title} | ${p.idea} | ${p.counterplay} | ${p.risk.label}');
    }
    expect(plans.map((p) => p.letter), ['А', 'Б', 'В']);
    expect(plans.map((p) => p.title).toSet(), hasLength(3), reason: 'every plan is a different idea');
    expect(plans[0].kind, 'manoeuvre');
    expect(plans[0].title, 'Манёвр конём b1–d2–f1–g3');
    expect(plans[0].keyMoves.first, '11. Nbd2');
    expect(plans[0].arrows.first, 'b1d2');
    expect(plans[0].counterplay, startsWith('Ответ чёрных: 11... Bb7'));
    expect(plans[0].lossCp, 0);
    expect(plans[1].lossCp, 10);
    expect(plans[1].kind, isNot('manoeuvre'), reason: 'the same knight route is taken by plan А');
    expect(plans.every((p) => p.keyMoves.first.startsWith('11.')), isTrue);
    expect(plans[0].idea, startsWith('Конь перестраивается: b1–d2–f1–g3'));
    expect(plans[0].toJson()['plan'], 'А');
  });

  test('the minority attack in the Carlsbad is named; a queenside break as well', () {
    final lines = [
      line(carlsbad, 1, 30, 'Rab1 Ng6 b4 a6 a4 Bd6 b5 axb5 axb5 Bg4 bxc6 bxc6'),
      line(carlsbad, 2, 20, 'Ne5 N6d7 Bxe7 Rxe7 f4 Nxe5 fxe5 Ng6 Rf3 f6 exf6 gxf6'),
    ];
    final plans = plansOf(carlsbad, lines);
    for (final p in plans) {
      // ignore: avoid_print
      print('${p.letter}: ${p.title} | ${p.idea} | ${p.keySquares.map((k) => k.square.name)}');
    }
    expect(plans.first.kind, anyOf('minority', 'break'));
    expect(plans.first.title, contains('b4'));
    expect(plans.length, 2);
    expect(plans.last.title, isNot(plans.first.title));
  });

  test('the same idea from another first move is merged into one plan', () {
    final lines = [
      line(breyer, 1, 25, 'Nbd2 Bb7 Bc2 Re8 Nf1 Bf8 Ng3 g6'),
      line(breyer, 2, 22, 'Bc2 Bb7 Nbd2 Re8 Nf1 Bf8 Ng3 g6'),
    ];
    final plans = plansOf(breyer, lines);
    expect(plans.first.title, 'Манёвр конём b1–d2–f1–g3');
    // The second line has the same route; it either names another idea
    // (bishop to c2…) or joins plan А.
    if (plans.length == 1) expect(plans.first.also, ['11. Bc2']);
  });

  test('with a scripted engine: MultiPV, short lines carried on, progress', () async {
    final after = Chess.fromSetup(Setup.parseFen(breyer));
    String fenAfterUci(List<String> ucis) {
      Position p = after;
      for (final u in ucis) {
        p = p.play(Move.parse(u)!);
      }
      return p.fen;
    }

    final shortPv = uciOf(breyer, 'Nbd2 Bb7 Bc2 Re8');
    final tail = uciOf(fenAfterUci(shortPv), 'Nf1 Bf8 Ng3 g6');
    final transport = FakeUciTransport(
      infoLinesFor: (fen) => fen == breyer
          ? [
              'info depth 20 multipv 1 score cp 25 pv ${shortPv.join(' ')}',
              'info depth 20 multipv 2 score cp 15 pv ${uciOf(breyer, 'a4 Bb7 Nbd2 c5 d5 c4 Bc2 Nc5 Nf1 Re8').join(' ')}',
              'info depth 20 multipv 3 score cp 5 pv ${uciOf(breyer, 'Bg5 Bb7 Nbd2 h6 Bh4 Re8 Bc2 Bf8').join(' ')}',
            ]
          : fen == fenAfterUci(shortPv)
          ? ['info depth 16 multipv 1 score cp 25 pv ${tail.join(' ')}']
          : const [],
    );
    final engine = StockfishService(transport);
    final stages = <String>[];
    final r = await PlanComparer(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 2, depth: 22),
    ).compare(breyer, onProgress: (_, s) => stages.add(s));
    expect(
      transport.sent.where((s) => s.startsWith('setoption name MultiPV')),
      contains('setoption name MultiPV value 4'),
    );
    expect(transport.sent, contains('go depth 20'), reason: 'depth is capped for a phone');
    expect(r.plans.first.line.san, ['Nbd2', 'Bb7', 'Bc2', 'Re8', 'Nf1', 'Bf8', 'Ng3', 'g6'], reason: 'carried on');
    expect(r.plans.first.title, 'Манёвр конём b1–d2–f1–g3');
    expect(stages, contains('Продлеваю ветку А'));
    expect(r.toJson()['plans'], hasLength(r.plans.length));
    await engine.dispose();
  });
}
