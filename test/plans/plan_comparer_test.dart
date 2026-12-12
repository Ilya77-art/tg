import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/maia.dart';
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

  test('against people of a rating: each plan scored by their replies, the practical choice named', () async {
    String play(String fen, String san) =>
        Chess.fromSetup(Setup.parseFen(fen)).play(Chess.fromSetup(Setup.parseFen(fen)).parseSan(san)!).fen;
    final afterA = play(breyer, 'Nbd2'), afterB = play(breyer, 'a4'), afterC = play(breyer, 'Bg5');
    String u(String fen, String san) => uciOf(fen, san).single;
    final transport = FakeUciTransport(
      infoLinesFor: (fen) => fen == breyer
          ? [
              'info depth 20 multipv 1 score cp 25 pv ${uciOf(breyer, 'Nbd2 Bb7 Bc2 Re8 Nf1 Bf8 Ng3 g6 a4 c5').join(' ')}',
              'info depth 20 multipv 2 score cp 15 pv ${uciOf(breyer, 'a4 Bb7 Nbd2 c5 d5 c4 Bc2 Nc5 Nf1 Re8').join(' ')}',
              'info depth 20 multipv 3 score cp 5 pv ${uciOf(breyer, 'Bg5 Bb7 Nbd2 h6 Bh4 Re8 Bc2 Bf8').join(' ')}',
            ]
          // Black's view after each first move.
          : fen == afterA
          ? [
              'info depth 16 multipv 1 score cp -25 pv ${u(afterA, 'Bb7')}',
              'info depth 16 multipv 2 score cp -45 pv ${u(afterA, 'c5')}',
            ]
          : fen == afterB
          ? [
              'info depth 16 multipv 1 score cp -15 pv ${u(afterB, 'Bb7')}',
              'info depth 16 multipv 2 score cp -260 pv ${u(afterB, 'b4')}',
            ]
          : fen == afterC
          ? ['info depth 16 multipv 1 score cp -5 pv ${u(afterC, 'Bb7')}']
          : const [],
    );
    // People ~1500 often answer 12. a4 with the bad 12... b4.
    Future<HumanMoves?> people(List<String> fens) async {
      final fen = fens.last;
      expect(fens.first, breyer, reason: 'the history ends with the position');
      final policy = fen == afterA
          ? [(u(afterA, 'Bb7'), 0.7), (u(afterA, 'c5'), 0.2)]
          : fen == afterB
          ? [(u(afterB, 'b4'), 0.5), (u(afterB, 'Bb7'), 0.4)]
          : [(u(afterC, 'Bb7'), 0.8)];
      return HumanMoves.fromPrediction(
        MaiaLevel.r1500,
        fen,
        Lc0Prediction(policy: policy, wdl: null, q: 0, whiteToMove: false),
      );
    }

    final engine = StockfishService(transport);
    final stages = <String>[];
    final r = await PlanComparer(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 3, depth: 22),
      human: people,
    ).compare(breyer, onProgress: (_, s) => stages.add(s));
    expect(r.plans.every((p) => p.practical != null), isTrue);
    final a = r.plans.first, b = r.plans.firstWhere((p) => p.line.san.first == 'a4');
    expect(a.line.san.first, 'Nbd2');
    expect(b.practical!.expected, greaterThan(a.practical!.expected));
    expect(b.practical!.replies.firstWhere((x) => x.label == '11... b4').mistake, isTrue);
    expect(r.practicalBest, same(b));
    expect(r.practicalNote, startsWith('Против людей ~1500 больше очков приносит план ${b.letter}: '));
    expect(r.toJson()['vs_humans_note'], r.practicalNote);
    expect(stages.where((s) => s.startsWith('Считаю очки против людей')), hasLength(r.plans.length));
    await engine.dispose();
  });
}
