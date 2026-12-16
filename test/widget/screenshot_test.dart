@Tags(['screenshot'])
library;

import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:chess_lens/app.dart';
import 'package:chess_lens/ui/widgets/chess_text.dart';
import 'package:chess_lens/core/review/training.dart';
import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/plans/compass.dart';
import 'package:chess_lens/core/plans/strategy_goal.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:chess_lens/core/plans/strategy_lab.dart';
import 'package:chess_lens/core/plans/strategy_review.dart';
import 'package:chess_lens/core/engine/engine_models.dart' show EngineConfig,EngineLine,EngineScore;
import '../e2e/process_uci_transport.dart';
import '../plans/plan_fixtures.dart' show breyer;
import 'package:chess_lens/ui/screens/strategy_desk.dart';
import 'package:chess_lens/core/agent/chess_agent.dart';
import 'package:chess_lens/core/chess/openings.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/masters/lichess_masters.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/lc0_weights.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/maia_manager.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:material_ui/material_ui.dart';

import '../agent/fake_tool_llm.dart';
import '../engine/fake_uci_transport.dart';
import '../matching/fake_llm_provider.dart';
import '../matching/matching_fixtures.dart';
import '../novelty/novelty_fixtures.dart';

/// Renders the screens with the app fonts into SCREENSHOT_DIR, to compare
/// with the mockups. Run: SCREENSHOT_DIR=/tmp/shots flutter test --tags screenshot
/// With MAIA_DIR (a folder with maia-1500.pb.gz) the people's moves come
/// from the real Maia network, computed in the test.
const _twoKnights =
    '1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng5 d5 5. exd5 Nxd5?! '
    '(5... Na5 6. Bb5+ c6 7. dxc6 bxc6 {старая линия, у чёрных компенсация}) '
    '{Конь на d5 держится только на темпе} 6. d4 exd4 7. O-O Be7 8. Nxf7 Kxf7 9. Qf3+ Ke6 '
    '10. Nc3 dxc3 11. Re1+ Ne5 12. Bf4 Bf6 *';

/// After 5... Nxd5: the lines of the mockup.
const _afterNxd5 = 'r1bqkb1r/ppp2ppp/2n5/3np1N1/2B5/8/PPPP1PPP/RNBQK2R w KQkq - 0 6';

/// Engine `go`s so far, and after how many the fake engine starts
/// "thinking" without end (to catch the progress of a search).
var _goes = 0;
var _holdAfter = -1;
late FakeUciTransport _transport;

// Script legal branching replies for the desktop interaction screenshots.
List<String> _desktopLines(String fen) {
  final pos=Chess.fromSetup(Setup.parseFen(_afterNxd5)).play(Move.parse('d2d4')!);
  String board(String f)=>f.split(' ').first;
  if(board(fen)==board(pos.fen)) return const [
    'info depth 15 multipv 1 score cp -71 pv e5d4 e1g1 f8e7 g5f7 e8f7 d1h5 g7g6',
    'info depth 15 multipv 2 score cp -84 pv f8e7 e1g1 e5d4',
    'info depth 15 multipv 3 score cp -110 pv c6d4 e1g1 f8d6',
  ];
  const answers={
    'e5d4':'e1g1 f8e7 g5f7 e8f7 d1h5 g7g6',
    'f8e7':'e1g1 e5d4',
    'c6d4':'e1g1 f8d6',
  };
  for(final entry in answers.entries) {
    if(board(fen)==board(pos.play(Move.parse(entry.key)!).fen)) {
      return ['info depth 15 multipv 1 score cp 71 pv ${entry.value}'];
    }
  }
  return _lines(fen);
}

