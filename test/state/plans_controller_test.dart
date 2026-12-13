import 'dart:io';

import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/matching_fixtures.dart';
import '../plans/plan_fixtures.dart';

Future<(AnalysisController, FakeUciTransport)> _controller() async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(LlmMode.off);
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 2, depth: 18, threads: 1, hashMb: 16);
  await settings.setEngineEnabled(false);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(settings: settings, keyStore: MemoryKeyStore(), models: models);
  final transport = FakeUciTransport(infoLinesFor: (fen) => fen == breyer ? breyerInfo() : const []);
  final c = AnalysisController(
    engine: StockfishService(transport),
    settings: settings,
    llm: llm,
    runner: inlineRunner,
    session: MemoryKvStore(),
  );
  return (c, transport);
}

void main() {
  test('questions about plans are recognised', () {
    for (final q in [
      'какие здесь планы?',
      'Какой план?',
      'планы',
      'сравни планы',
      'какой план выбрать?',
      'разбери позицию и предложи план',
      'предложи три плана по уровню риска',
      'план с высоким риском',
      'план со средним риском',
      'надёжный план',
      'агрессивный план',
      'safe plan',
      'что делать?',
      'А что тут делать',
      'как играть дальше?',
      'план игры у белых',
    ]) {
      expect(AnalysisController.isPlansQuery(q), isTrue, reason: q);
    }
    for (final q in ['жертва фигуры', 'почему нельзя Nxe5?', 'планомерная атака на короля', 'атака меньшинства']) {
      expect(AnalysisController.isPlansQuery(q), isFalse, reason: q);
    }
  });

  test('«какие здесь планы?» gives plans А, Б, В; a plan opens with its arrows', () async {
    final (c, transport) = await _controller();
    c.loadFen(breyer);
    await c.search('какие здесь планы?');
    expect(c.searchError, isNull);
    final r = c.plansResult!;
    expect(r.plans.map((p) => p.letter), ['А', 'Б', 'В']);
    expect(r.plans.first.title, 'Манёвр конём b1–d2–f1–g3');
    expect(c.outcome, isNull, reason: 'no idea search ran');
    expect(c.reading, 'сравнить планы белых');
    expect(c.searchSteps, AnalysisController.planSteps);
    expect(transport.sent, contains('setoption name MultiPV value 4'));

    c.openPlan(1);
    expect(c.previewPlan, same(r.plans[1]));
    expect(c.previewPlanArrows, r.plans[1].arrows);
    expect(c.previewPlanArrows.first, 'a2a4');
    expect(c.previewKeySquares, r.plans[1].keySquares);
    c.previewStep(1);
    expect(c.previewPlanArrows, isEmpty, reason: 'once stepping, the next move is shown instead');

    c.closeResults();
    expect(c.plansResult, isNull);
    c.dispose();
  });

  test('risk request selects a route and can be overridden on the board', () async {
    final (c, _) = await _controller();
    c.loadFen(breyer);
    await c.search('агрессивный план');
    expect(c.selectedRoute(0).style.name, 'high');
    c.selectPlanRisk(0, c.plansResult!.plans.first.routes.first.style);
    expect(c.selectedRoute(0).style.name, 'low');
    c.openPlan(0);
    expect(c.previewPlanArrows, c.selectedRoute(0).arrows);
    c.dispose();
  });

  test('moving on drops the plans', () async {
    final (c, _) = await _controller();
    c.loadFen(breyer);
    await c.comparePlans();
    expect(c.plansResult, isNotNull);
    c.loadFen(evansFen);
    expect(c.plansResult, isNull);
    c.dispose();
  });
}
