import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/app.dart';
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
import 'package:chess_lens/ui/screens/settings_screen.dart';
import 'package:chess_lens/ui/widgets/preview_bar.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/fake_llm_provider.dart';
import '../matching/matching_fixtures.dart';

List<String> _engineLines(String fen) => [
      'info depth 12 multipv 1 score cp 25 pv e1g1 g8f6 d2d3 d7d6',
      'info depth 12 multipv 2 score cp 5 pv b2b4 c5b4 c2c3 b4a5 d2d4',
      'info depth 12 multipv 3 score cp -80 pv c4f7 e8f7 f3e5 c6e5 d1h5 g7g6 h5e5',
    ];

class _Harness {
  _Harness({required LlmProvider fakeLlm}) {
    settings = AppSettings(store: MemoryKvStore(), cores: 4);
    final keys = MemoryKeyStore('k');
    models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
    llm = LlmRegistry(
      settings: settings,
      keyStore: keys,
      models: models,
      geminiFactory: (_) => fakeLlm,
      localFactory: (_) => fakeLlm,
    );
    transport = FakeUciTransport(infoLinesFor: _engineLines);
    controller = AnalysisController(
      engine: StockfishService(transport),
      settings: settings,
      llm: llm,
      runner: inlineRunner,
    );
    app = ChessLensApp(settings: settings, keyStore: keys, models: models, llm: llm, controller: controller);
  }

  late final AppSettings settings;
  late final ModelManager models;
  late final LlmRegistry llm;
  late final FakeUciTransport transport;
  late final AnalysisController controller;
  late final Widget app;
}

Future<void> pumpUntil(WidgetTester tester, bool Function() cond, {int maxFrames = 200}) async {
  for (var i = 0; i < maxFrames && !cond(); i++) {
    await tester.pump(const Duration(milliseconds: 50));
  }
  expect(cond(), isTrue, reason: 'condition not reached');
}