List<String> _lines(String fen) {
  _goes++;
  if (_holdAfter > 0 && _goes >= _holdAfter) _transport.holdSearch = true;
  if (fen.startsWith(_afterNxd5.substring(0, 40))) {
    return const [
      'info depth 24 multipv 1 score cp 71 wdl 480 310 210 pv d2d4 e5d4 e1g1 f8e7 g5f7 e8f7 d1h5 g7g6',
      'info depth 24 multipv 2 score cp 31 wdl 420 330 250 pv g5f7 e8f7 d1f3 f7e6 b1c3 c6b4',
      'info depth 24 multipv 3 score cp -12 wdl 300 380 320 pv d2d3 h7h6 g5f3 c8g4',
    ];
  }
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final moves = [
    for (final e in pos.legalMoves.entries)
      for (final to in e.value.squares) NormalMove(from: e.key, to: to).uci,
  ]..sort();
  // White's evaluation drifts a little from move to move; the engine
  // speaks for the side to move.
  final white = pos.turn == Side.white;
  final base = 12 + (pos.fullmoves * 17) % 45;
  const drop = [0, 8, 22, 47, 92];
  const wdl = ['wdl 180 780 40', 'wdl 150 790 60', 'wdl 110 800 90', 'wdl 60 790 150', 'wdl 30 700 270'];
  return [
    for (var i = 0; i < moves.length && i < 3; i++)
      'info depth 22 multipv ${i + 1} score cp ${(white ? base : -base) - drop[i]} ${wdl[i]} '
          'pv ${moves[i]} ${moves[(i + 3) % moves.length]}',
  ];
}

Future<void> _loadFonts() async {
  final flutterRoot = Platform.environment['FLUTTER_ROOT'] ?? '/opt/flutter-sdk/flutter';
  final material = '$flutterRoot/bin/cache/artifacts/material_fonts';
  Future<void> load(String family, List<String> files) async {
    final loader = FontLoader(family);
    for (final f in files) {
      final bytes = File(f).readAsBytesSync();
      loader.addFont(Future.value(ByteData.sublistView(bytes)));
    }
    await loader.load();
  }

  List<String> fonts(String prefix) => [
    for (final f in Directory('assets/fonts').listSync().whereType<File>())
      if (f.path.split('/').last.startsWith(prefix) && f.path.endsWith('.ttf')) f.path,
  ];
  await load('Manrope', fonts('Manrope-'));
  await load('Unbounded', fonts('Unbounded-'));
  await load('Roboto', ['$material/Roboto-Regular.ttf', '$material/Roboto-Bold.ttf']);
  await load('MaterialIcons', ['$material/MaterialIcons-Regular.otf']);
}

/// Maia evaluated on the test's own thread (the fake clock cannot wait for
/// an isolate).
class _InlineMaia implements HumanMovePredictor {
  _InlineMaia(this.level, String path) : net = Lc0Network(Lc0Weights.parse(File(path).readAsBytesSync()));
  @override
  final MaiaLevel level;
  final Lc0Network net;

  @override
  Future<HumanMoves> predict(List<String> fens) async {
    final history = [for (final f in fens) Chess.fromSetup(Setup.parseFen(f))];
    return HumanMoves.fromPrediction(level, fens.last, net.evaluate(history));
  }

  @override
  Future<void> dispose() async {}
}

/// The real Maia 1500 from MAIA_DIR, or null.
MaiaManager? _maia(AppSettings settings) {
  final dir = Platform.environment['MAIA_DIR'];
  if (dir == null) return null;
  final home = Directory.systemTemp.createTempSync('maia-shots');
  Directory('${home.path}/maia').createSync();
  Link('${home.path}/maia/${MaiaLevel.r1500.fileName}').createSync('$dir/${MaiaLevel.r1500.fileName}');
  return MaiaManager(
    store: MaiaStore(directory: () async => home),
    settings: settings,
    spawn: (level, path) async => _InlineMaia(level, path),
  );
}

/// Scripted people for the novelty screen (see novelty_fixtures).
class _NoveltyPeople extends ChangeNotifier implements HumanMoveSource {
  @override
  bool get enabled => true;
  @override
  MaiaLevel get level => MaiaLevel.r1500;
  @override
  Future<HumanMoves?> predict(List<String> fens) => noveltyHuman(fens);
}

Future<void> _capture(WidgetTester tester, GlobalKey boundary, String? out, String name) async {
  if (out == null) return;
  await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 400)));
  await tester.pump(const Duration(milliseconds: 50));
  final ro = boundary.currentContext!.findRenderObject()! as RenderRepaintBoundary;
  await tester.runAsync(() async {
    final img = await ro.toImage(pixelRatio: 1);
    final png = await img.toByteData(format: ui.ImageByteFormat.png);
    Directory(out).createSync(recursive: true);
    File('$out/$name.png').writeAsBytesSync(png!.buffer.asUint8List());
  });
}

