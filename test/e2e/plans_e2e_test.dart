// Plan comparison with the REAL Stockfish binary.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e/plans_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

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