void main() {
  testWidgets('query → engine → features → LLM → ranked cards → preview → apply', (tester) async {
    tester.view.physicalSize = const Size(1080, 2340);
    tester.view.devicePixelRatio = 2.6;
    addTearDown(tester.view.reset);

    final fake = FakeLlmProvider(
      jsonResponse: jsonEncode({
        'matches': [
          {
            'line_id': 2,
            'relevance_score': 94,
            'title': 'Гамбит Эванса: жертва пешки',
            'explanation': 'После 4. b4 Bxb4 5. c3 белые выигрывают темпы для центра.',
          },
          {'line_id': 3, 'relevance_score': 60, 'title': 'Bxf7+ с шахами', 'explanation': 'Bxf7+ и Qh5+.'},
        ],
      }),
    );
    final h = _Harness(fakeLlm: fake);
    await h.settings.setLlmMode(LlmMode.gemini);
    await tester.pumpWidget(h.app);
    await tester.pump();

    expect(find.text('ChessLens'), findsOneWidget);
    expect(h.controller.loadFen(evansFen), isNull);
    await tester.pump();

    await tester.enterText(find.byKey(const Key('query-field')), 'жертва пешки за инициативу');
    await tester.tap(find.byKey(const Key('search-button')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await tester.pump();

    expect(find.byKey(const Key('match-2')), findsOneWidget);
    expect(find.text('Гамбит Эванса: жертва пешки'), findsOneWidget);
    expect(find.textContaining('Понял запрос как'), findsOneWidget);
    expect(find.text('жертва пешки'), findsWidgets); // intent chip
    expect(h.transport.sent, contains('setoption name MultiPV value 10'));
    expect(fake.lastUser, contains('"line_id":2'));
    // Qh5+ is in line 3 SAN (as Qh5+), so the explanation is verified
    expect(h.controller.outcome!.matches.every((m) => m.unverifiedMoves.isEmpty), isTrue);

    // Preview the gambit line on the board
    await tester.tap(find.text('Гамбит Эванса: жертва пешки'));
    await tester.pump();
    expect(find.byType(PreviewBar), findsOneWidget);
    expect(h.controller.previewLineId, 2);
    await tester.tap(find.byTooltip('Ход вперёд'));
    await tester.pump();
    expect(h.controller.previewPly, 1);
    expect(h.controller.boardFen, isNot(evansFen));

    // Insert it into the game
    await tester.tap(find.text('В партию'));
    await tester.pump();
    expect(h.controller.plies.single.san, 'b4');
    expect(h.controller.previewLine, isNull);
    expect(h.controller.outcome, isNull, reason: 'results are cleared for the new position');

    // Settings screen renders
    await tester.tap(find.byTooltip('Настройки'));
    await tester.pumpAndSettle();
    expect(find.byType(SettingsScreen), findsOneWidget);
    expect(find.text('Gemini'), findsOneWidget);
    await tester.tap(find.text('Qwen'));
    await tester.pumpAndSettle();
    expect(find.text('Qwen2.5-1.5B-Instruct'), findsOneWidget);
    expect(find.text('Qwen2.5-3B-Instruct'), findsOneWidget);
    expect(h.settings.llmMode, LlmMode.localQwen);
  });

  testWidgets('LLM failure shows deterministic fallback banner', (tester) async {
    tester.view.physicalSize = const Size(1080, 2340);
    tester.view.devicePixelRatio = 2.6;
    addTearDown(tester.view.reset);

    final fake = FakeLlmProvider(error: const LlmException(LlmErrorKind.noModel, 'Модель не скачана'));
    final h = _Harness(fakeLlm: fake);
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await tester.pump();

    await tester.enterText(find.byKey(const Key('query-field')), 'атака на короля с шахами');
    await tester.tap(find.byKey(const Key('search-button')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await tester.pump();

    expect(find.textContaining('LLM недоступна (Модель не скачана)'), findsOneWidget);
    expect(h.controller.outcome!.matches.first.lineId, 3);
    expect(find.byKey(const Key('match-3')), findsOneWidget);
  });

  testWidgets('engine tab lists validated lines in SAN', (tester) async {
    tester.view.physicalSize = const Size(1080, 2340);
    tester.view.devicePixelRatio = 2.6;
    addTearDown(tester.view.reset);

    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await tester.tap(find.text('Движок'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('analyse-button')));
    await pumpUntil(tester, () => !h.controller.analysing && h.controller.engineLines.isNotEmpty);
    await tester.pump();

    expect(find.text('4. O-O Nf6 5. d3 d6'), findsOneWidget);
    expect(find.text('4. b4 Bxb4 5. c3 Ba5 6. d4'), findsOneWidget);
    expect(find.text('+0.25'), findsOneWidget);
  });

  for (final (name, size, dpr) in [
    ('small phone', const Size(720, 1480), 2.0),
    ('tablet landscape', const Size(2560, 1600), 2.0),
  ]) {
    testWidgets('layout has no overflow on $name (board, sheets, settings)', (tester) async {
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = dpr;
      addTearDown(tester.view.reset);

      final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
      await tester.pumpWidget(h.app);
      await tester.pump();

      await tester.tap(find.byTooltip('Позиция: FEN / PGN'));
      await tester.pumpAndSettle();
      await tester.enterText(find.byKey(const Key('fen-field')), '1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. b4');
      await tester.tap(find.byKey(const Key('load-position')));
      await tester.pumpAndSettle();
      expect(h.controller.plies.length, 7);
      expect(h.controller.plies.last.san, 'b4');

      await tester.tap(find.byTooltip('Настройки'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Gemini'));
      await tester.pumpAndSettle();
      await h.settings.setPreset(EnginePreset.custom);
      await tester.pumpAndSettle();
      await tester.drag(find.byType(Scrollable).first, const Offset(0, -3000));
      await tester.pumpAndSettle();
      expect(find.text('Свои параметры'), findsOneWidget);
    });
  }
}