void main() {
  final out = Platform.environment['SCREENSHOT_DIR'];

  /// The novelty hunt, by the lamp or, with [gemini], by a free question
  /// the model routes and answers.
  Future<void> noveltyScreen(WidgetTester tester, {FakeToolLlm? gemini, FakeToolLlm? writer}) async {
    await tester.runAsync(_loadFonts);
    final view = tester.view;
    view.physicalSize = const Size(412 * 2, 915 * 2);
    view.devicePixelRatio = 2;
    addTearDown(view.reset);

    final settings = AppSettings(store: MemoryKvStore(), cores: 4);
    await settings.setLlmMode(gemini == null ? LlmMode.off : LlmMode.gemini);
    final keys = MemoryKeyStore('k');
    final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
    final llm = LlmRegistry(
      settings: settings,
      keyStore: keys,
      models: models,
      geminiFactory: (_) => gemini!,
      reasoningFactory: (_) => writer!,
    );
    final controller = AnalysisController(
      human: _NoveltyPeople(),
      engine: StockfishService(FakeUciTransport(infoLinesFor: noveltyLines)),
      settings: settings,
      llm: llm,
      runner: inlineRunner,
      openings: OpeningBook.parse(File('assets/openings.tsv').readAsStringSync()),
      masters: LichessMastersClient(
        token: () async => 'token',
        client: MockClient(
          (r) async => r.url.path == '/masters'
              ? http.Response(jsonEncode(noveltyMastersJson), 200)
              : http.Response(
                  jsonEncode({
                    'white': 41000,
                    'draws': 6000,
                    'black': 37000,
                    'moves': [
                      {'uci': 'b1c3', 'san': 'Nc3', 'white': 1900, 'draws': 300, 'black': 1700},
                    ],
                  }),
                  200,
                ),
        ),
      ),
    );
    final boundary = GlobalKey();
    await tester.pumpWidget(
      RepaintBoundary(
        key: boundary,
        child: ChessLensApp(quickStart: false, settings: settings, keyStore: keys, models: models, llm: llm, controller: controller),
      ),
    );
    expect(controller.loadPgn('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 *'), isNull);
    controller.goTo(controller.tree.mainline().last);
    Future<void> frames(int n) async {
      for (var i = 0; i < n; i++) {
        await tester.pump(const Duration(milliseconds: 50));
      }
    }

    await frames(40);
    expect(controller.fen, evansFen);
    if (gemini == null) {
      await tester.tap(find.byKey(const Key('hunt-novelty')));
    } else {
      await tester.tap(find.byKey(const Key('open-search')));
      await frames(12);
      await tester.enterText(find.byKey(const Key('query-field')), 'чем удивить соперника?');
      await tester.tap(find.byKey(const Key('search-button')));
    }
    await tester.runAsync(() async {
      while (controller.searching || controller.answering) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
    });
    await frames(20);
    if (gemini != null) {
      expect(controller.agentRoute!.tool, AgentTool.huntNovelty);
      expect(controller.agentAnswer!.text, isNotNull, reason: '${controller.agentAnswer!.issues}');
      await _capture(tester, boundary, out, 'agent');
      controller.dispose();
      return;
    }
    expect(controller.noveltyResult!.novelties.first.label, '4. Nc3');
    await _capture(tester, boundary, out, 'novelty');
    await tester.ensureVisible(find.byKey(const Key('novelty-trap-0')));
    await frames(8);
    await _capture(tester, boundary, out, 'novelty_trap');
    await tester.ensureVisible(find.byKey(const Key('novelty-show-0')));
    await frames(4);
    await tester.tap(find.byKey(const Key('novelty-show-0')));
    await frames(16);
    await _capture(tester, boundary, out, 'novelty_board');
    expect(tester.takeException(), isNull);
    controller.dispose();
  }

  testWidgets('novelty screen', noveltyScreen);

  testWidgets('agent: a free question, the model routes to the novelty hunt and answers', (tester) async {
    await noveltyScreen(
      tester,
      gemini: FakeToolLlm(calls: [const LlmToolCall('hunt_novelty', {})]),
      writer: FakeToolLlm(
        texts: [
          'Попробуйте 4. Nc3: мастера его ни разу не играли, а Stockfish держит равенство (+0,18). '
              'Если соперник ~1500 ответит 4... Nd4?, то после 5. Nxe5! у белых перевес 1,2.',
        ],
      ),
    );
  });

  Future<void> screens(WidgetTester tester, {bool desktop = false}) async {
    await tester.runAsync(_loadFonts);
    final view = tester.view;
    view.physicalSize = desktop ? const Size(1440,860) : const Size(412 * 2, 915 * 2);
    view.devicePixelRatio = desktop ? 1 : 2;
    addTearDown(view.reset);

    final settings = AppSettings(store: MemoryKvStore(), cores: 4);
    await settings.setLlmMode(LlmMode.off);
    final keys = MemoryKeyStore('k');
    final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
    final llm = LlmRegistry(
      settings: settings,
      keyStore: keys,
      models: models,
      geminiFactory: (_) => FakeLlmProvider(jsonResponse: '{"matches":[]}'),
      localFactory: (_) => FakeLlmProvider(jsonResponse: '{"matches":[]}'),
    );
    final maia = _maia(settings);
    final controller = AnalysisController(
      session: MemoryKvStore(),
      human: maia,
      engine: StockfishService(
        _transport = FakeUciTransport(
          infoLinesFor: desktop ? _desktopLines : _lines,
          // 6. Bb5? Qxg5: the knight on g5 falls (Stockfish, depth 18).
          searchLinesFor: (fen, moves) => fen.startsWith(_afterNxd5.substring(0, 40)) && moves.first == 'c4b5'
              ? const [
                  'info depth 22 multipv 1 score cp -510 wdl 5 40 955 '
                      'pv c4b5 d8g5 e1g1 g5g4 b1c3 d5c3 d2c3 g4d1 f1d1 c8e6',
                ]
              : null,
        ),
      ),
      settings: settings,
      llm: llm,
      runner: inlineRunner,
      openings: OpeningBook.parse(File('assets/openings.tsv').readAsStringSync()),
    );
    final boundary = GlobalKey();
    await tester.pumpWidget(
      RepaintBoundary(
        key: boundary,
        child: ChessLensApp(
          settings: settings,
          keyStore: keys,
          models: models,
          llm: llm,
          controller: controller,
          maia: maia,
        ),
      ),
    );
    await tester.pumpAndSettle();
    final initialDir = Platform.environment['NAVIGATION_DIR'];
    if (initialDir != null) {
      final name = desktop ? 'ChessLens-Start' : 'ChessLens-Mobile';
      await _capture(tester, boundary, initialDir, name);
      await tester.tap(find.byKey(const Key('quick-reveal')));
      await tester.pumpAndSettle();
      await _capture(tester, boundary, initialDir, '$name-Answer');
    }
    await tester.tap(find.byKey(const Key('quick-full')));
    await tester.pumpAndSettle();
    expect(controller.loadPgn(_twoKnights), isNull);
    controller.goTo(controller.tree.mainline()[9]);
    Future<void> frames(int n, [int ms = 50]) async {
      for (var i = 0; i < n; i++) {
        await tester.pump(Duration(milliseconds: ms));
      }
    }

    await frames(40);
    expect(controller.current.san, 'Nxd5');

    Future<void> shot(String name) async {
      if (out == null) return;
      // Piece images decode off the fake clock.
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 400)));
      await tester.pump(const Duration(milliseconds: 50));
      final ro = boundary.currentContext!.findRenderObject()! as RenderRepaintBoundary;
      await tester.runAsync(() async {
        final img = await ro.toImage(pixelRatio: 1);
        final png = await img.toByteData(format: ui.ImageByteFormat.png);
        Directory(out).createSync(recursive: true);
        File('$out/$name.png').writeAsBytesSync(png!.buffer.asUint8List());
      });
    }

    final navDir = Platform.environment['NAVIGATION_DIR'];
    if (desktop) {
      expect(find.byKey(const Key('resize-tools')),findsOneWidget);
      await _capture(tester,boundary,navDir,'desktop');
      if(navDir!=null) {
        final field=find.byKey(const Key('unified-query'));
        await tester.enterText(field,'Кто контролирует d5?');
        await tester.tap(find.byKey(const Key('unified-submit')));
        await frames(12);
        await _capture(tester,boundary,navDir,'square');
        await tester.sendKeyEvent(LogicalKeyboardKey.escape);
        await frames(12);
        await tester.enterText(field,'');
      }
      await tester.tap(find.byKey(const Key('commands')));
      await frames(10);
      await _capture(tester,boundary,navDir,'commands');
      await tester.sendKeyEvent(LogicalKeyboardKey.escape);
      await frames(12);
      if(navDir!=null) {
        final book=TrainingBook(controller.session!);
        for(final opening in ['1. f3 e5 2. g4 Qh4# *','1. g4 e5 2. f3 Qh4# *']) {
          final tree=GameTree.fromPgn(opening);
          final moves=tree.mainline();
          final pos=moves[1].fen;
          final uci=opening.startsWith('1. f3')?'e2e4':'d2d3';
          final task=Lesson(fen:pos,played:moves[2].san,theme:'Защита от мата',
            reason:'Проверьте диагональ h4–e1.',answers:[LineValidator.validate(startFen:pos,
            line:EngineLine(multipv:1,depth:12,score:const EngineScore.cp(0),pvUci:[uci]))],reply:'2... Qh4#',drop:45);
          await book.add([task],game:CoachGame(tree.rootFen,moves.map((n)=>n.uci).toList(),true,
            'Учебная партия · ${moves.first.san}',null,{2:task.theme}));
        }
        await tester.tap(find.byKey(const Key('desk-coach')));
        await frames(12);
        expect(find.byKey(const Key('coach-today')),findsOneWidget);
        await _capture(tester,boundary,navDir,'coach');
        await tester.tap(find.byKey(const Key('desk-plans')));
        await frames(12);
      }
      final goal=StrategyGoal.parse('');
      final options=<StrategyOption>[];
      for(final l in controller.engineLines.where((l)=>!l.truncated && !l.isEmpty)) {
        final cost=Compass.loss(controller.engineLines.first.score,l.score,true);
        final plan=PlanComparer.plans(l.startFen,[l],[Compass.extractor.extract(l)],initialLoss:cost).first;
        options.add(StrategyOption(plan,cost,[],PathResult(l,goal.evaluate(l,cost:cost),null,cost)));
      }
      expect(options.length,greaterThanOrEqualTo(2));
      var plans=CompassResult(goal,options,options.length,'');
      final binary=Platform.environment['DESK_STOCKFISH'];
      if(binary!=null) {
        expect(controller.loadFen(breyer),isNull);
        await frames(12);
        ScaffoldMessenger.of(tester.element(find.byKey(const Key('open-strategies')))).clearSnackBars();
        await frames(20);
        final actual=await tester.runAsync(() async {
          final sf=StockfishService(ProcessUciTransport(binary));
          try {
            final engine=Compass(StrategyLab(cancel:CancelToken(),
                config:const EngineConfig(threads:1,hashMb:32,depth:12,multiPv:5),
                analyse:(f,cfg,{cancel,onProgress})=>sf.analyse(f,cfg,onProgress:onProgress,cancel:cancel),
                extract:(ls,score) async=>Compass.extractor.extractAll(ls)),(_){});
            final data=await engine.run(controller.fen,goal);
            final study=PlanStudy.of(data);
            for(final choice in study.choices.take(2)){
              final review=StrategyReview(engine,choice,goal);
              study.checks[choice]=await review.test();
              if(choice==study.choices.first) study.orders[choice]=await review.order();
            }
            return data;
          } finally {
            await sf.dispose();
          }
        });
        expect(actual,isNotNull);
        plans=actual!;
        expect(plans.options.length,greaterThanOrEqualTo(2));
      }
      StrategyDesk.open(tester.element(find.byKey(const Key('open-strategies'))),controller,result:plans);
      await frames(12);
      await _capture(tester,boundary,navDir,'strategies');
      if(binary!=null) {
        await tester.tap(find.byKey(const Key('review-replies')));
        await frames(10);
        expect(find.byKey(const Key('response-0')),findsOneWidget);
        await _capture(tester,boundary,navDir,'durability');
        await tester.tap(find.byKey(const Key('review-order')));
        await frames(10);
        await _capture(tester,boundary,navDir,'order');
      }
      await tester.tap(find.byKey(const Key('review-compare')));
      await frames(10);
      await _capture(tester,boundary,navDir,'duel');
      await tester.tap(find.byKey(const Key('review-close')));
      await frames(12);
      if(binary!=null) {
        expect(controller.loadPgn(_twoKnights),isNull);
        controller.goTo(controller.tree.mainline()[9]);
        await frames(40);
      }
      await tester.tap(find.byKey(const Key('open-position')));
      await frames(12);
      expect(find.byKey(const Key('lens-best')),findsOneWidget);
      await tester.tap(find.byKey(const Key('lens-step-1')));
      await frames(4);
      await _capture(tester,boundary,navDir,'position');
      for(final name in ['pieces','target','trades']) {
        await tester.tap(find.byKey(Key('lens-$name')));
        await frames(8);
        await _capture(tester,boundary,navDir,name);
      }
      await tester.tap(find.byKey(const Key('lens-close')));
      await frames(10);
      await tester.tap(find.byKey(const Key('open-two-boards')));
      await frames(12);
      expect(find.byKey(const Key('after-board')),findsOneWidget);
      await tester.tap(find.text('Что изменилось?'));
      await frames(15);
      final response=tester.widget<ChessText>(find.byKey(const Key('study-answer-0')));
      expect(response.text,contains('Материал'));
      await _capture(tester,boundary,navDir,'boards');
      await tester.tap(find.byKey(const Key('journal')));
      await frames(12);
      await _capture(tester,boundary,navDir,'journal');
      await tester.sendKeyEvent(LogicalKeyboardKey.escape);
      await frames(12);
      await tester.tap(find.byKey(const Key('room-changes')));
      await frames(8);
      await _capture(tester,boundary,navDir,'changes');
      await tester.tap(find.byKey(const Key('room-opponent')));
      await frames(30);
      expect(find.byKey(const Key('explore-reply-0')),findsOneWidget);
      await _capture(tester,boundary,navDir,'threats');
      await tester.tap(find.byKey(const Key('study-close')));
      await frames(12);
      await tester.enterText(find.byKey(const Key('unified-query')),
          'Хочу зажать соперника за три хода, без риска, желательно без размена ферзей, иначе перейти в эндшпиль');
      await frames(5);
      await _capture(tester,boundary,navDir,'reading');
      await tester.tap(find.byKey(const Key('desk-book')));
      await frames(6);
      await tester.tap(find.byKey(const Key('book-exact')));
      await tester.runAsync(() => Future<void>.delayed(const Duration(seconds:2)));
      await frames(8);
      await _capture(tester,boundary,navDir,'games');
      await tester.tap(find.byKey(const Key('desk-search')));
      await frames(8);
      await _capture(tester,boundary,navDir,'workspace-search');
      expect(tester.takeException(),isNull);
      controller.dispose();
      return;
    }
    if (navDir != null) {
      await _capture(tester, boundary, navDir, 'board');
      for (final (button, page) in [('open-tools', 'tools'), ('open-compass', 'plans')]) {
        await tester.tap(find.byKey(Key(button)));
        await frames(12);
        await _capture(tester, boundary, navDir, page);
        await tester.binding.handlePopRoute();
        await frames(12);
      }
    }
    await shot('main');
    if (maia != null) {
      await tester.ensureVisible(find.byKey(const Key('human-moves')));
      await frames(8);
      await shot('main_human');
    }
    expect(find.byKey(const Key('chances')), findsOneWidget);
    expect(find.textContaining('Защита двух коней', findRichText: true), findsOneWidget);
    expect(find.byKey(const Key('open-search')), findsOneWidget);
    expect(tester.takeException(), isNull);

    // The search screen: scope, field, examples.
    await tester.tap(find.byKey(const Key('open-search')));
    await frames(12);
    await tester.tap(find.byKey(const Key('scope-game')));
    await frames(4);
    await shot('search');

    // A search through the whole game: progress, then the moments.
    await tester.enterText(find.byKey(const Key('query-field')), 'жертва коня за атаку на короля');
    // The background review has the positions already: the scan only
    // checks the moves that fit the query. Hold the first of those.
    _goes = 0;
    _holdAfter = 1;
    await tester.tap(find.byKey(const Key('search-button')));
    await tester.runAsync(() async {
      for (var i = 0; i < 500 && !_transport.holdSearch && controller.searching; i++) {
        await Future<void>.delayed(const Duration(milliseconds: 10));
      }
    });
    await frames(6);
    await shot('progress');
    expect(find.byKey(const Key('progress-cells')), findsOneWidget);
    _holdAfter = -1;
    _transport.holdSearch = false;
    _transport.send('stop');
    await tester.runAsync(() async {
      while (controller.searching) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
    });
    await frames(20);
    await shot('moments');
    expect(tester.takeException(), isNull);
    await tester.tap(find.byKey(const Key('close-search')));
    await frames(12);

    // A search in the position: lines that fit, a card opened on the board.
    await tester.tap(find.byKey(const Key('open-search')));
    await frames(12);
    await tester.tap(find.byKey(const Key('query-title')));
    await frames(4);
    await tester.tap(find.byKey(const Key('scope-engine')));
    await frames(4);
    await tester.enterText(find.byKey(const Key('query-field')), 'жертва фигуры');
    await tester.tap(find.byKey(const Key('search-button')));
    await tester.runAsync(() async {
      while (controller.searching) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
    });
    await frames(20);
    await shot('results');
    final first = controller.outcome!.matches.first.lineId;
    await tester.tap(find.byKey(Key('match-$first')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 160));
    await shot('flight');
    await frames(12);
    await shot('preview');
    expect(tester.takeException(), isNull);

    // «Почему нельзя Сb5?»: the refutation and why.
    await tester.tap(find.byKey(const Key('back-to-results')));
    await frames(12);
    await tester.tap(find.byKey(const Key('query-title')));
    await frames(4);
    await tester.enterText(find.byKey(const Key('query-field')), 'почему нельзя Сb5?');
    await tester.tap(find.byKey(const Key('search-button')));
    await tester.runAsync(() async {
      while (controller.searching) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
    });
    await frames(20);
    await shot('why_not');
    expect(find.byKey(const Key('why-not-card')), findsOneWidget);
    // ignore: avoid_print
    print(controller.whyNotResult!.toJson());
    await tester.tap(find.byKey(const Key('why-not-show')));
    await frames(16);
    await shot('why_not_board');
    if (controller.whyNotHuman case final h?) {
      // ignore: avoid_print
      print('maia: ${h.playedText} ${h.refutationText}');
      await tester.tap(find.byKey(const Key('back-to-results')));
      await frames(12);
      await tester.ensureVisible(find.byKey(const Key('why-not-human')));
      await frames(8);
      await shot('why_not_human');
    }
    expect(tester.takeException(), isNull);

    // «Какие здесь планы?»: the tree А/Б/В and the cards.
    if (find.byKey(const Key('back-to-results')).evaluate().isNotEmpty) {
      await tester.tap(find.byKey(const Key('back-to-results')));
      await frames(12);
    }
    await tester.tap(find.byKey(const Key('query-title')));
    await frames(4);
    await tester.enterText(find.byKey(const Key('query-field')), 'какие здесь планы?');
    await tester.tap(find.byKey(const Key('search-button')));
    await tester.runAsync(() async {
      while (controller.searching) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
    });
    await frames(20);
    await shot('plans');
    expect(find.byKey(const Key('plan-tree')), findsOneWidget);
    for (final p in controller.plansResult!.plans) {
      // ignore: avoid_print
      print('${p.letter}: ${p.title} | ${p.idea}');
    }
    await tester.drag(
      find.descendant(of: find.byKey(const Key('search-results')), matching: find.byType(Scrollable)).first,
      const Offset(0, -420),
    );
    await frames(12);
    await shot('plans_card');
    if (maia != null) {
      await tester.ensureVisible(find.byKey(const Key('plan-human-0')));
      await frames(8);
      await shot('plan_human');
    }
    // Back to the top, where the tree of plans is.
    await tester.drag(
      find.descendant(of: find.byKey(const Key('search-results')), matching: find.byType(Scrollable)).first,
      const Offset(0, 3000),
    );
    await frames(12);
    await tester.tap(find.byKey(const Key('plan-branch-0')));
    await frames(16);
    await shot('plan_board');
    expect(tester.takeException(), isNull);
    controller.dispose();
  }

  testWidgets('screens',(tester)=>screens(tester));
  testWidgets('Windows workspace',(tester)=>screens(tester,desktop:true),
      variant:TargetPlatformVariant.only(TargetPlatform.windows));
}
