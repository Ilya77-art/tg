import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/app.dart';
import 'package:chess_lens/core/review/training.dart';
import 'package:chess_lens/ui/screens/quick_start.dart';
import 'package:chess_lens/state/study_log.dart';
import 'package:chess_lens/ui/widgets/chess_text.dart';
import 'package:chess_lens/core/agent/chess_agent.dart';
import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/chess/openings.dart';
import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/masters/lichess_masters.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/maia_manager.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:chess_lens/ui/screens/search_screen.dart';
import 'package:chess_lens/ui/screens/settings_screen.dart';
import 'package:chess_lens/ui/widgets/board_view.dart';
import 'package:chessground/chessground.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter/services.dart' show LogicalKeyboardKey;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:material_ui/material_ui.dart';

import '../agent/fake_tool_llm.dart';
import '../engine/fake_uci_transport.dart';
import '../matching/fake_llm_provider.dart';
import '../matching/matching_fixtures.dart';
import '../novelty/novelty_fixtures.dart';

/// Evans lines for the Evans position; elsewhere the first two legal
/// moves, so every position gets an evaluation.
List<String> _engineLines(String fen) {
  if (fen == evansFen) {
    return const [
      'info depth 12 multipv 1 score cp 25 pv e1g1 g8f6 d2d3 d7d6',
      'info depth 12 multipv 2 score cp 5 pv b2b4 c5b4 c2c3 b4a5 d2d4',
      'info depth 12 multipv 3 score cp -80 pv c4f7 e8f7 f3e5 c6e5 d1h5 g7g6 h5e5',
    ];
  }
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final moves = [
    for (final e in pos.legalMoves.entries)
      for (final to in e.value.squares) NormalMove(from: e.key, to: to).uci,
  ]..sort();
  return [
    for (var i = 0; i < moves.length && i < 2; i++)
      'info depth 12 multipv ${i + 1} score cp ${10 - i * 20} pv ${moves[i]}',
  ];
}

class _Harness {
  _Harness({
    required LlmProvider fakeLlm,
    OpeningBook? openings,
    bool maia = false,
    List<String> Function(String fen) lines = _engineLines,
    HumanMoveSource? people,
    LichessMastersClient? masters,
    LlmProvider? writer,
    KvStore? session,
    bool quickStart = false,
  }) {
    settings = AppSettings(store: MemoryKvStore(), cores: 4);
    // Without a writer, no answer over the cards.
    if (writer == null) unawaited(settings.setReasoningModel(''));
    final keys = MemoryKeyStore('k');
    models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
    llm = LlmRegistry(
      settings: settings,
      keyStore: keys,
      models: models,
      geminiFactory: (_) => fakeLlm,
      localFactory: (_) => fakeLlm,
      reasoningFactory: (_) => writer ?? fakeLlm,
    );
    transport = FakeUciTransport(infoLinesFor: lines);
    human = maia
        ? MaiaManager(store: _FakeMaiaStore(), settings: settings, spawn: (level, _) async => _FakeMaia(level))
        : null;
    controller = AnalysisController(
      engine: StockfishService(transport),
      settings: settings,
      llm: llm,
      runner: inlineRunner,
      openings: openings,
      human: people ?? human,
      session: session,
      masters: masters,
    );
    app = ChessLensApp(
      quickStart: quickStart,
      settings: settings,
      keyStore: keys,
      models: models,
      llm: llm,
      controller: controller,
      maia: human,
    );
  }

  MaiaManager? human;

  late final AppSettings settings;
  late final ModelManager models;
  late final LlmRegistry llm;
  late final FakeUciTransport transport;
  late final AnalysisController controller;
  late final Widget app;
}

/// Scripted Maia: in the Evans position people castle; after 4. Bxf7+
/// they take the bishop.
class _FakeMaia implements HumanMovePredictor {
  _FakeMaia(this.level);
  @override
  final MaiaLevel level;

  @override
  Future<HumanMoves> predict(List<String> fens) async {
    final fen = fens.last;
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final scripted = <String, double>{'e1h1': 0.41, 'c2c3': 0.2, 'b2b4': 0.12, 'c4f7': 0.03, 'e8f7': 0.9};
    final legal = [
      for (final e in pos.legalMoves.entries)
        for (final to in e.value.squares) NormalMove(from: e.key, to: to).uci,
    ];
    final policy = [for (final m in legal) (m, scripted[m] ?? 0.001)]..sort((a, b) => b.$2.compareTo(a.$2));
    return HumanMoves.fromPrediction(
      level,
      fen,
      Lc0Prediction(policy: policy, wdl: null, q: 0, whiteToMove: pos.turn == Side.white),
    );
  }

  @override
  Future<void> dispose() async {}
}

/// Scripted people for the novelty hunt (see novelty_fixtures).
class _NoveltyPeople extends ChangeNotifier implements HumanMoveSource {
  @override
  bool get enabled => true;
  @override
  MaiaLevel get level => MaiaLevel.r1500;
  @override
  Future<HumanMoves?> predict(List<String> fens) => noveltyHuman(fens);
}

class _FakeMaiaStore implements MaiaStore {
  final installed = <MaiaLevel>{MaiaLevel.r1500};

  @override
  Future<Directory> Function() get directory =>
      () async => Directory.systemTemp;

  @override
  Future<String?> installedPath(MaiaLevel level) async => installed.contains(level) ? level.fileName : null;

  @override
  Future<void> delete(MaiaLevel level) async => installed.remove(level);

  @override
  Future<String> download(MaiaLevel level, {void Function(double)? onProgress, CancelToken? cancel}) async {
    installed.add(level);
    return level.fileName;
  }
}

Future<void> pumpUntil(WidgetTester tester, bool Function() cond, {int maxFrames = 200}) async {
  for (var i = 0; i < maxFrames && !cond(); i++) {
    await tester.pump(const Duration(milliseconds: 50));
  }
  expect(cond(), isTrue, reason: 'condition not reached');
}

/// Opens the search screen using the labelled board shortcut.
Future<void> openSearch(WidgetTester tester) async {
  await tester.tap(find.byKey(const Key('open-search')));
  await settle(tester);
}

Finder get resultsList =>
    find.descendant(of: find.byKey(const Key('search-results')), matching: find.byType(Scrollable)).first;

/// Lets sheets and the search bar finish animating (spinners never settle).
Future<void> settle(WidgetTester tester) async {
  for (var i = 0; i < 12; i++) {
    await tester.pump(const Duration(milliseconds: 50));
  }
}

void phone(WidgetTester tester) {
  tester.view.physicalSize = const Size(1080, 2340);
  tester.view.devicePixelRatio = 2.6;
  addTearDown(tester.view.reset);
}

Offset squareCenter(WidgetTester tester, String name) {
  final board = find.byType(Chessboard);
  final tl = tester.getTopLeft(board);
  final size = tester.getSize(board).width;
  final sq = Square.fromName(name);
  final s = size / 8;
  return tl + Offset((sq.file + 0.5) * s, (7 - sq.rank + 0.5) * s);
}

const _llmAnswer = {
  'matches': [
    {
      'line_id': 2,
      'relevance_score': 94,
      'title': 'Гамбит Эванса: жертва пешки',
      'explanation': 'После 4. b4 Bxb4 5. c3 белые выигрывают темпы для центра.',
    },
    {'line_id': 3, 'relevance_score': 60, 'title': 'Bxf7+ с шахами', 'explanation': 'Bxf7+ и Qh5+.'},
  ],
};

void main() {
  testWidgets('Windows shortcuts compare strategy boards and inspect order without mutating the game',(tester) async {
    tester.view.physicalSize=const Size(1440,860);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.reset);
    final h=_Harness(fakeLlm:FakeLlmProvider(jsonResponse:'{"matches":[]}'),session:MemoryKvStore());
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    final f=h.controller.fen;
    Future<void> tap(String id) async {
      final item=find.byKey(Key(id));
      await tester.ensureVisible(item);
      await settle(tester);
      await tester.tap(item);
      await settle(tester);
    }
    await tap('open-strategies');
    await pumpUntil(tester,()=>find.byKey(const Key('strategy-0')).evaluate().isNotEmpty);
    await tap('review-order');
    expect(find.text('Какие ходы нельзя откладывать'),findsOneWidget);
    await tap('review-compare');
    expect(find.byKey(const Key('plan-board-b')),findsOneWidget);
    await tap('pick-b-0');
    await tap('review-plans');
    expect(find.byKey(const Key('plan-board-b')),findsNothing);
    for(final size in [const Size(1024,610),const Size(360,740),const Size(720,360),const Size(320,600)]){
      tester.view.physicalSize=size;
      await settle(tester);
      await tap('review-compare');
      expect(find.byKey(const Key('plan-board-b')),findsOneWidget);
      expect(tester.takeException(),isNull,reason:'Compare at $size');
      await tap('review-plans');
      expect(find.byKey(const Key('plan-board-a')),findsOneWidget);
      expect(tester.takeException(),isNull,reason:'Single board at $size');
    }
    tester.view.physicalSize=const Size(1440,860);
    await settle(tester);
    await tap('review-close');
    expect(h.controller.fen,f);
    expect(h.controller.previewLine,isNull);
  }, variant:TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('Windows shortcuts inspect the position and compare a route without writing moves',(tester) async {
    tester.view.physicalSize=const Size(1440,860);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.reset);
    final h=_Harness(fakeLlm:FakeLlmProvider(jsonResponse:'{"matches":[]}'),session:MemoryKvStore(),
      lines:(f)=>f==Chess.initial.fen ? [
        'info depth 15 multipv 1 score cp 20 pv g1f3 d7d5 d2d4',
        'info depth 15 multipv 2 score cp 15 pv d2d4 d7d5',
        'info depth 15 multipv 3 score cp 10 pv b1c3 d7d5',
      ] : [
        'info depth 15 multipv 1 score cp -20 pv d7d5 d2d4',
        'info depth 15 multipv 2 score cp -25 pv c7c5 c2c4',
      ]);
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    final f=h.controller.fen;
    Future<void> tap(String id) async {
      final item=find.byKey(Key(id));
      await tester.ensureVisible(item);
      await settle(tester);
      await tester.tap(item);
      await settle(tester);
    }
    await tap('open-position');
    await pumpUntil(tester,()=>find.byKey(const Key('lens-best')).evaluate().isNotEmpty);
    await tap('lens-step-1');
    await tap('lens-pieces');
    await tap('piece-g1');
    await tap('lens-route');
    await tap('lens-target');
    expect(find.textContaining('Совпадений'),findsOneWidget);
    await tap('lens-compare');
    expect(find.byKey(const Key('after-board')),findsOneWidget);
    await tap('study-close');
    for(final size in [const Size(1024,610),const Size(360,740),const Size(720,360),const Size(320,600)]){
      tester.view.physicalSize=size;
      await settle(tester);
      for(final name in ['summary','structure','trades','pieces','target']){
        await tap('lens-$name');
        expect(find.byKey(const Key('insight-board')),findsOneWidget,reason:'$size $name');
      }
    }
    tester.view.physicalSize=const Size(1440,860);
    await settle(tester);
    await tap('lens-close');
    expect(h.controller.fen,f);
    expect(h.controller.previewLine,isNull);
  }, variant: TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('Windows shortcuts open two boards with navigation, chat and opponent replies', (tester) async {
    tester.view.physicalSize=const Size(1440,860);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.reset);
    final h = _Harness(fakeLlm:FakeLlmProvider(jsonResponse:'{"matches":[]}'),session:MemoryKvStore(),
      lines:(f) {
        if(f==Chess.initial.fen) return ['info depth 15 multipv 1 score cp 20 pv e2e4 e7e5 g1f3 b8c6'];
        if(f.split(' ')[1]=='b') return ['info depth 15 multipv 1 score cp -15 pv c7c5 g1f3 d7d6'];
        return ['info depth 15 multipv 1 score cp 15 pv g1f3 d7d6'];
      });
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    final original=h.controller.fen;
    Future<void> tap(String id) async {
      final item=find.byKey(Key(id));
      await tester.ensureVisible(item);
      await settle(tester);
      await tester.tap(item);
      await settle(tester);
    }
    await tap('open-two-boards');
    expect(find.byKey(const Key('before-board')),findsOneWidget);
    expect(find.byKey(const Key('after-board')),findsOneWidget);
    await tap('step-back');
    await tap('pin-position');
    await tap('step-forward');
    await tap('pin-position');
    await tap('study-move-0');
    await tap('room-opponent');
    await tap('explore-reply-0');
    await tester.enterText(find.byKey(const Key('room-question')),'А почему?');
    await tap('room-send');
    expect(find.text('А почему?'),findsOneWidget);
    expect(find.descendant(of:find.byKey(const Key('study-answer-0')),
      matching:find.textContaining('Nf3',findRichText:true)),findsWidgets);
    expect(find.byKey(const Key('unified-query')),findsOneWidget);
    await tap('study-undo');
    await tap('room-changes');
    expect(find.text('Контроль центра'),findsOneWidget);
    for(final size in [const Size(760,520),const Size(390,790),const Size(1024,620)]) {
      tester.view.physicalSize=size;
      await settle(tester);
      expect(tester.takeException(),isNull,reason:'$size');
    }
    await tap('study-close');
    expect(h.controller.fen,original);
    expect(h.controller.hasMoves,isFalse);
  }, variant: TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('Windows shortcuts preview plans on the main board and discard stale results', (tester) async {
    tester.view.physicalSize = const Size(1440, 860);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session: MemoryKvStore());
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    final c = h.controller;
    final original = c.fen;
    expect(find.byKey(const Key('position-brief')), findsOneWidget);
    final input = find.byKey(const Key('unified-query'));
    await tester.enterText(input,'Найди спокойный план за три хода');
    await settle(tester);
    final parsed = tester.widget<Text>(find.descendant(
      of:find.byKey(const Key('goal-reading')),matching:find.byType(Text)));
    expect(parsed.data,contains('1–3'));
    expect(parsed.data,contains('риск низкий'));
    await tester.enterText(input,'');
    await settle(tester);
    await tester.tap(find.byKey(const Key('compass-start-tree')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('compass-tab-plan')));
    await settle(tester);
    final first = find.byKey(const Key('plan-ply-0')).first;
    await tester.ensureVisible(first);
    await tester.tap(first);
    await settle(tester);
    expect(c.previewPly, 1);
    expect(c.fen, original);
    expect(find.byKey(const Key('desk-return')).hitTestable(), findsOneWidget);
    await tester.sendKeyEvent(LogicalKeyboardKey.escape);
    await settle(tester);
    expect(c.previewLine, isNull);
    final reply = find.byWidgetPredicate((w) => w is ListTile &&
        w.key is ValueKey<String> && (w.key as ValueKey<String>).value.startsWith('defence-')).first;
    await tester.ensureVisible(reply);
    await settle(tester);
    await tester.tap(reply);
    await settle(tester);
    expect(c.previewPly,greaterThanOrEqualTo(2));
    expect(c.fen,original);
    expect(c.loadPgn('1. e4 e5 *'), isNull);
    await settle(tester);
    expect(find.byKey(const Key('unified-query')), findsOneWidget);
    expect(find.byKey(const Key('plan-ply-0')), findsNothing);
    expect(tester.takeException(), isNull);
  }, variant: TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('Windows shortcuts open the command palette and save the selected panes', (tester) async {
    tester.view.physicalSize=const Size(1440,860);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.reset);
    final store=MemoryKvStore();
    final h=_Harness(fakeLlm:FakeLlmProvider(jsonResponse:'{"matches":[]}'),session:store);
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    await tester.sendKeyDownEvent(LogicalKeyboardKey.controlLeft);
    await tester.sendKeyEvent(LogicalKeyboardKey.keyK);
    await tester.sendKeyUpEvent(LogicalKeyboardKey.controlLeft);
    await settle(tester);
    await tester.enterText(find.byKey(const Key('command-search')),'ПАНЕЛИ');
    await tester.pump();
    await tester.testTextInput.receiveAction(TextInputAction.done);
    await settle(tester);
    await tester.tap(find.byKey(const Key('layout-engine')));
    await settle(tester);
    expect(find.byKey(const Key('game-panel')),findsNothing);
    expect(await store.getString('desktop.layout.v2'),contains(',engine,'));
    await tester.tap(find.byKey(const Key('desktop-layout')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('reset-layout')));
    await settle(tester);
    expect(find.byKey(const Key('game-panel')),findsOneWidget);
    expect(tester.takeException(),isNull);
  },variant:TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('Windows shortcuts run a Russian move question, inspect e5 and restore research', (tester) async {
    tester.view.physicalSize=const Size(1440,860);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.reset);
    final store=MemoryKvStore();
    final h=_Harness(fakeLlm:FakeLlmProvider(jsonResponse:'{"matches":[]}'),session:store,
      lines:(f)=>f==evansFen?[
        'info depth 20 multipv 1 score cp 55 pv e1g1 g8f6',
        'info depth 20 multipv 2 score cp -90 pv f3e5 c6e5',
      ]:_engineLines(f));
    await tester.pumpWidget(h.app);
    final c=h.controller;
    c.loadFen(evansFen);
    await pumpUntil(tester,()=>!c.analysing && c.engineLines.length==2);
    await settle(tester);
    final input=find.byKey(const Key('unified-query'));
    const question='Почему нельзя поставить коня на e5?';
    await tester.enterText(input,question);
    await tester.tap(find.byKey(const Key('unified-submit')));
    await pumpUntil(tester,()=>c.phase==SearchPhase.done);
    await settle(tester);
    expect(c.whyNotResult?.uci,'f3e5');
    expect(c.whyNotResult?.line.uci.take(2),['f3e5','c6e5']);
    expect(c.fen,evansFen);
    await tester.tap(find.byKey(const Key('detail-expert')));
    await settle(tester);
    expect(c.journal.detail,Detail.expert);
    final note=c.journal.notes.firstWhere((n)=>n.title==question);
    note.comment='Сначала рокировка';
    note.pinned=true;
    note.rejected=true;
    await c.journal.save();
    final other=StudyLog(store);
    await other.ready;
    expect(other.failed,isFalse);
    expect(other.detail,Detail.expert);
    final saved=other.notes.firstWhere((n)=>n.title==question);
    expect(saved.comment,'Сначала рокировка');
    expect(saved.pinned && saved.rejected,isTrue);
    expect(saved.lines.first.san.first,'Nxe5');
    c.loadFen(Chess.initial.fen);
    c.resumeNote(saved);
    await settle(tester);
    expect(c.fen,evansFen);
    expect(c.previewLine!.uci.first,'f3e5');
    await tester.enterText(input,'Кто контролирует e5?');
    await tester.tap(find.byKey(const Key('unified-submit')));
    await settle(tester);
    expect(find.textContaining('Атакуют ('),findsOneWidget);
    expect(find.textContaining('Защищают ('),findsOneWidget);
    expect(find.text('Nxe5'),findsWidgets);
    expect(tester.takeException(),isNull);
  },variant:TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('Windows shortcuts follow the game and leave other routes alone', (tester) async {
    tester.view.physicalSize = const Size(1120, 680);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session: MemoryKvStore());
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    expect(find.byKey(const Key('desktop-open')).hitTestable(), findsOneWidget);
    expect(find.text('Сохранить FEN'), findsOneWidget);
    expect(h.controller.loadPgn('1. e4 e5 2. Nf3 *'), isNull);
    await settle(tester);
    expect(find.text('Сохранить PGN'), findsOneWidget);
    await tester.sendKeyEvent(LogicalKeyboardKey.arrowLeft);
    await tester.pump();
    expect(h.controller.current.san, 'e5');
    await tester.sendKeyEvent(LogicalKeyboardKey.home);
    expect(h.controller.current.isRoot, isTrue);
    await tester.sendKeyEvent(LogicalKeyboardKey.end);
    expect(h.controller.current.san, 'Nf3');
    await tester.sendKeyDownEvent(LogicalKeyboardKey.controlLeft);
    await tester.sendKeyEvent(LogicalKeyboardKey.keyP);
    await tester.sendKeyUpEvent(LogicalKeyboardKey.controlLeft);
    await settle(tester);
    expect(find.byKey(const Key('unified-query')), findsOneWidget);
    await tester.enterText(find.byKey(const Key('unified-query')), 'конь на f3');
    await tester.sendKeyEvent(LogicalKeyboardKey.arrowLeft);
    expect(h.controller.current.san, 'Nf3');
    expect(tester.takeException(), isNull);
  }, variant: TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('Windows shortcuts keep the board docked and preserve annotated game tabs', (tester) async {
    tester.view.physicalSize=const Size(1440,860);
    tester.view.devicePixelRatio=1;
    addTearDown(tester.view.reset);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session: MemoryKvStore());
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    final c=h.controller;
    expect(c.loadPgn('1. e4 e5 2. Nf3 *'),isNull);
    c.back();
    await settle(tester);
    Future<void> tap(String id) async {
      final item=find.byKey(Key(id));
      expect(item.hitTestable(),findsOneWidget,reason:id);
      await tester.tap(item);
      await settle(tester);
    }
    await tap('desk-nag-3');
    expect(c.current.assessment,3);
    await tap('new-game');
    expect(c.hasMoves,isFalse);
    await tap('game-tab-1');
    expect(c.current.san,'e5');
    expect(c.current.assessment,3);
    await tap('desk-search');
    expect(find.byKey(const Key('query-field')),findsOneWidget);
    expect(find.byKey(const Key('main-board')),findsOneWidget);
    await tester.enterText(find.byKey(const Key('query-field')),'форпост');
    await tap('desk-plans');
    await tap('desk-search');
    expect(find.text('форпост'),findsOneWidget);
    final game=find.byKey(const Key('game-panel'));
    final w=tester.getSize(game).width;
    await tester.drag(find.byKey(const Key('resize-tools')),const Offset(-70,0));
    await settle(tester);
    expect(tester.getSize(game).width,lessThan(w));
    await tap('desk-close');
    await tester.sendKeyEvent(LogicalKeyboardKey.f11);
    await settle(tester);
    expect(game,findsNothing);
    await tester.sendKeyEvent(LogicalKeyboardKey.escape);
    await settle(tester);
    expect(game,findsOneWidget);
    for(final size in [const Size(754,520),const Size(1024,640),const Size(1100,660),const Size(1920,1080)]) {
      tester.view.physicalSize=size;
      await settle(tester);
      await tap('desk-plans');
      expect(find.byKey(const Key('unified-query')),findsOneWidget);
      await tap('desk-close');
      expect(tester.takeException(),isNull,reason:'$size');
    }
    expect(c.current.san,'e5');
  }, variant:TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('quick access runs a plan in two taps, switches views and keeps the board', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session: MemoryKvStore());
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    final original = h.controller.fen;
    Future<void> tap(String id) async {
      final item = find.byKey(Key(id));
      expect(item.hitTestable(), findsOneWidget, reason: id);
      await tester.tap(item);
      await settle(tester);
    }

    for (final label in ['Поиск', 'Планы', 'Тренер', 'Ещё']) {
      expect(find.text(label).hitTestable(), findsOneWidget);
    }
    await tap('open-compass');
    for (final mode in ['hidden', 'easy', 'pressure']) {
      expect(find.byKey(Key('compass-start-$mode')).hitTestable(), findsOneWidget);
    }
    await tap('compass-start-tree');
    expect(find.textContaining('Ответы на '), findsWidgets);
    await tap('compass-tab-compare');
    expect(find.text('Сравнение вариантов'), findsOneWidget);
    await tap('compass-tab-plan');
    expect(find.byKey(const Key('compass-map')), findsOneWidget);
    for (final risk in ['low', 'medium', 'high']) {
      expect(find.byKey(Key('risk-$risk')).hitTestable(), findsOneWidget);
    }
    await tap('compass-reset');
    expect(tester.widget<TextField>(find.byKey(const Key('compass-query'))).controller!.text, isEmpty);
    await tester.pageBack();
    await settle(tester);
    expect(h.controller.fen, original);
    expect(tester.takeException(), isNull);
  });

  testWidgets('tools open a ready plan form, catalogue and game search directly', (tester) async {
    tester.view.physicalSize = const Size(720, 1480);
    tester.view.devicePixelRatio = 2;
    addTearDown(tester.view.reset);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session: MemoryKvStore());
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);

    Future<void> tool(String id) async {
      await tester.tap(find.byKey(const Key('open-tools')));
      await settle(tester);
      for (final name in ['study-plan', 'study-chat', 'study-test', 'study-replies', 'plans',
          'catalogue', 'game', 'novelty', 'load-position', 'flip', 'engine', 'settings']) {
        expect(find.byKey(Key('$name-menu')).hitTestable(), findsOneWidget, reason: name);
      }
      await tester.tap(find.byKey(Key('$id-menu')));
      await settle(tester);
      expect(find.byKey(const Key('open-tools')), findsNothing);
    }

    await tool('study-test');
    expect(tester.widget<TextField>(find.byKey(const Key('own-moves'))).enabled, isTrue);
    await tester.pageBack();
    await settle(tester);
    await tool('catalogue');
    await tester.enterText(find.byKey(const Key('idea-filter')), 'ладейный эндшпиль');
    await tester.pump();
    await tester.tap(find.byKey(const Key('idea-pure_rooks')));
    await settle(tester);
    expect(tester.widget<TextField>(find.byKey(const Key('query-field'))).controller!.text, 'ладейный эндшпиль');
    expect(h.controller.searching, isFalse);
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    await tool('game');
    expect(h.controller.scope, SearchScope.game);
    expect(find.byKey(const Key('query-field')), findsOneWidget);
    expect(h.controller.fen, Chess.initial.fen);
    expect(tester.takeException(), isNull);
  });

  testWidgets('future search opens compass, fulfils a target and preserves the main board', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session:MemoryKvStore(),
      lines: (fen) {
        final n=fen.split(' ');
        if(fen==Chess.initial.fen) return ['info depth 15 multipv 1 score cp 15 pv g1f3 d7d5'];
        if(n.first.contains('5N2') && n[1]=='b' && n.last=='1') return ['info depth 13 multipv 1 score cp -15 pv d7d5 d2d4'];
        if(n.first.contains('5N2') && n[1]=='w' && n.last=='2') return ['info depth 12 multipv 1 score cp 15 pv d2d4 g8f6'];
        return _engineLines(fen);
      });
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await openSearch(tester);
    await tester.enterText(find.byKey(const Key('query-field')), 'Через 1 ход конь на f3');
    await tester.ensureVisible(find.byKey(const Key('search-button')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('search-button')));
    await settle(tester);
    expect(find.byKey(const Key('compass-map')), findsOneWidget);
    expect(find.text('Цель достигнута'), findsWidgets);
    expect(find.text('Дерево решений'), findsOneWidget);
    expect(h.controller.fen,Chess.initial.fen);
    expect(tester.takeException(),isNull);
  });

  testWidgets('strategy workspace verifies a move, draws the map and advances a contextual answer', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session: MemoryKvStore(),
        lines: (_) => ['info depth 16 multipv 1 score cp 55 pv e2e4 e7e5 g1f3 b8c6']);
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    final root = h.controller.fen;
    await openSearch(tester);
    await tester.enterText(find.byKey(const Key('query-field')), 'проверь мой план e4');
    await tester.ensureVisible(find.byKey(const Key('search-button')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('search-button')));
    await settle(tester);
    expect(find.text('Разбор замысла'), findsOneWidget);
    Future<void> tap(Finder f) async {
      await tester.ensureVisible(f);
      await settle(tester);
      await tester.tap(f);
      await settle(tester);
    }
    await tap(find.text('Обсудить результат'));
    expect(find.byKey(const Key('strategy-map')), findsOneWidget);
    await tap(find.byKey(const Key('layer-weak')));
    await tap(find.text('Что дальше?'));
    expect(find.text('1. e4 e5'), findsOneWidget);
    expect(h.controller.fen, root);
    expect(tester.takeException(), isNull);
  });

  testWidgets('Windows shortcuts return to a single playable example without grading it', (tester) async {
    tester.view.physicalSize = const Size(1280, 720);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final store = MemoryKvStore();
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{}'), session: store, quickStart: true);
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    expect(find.text('Мат в один ход'), findsOneWidget);
    expect(find.byKey(const Key('unified-query')), findsNothing);
    final rect = tester.getRect(find.byKey(const Key('quick-board')));
    Future<void> square(int file, int rank) async {
      await tester.tapAt(rect.topLeft + Offset((file - .5) * rect.width / 8, (8.5 - rank) * rect.height / 8));
      await settle(tester);
    }
    await square(8, 5);
    await square(6, 7);
    expect(find.text('Мат на f7'), findsOneWidget);
    expect(find.text('Верно!'), findsOneWidget);
    expect(h.controller.hasMoves, isFalse);
    final book = TrainingBook(store);
    await book.read();
    expect(book.deck, isEmpty);
    await tester.tap(find.byKey(const Key('quick-full')));
    await settle(tester);
    expect(await QuickStart.preferred(store), isFalse);
    await tester.tap(find.byKey(const Key('quick-home')));
    await settle(tester);
    expect(await QuickStart.preferred(store), isTrue);
    expect(find.byKey(const Key('quick-board')), findsOneWidget);
    expect(tester.takeException(), isNull);
  }, variant: TargetPlatformVariant.only(TargetPlatform.windows));

  testWidgets('quick start imports one game, grades one task and preserves the editor', (tester) async {
    phone(tester);
    final store = MemoryKvStore();
    final h = _Harness(quickStart: true, fakeLlm: FakeLlmProvider(jsonResponse: '{}'), session: store,
      lines: (fen) => [
        if (fen.split(' ')[1] == 'w') 'info depth 16 multipv 1 score cp 55 pv e2e4 e7e5'
        else 'info depth 16 multipv 1 score cp 90 pv e7e5',
      ]);
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await settle(tester);
    final original = h.controller.pgn;
    Future<void> click(String key) async {
      final item = find.byKey(Key(key));
      await tester.ensureVisible(item);
      await settle(tester);
      await tester.tap(item);
      await settle(tester);
    }
    await click('quick-hint');
    expect(find.textContaining('атакуют f7'), findsOneWidget);
    await click('quick-import');
    await click('quick-use');
    expect(find.byKey(const Key('quick-pgn')), findsOneWidget);
    await tester.enterText(find.byKey(const Key('quick-pgn')), '1. a3 *');
    await click('quick-use');
    expect(find.byKey(const Key('quick-false')), findsNothing);
    await click('quick-true');
    await pumpUntil(tester, () => find.byKey(const Key('quick-reveal')).evaluate().isNotEmpty);
    await click('quick-reveal');
    expect(find.textContaining('Сильнее — e4'), findsOneWidget);
    final book = TrainingBook(store);
    await book.read();
    expect(book.games, hasLength(1));
    expect(book.deck.single.attempts, 1);
    expect(h.controller.pgn, original);
    expect(tester.takeException(), isNull);
  });

  testWidgets('coach builds a task, reveals the solution and preserves the user board', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), session: MemoryKvStore(),
        lines: (fen) => [
          if (fen.split(' ')[1] == 'w') 'info depth 16 multipv 1 score cp 55 pv e2e4 e7e5'
          else 'info depth 16 multipv 1 score cp 90 pv e7e5',
        ]);
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    expect(h.controller.loadPgn('1. a3 *'), isNull);
    final original = h.controller.fen;
    await settle(tester);
    await tester.tap(find.byKey(const Key('open-coach')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('practice-collect')));
    await pumpUntil(tester, () => find.byKey(const Key('practice-start')).evaluate().isNotEmpty);
    await settle(tester);
    expect(find.byKey(const Key('coach-today')),findsOneWidget);
    await tester.tap(find.byKey(const Key('coach-today')));
    await settle(tester);
    expect(find.text('Ход белых'), findsOneWidget);
    expect(find.textContaining('1. e4 e5'), findsNothing);
    await tester.ensureVisible(find.byKey(const Key('practice-answer')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('practice-answer')));
    await settle(tester);
    expect(find.textContaining('1. e4 e5'), findsOneWidget);
    expect(h.controller.fen, original);
    expect(tester.takeException(), isNull);
  });

  testWidgets('catalogue appends a verifiable idea without running a search', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
    await h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    await openSearch(tester);
    await tester.enterText(find.byKey(const Key('query-field')), 'вилка');
    await tester.tap(find.byKey(const Key('idea-catalogue')));
    await settle(tester);
    await tester.enterText(find.byKey(const Key('idea-filter')), 'ладейный эндшпиль');
    await tester.pump();
    await tester.tap(find.byKey(const Key('idea-pure_rooks')));
    await settle(tester);
    expect(tester.widget<TextField>(find.byKey(const Key('query-field'))).controller!.text,
        'вилка и ладейный эндшпиль');
  });

  testWidgets('search screen → LLM → cards with boards → filters → preview → variation', (tester) async {
    phone(tester);
    final fake = FakeLlmProvider(jsonResponse: jsonEncode(_llmAnswer));
    final h = _Harness(fakeLlm: fake);
    await h.settings.setLlmMode(LlmMode.gemini);
    await tester.pumpWidget(h.app);
    expect(h.controller.loadFen(evansFen), isNull);
    await pumpUntil(tester, () => !h.controller.analysing && h.controller.engineLines.length == 3);
    await tester.pump();

    // No tabs, no app bar: the engine lines are the content.
    expect(find.byType(TabBar), findsNothing);
    expect(find.byType(AppBar), findsNothing);
    expect(find.text('4. O-O Nf6 5. d3 d6'), findsOneWidget);
    expect(find.text('+0,25'), findsOneWidget);
    expect(find.textContaining('3 линии · глубина'), findsOneWidget);
    expect(h.transport.sent, contains('setoption name MultiPV value 5'));

    // «Найти идею» opens the search screen with the keyboard up.
    expect(find.byKey(const Key('query-field')), findsNothing);
    await openSearch(tester);
    expect(find.byType(SearchScreen), findsOneWidget);
    expect(find.byKey(const Key('query-field')), findsOneWidget);
    expect(tester.testTextInput.isVisible, isTrue);

    await tester.enterText(find.byKey(const Key('query-field')), 'жертва материала');
    await tester.pump();
    await tester.tap(find.byKey(const Key('search-button')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await settle(tester);

    expect(find.byKey(const Key('query-field')), findsNothing, reason: 'the field turns into the title on submit');
    expect(find.text('«жертва материала»'), findsOneWidget);
    expect(find.byKey(const Key('plan-meaning')), findsOneWidget);
    expect(
      tester.widget<Text>(find.byKey(const Key('results-header'))).data,
      'Найдено ${h.controller.visibleMatches.length} вариантов',
    );
    // Stockfish was asked about the sacrifices it did not rank itself.
    expect(h.transport.searched.first, containsAll(['d2d4', 'f3e5']));
    expect(h.controller.outcome!.exact, isTrue);
    expect(h.controller.outcome!.examined, containsAll(['d4', 'Nxe5']));
    expect(find.byKey(const Key('match-2')), findsOneWidget);
    expect(find.text('Гамбит Эванса: жертва пешки'), findsOneWidget);
    final list = resultsList;
    await tester.scrollUntilVisible(find.byKey(const Key('match-3')), 120, scrollable: list);
    expect(find.byKey(const Key('match-3')), findsOneWidget);
    expect(find.byType(MiniBoard, skipOffstage: false), findsAtLeastNWidgets(2));
    await tester.ensureVisible(find.byKey(const Key('filter-forcing'), skipOffstage: false));
    await settle(tester);
    expect(fake.lastUser, contains('"line_id":2'));
    expect(h.controller.outcome!.matches.every((m) => m.unverifiedMoves.isEmpty), isTrue);

    // Forcing filter: only Bxf7+ Nxe5+ Qh5+ stays.
    await tester.tap(find.byKey(const Key('filter-forcing')));
    await tester.pump();
    expect(find.byKey(const Key('match-2'), skipOffstage: false), findsNothing);
    expect(h.controller.visibleMatches.map((m) => m.lineId), contains(3));
    await tester.tap(find.byKey(const Key('filter-forcing')));
    await tester.pump();

    // The card's board flies into the main board (a hero) and the line opens
    // at the position the card shows; step with the bottom arrows.
    await tester.tap(find.text('Гамбит Эванса: жертва пешки'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.byType(MiniBoard), findsWidgets, reason: 'the mini board is in flight');
    await settle(tester);
    expect(find.byType(SearchScreen), findsNothing);
    expect(find.byKey(const Key('preview-strip')), findsOneWidget);
    expect(h.controller.previewLineId, 2);
    expect(h.controller.previewPly, h.controller.previewLine!.san.length);
    await tester.longPress(find.byKey(const Key('nav-back')));
    await tester.pump();
    expect(h.controller.previewPly, 0);
    await tester.tap(find.byKey(const Key('nav-forward')));
    await tester.pump();
    expect(h.controller.previewPly, 1);
    expect(h.controller.boardFen, isNot(evansFen));

    // «К результатам» goes back to the cards and back again to the line.
    await tester.tap(find.byKey(const Key('back-to-results')));
    await settle(tester);
    expect(find.byKey(const Key('results-header')), findsOneWidget);
    // The chances stay in sight on the results screen too.
    expect(h.controller.engineOn, isTrue);
    expect(find.byKey(const Key('search-chances')), findsOneWidget);
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    expect(h.controller.previewLineId, 2);

    // Continue the line with Stockfish.
    final before = h.controller.previewLine!.san.length;
    await tester.tap(find.byKey(const Key('extend-line')));
    await pumpUntil(tester, () => !h.controller.isExtending(2));
    expect(h.controller.previewLine!.san.length, greaterThan(before));
    expect(h.controller.profileFor(2)!.sanList.length, h.controller.previewLine!.san.length);

    // Into the game as a variation of the current position.
    await tester.tap(find.byKey(const Key('apply-preview')));
    await tester.pump();
    expect(h.controller.tree.root.children.single.san, 'b4');
    expect(h.controller.current.san, 'b4');
    expect(h.controller.previewLine, isNull);
    expect(h.controller.outcome, isNull, reason: 'results are cleared for the new position');
  });

  testWidgets('LLM failure falls back to features with a short notice', (tester) async {
    phone(tester);
    final fake = FakeLlmProvider(error: const LlmException(LlmErrorKind.noModel, 'Модель не скачана'));
    final h = _Harness(fakeLlm: fake);
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await tester.pump();

    await openSearch(tester);
    await tester.enterText(find.byKey(const Key('query-field')), 'атака на короля с шахами');
    await tester.testTextInput.receiveAction(TextInputAction.search);
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await settle(tester);

    expect(find.textContaining('Модель недоступна (Модель не скачана)'), findsOneWidget);
    expect(find.text('Понял запрос как „атака на короля, шахи“'), findsOneWidget);
    // Features alone still find the checking attack (Bxf7+ … Qh5+) and put
    // a line with checks first.
    final ids = h.controller.outcome!.matches.map((m) => m.lineId).toList();
    expect(ids, contains(3));
    expect(h.controller.profileFor(ids.first)!.movesSan, contains('+'));
    expect(find.byKey(Key('match-${ids.first}'), skipOffstage: false), findsOneWidget);

    // Back to the board: the engine lines are there, the results are kept
    // and the search opens on them again; tapping the title edits the query.
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    expect(find.byType(SearchScreen), findsNothing);
    expect(find.byKey(const Key('line-1')), findsOneWidget);
    expect(h.controller.showsResults, isTrue);
    await openSearch(tester);
    expect(find.byKey(Key('match-${ids.first}'), skipOffstage: false), findsOneWidget);
    await tester.tap(find.byKey(const Key('query-title')));
    await settle(tester);
    expect(find.byKey(const Key('query-field')), findsOneWidget);
    expect(find.text('атака на короля с шахами'), findsOneWidget);
  });

  testWidgets('the engine and the game sit in two panels; variations get their own lines; arrows on the right', (
    tester,
  ) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
    await tester.pumpWidget(h.app);
    expect(h.controller.loadPgn('1. e4 e5 2. Nf3 (2. f4 exf4 3. Nf3 (3. Bc4 Qh4+)) 2... Nc6 3. Bb5 a6 *'), isNull);
    await tester.pump();

    final engine = tester.getRect(find.byKey(const Key('engine-panel')));
    final game = tester.getRect(find.byKey(const Key('game-panel')));
    final board = tester.getRect(find.byKey(const Key('main-board')));
    // The engine right under the board, the game under the engine; they
    // do not overlap.
    expect(engine.top, greaterThan(board.bottom - 1));
    expect(game.top, greaterThanOrEqualTo(engine.bottom));
    expect(
      find.descendant(of: find.byKey(const Key('engine-panel')), matching: find.byKey(const Key('lines-status'))),
      findsOneWidget,
    );
    expect(
      find.descendant(of: find.byKey(const Key('game-panel')), matching: find.byKey(const Key('notation'))),
      findsOneWidget,
    );
    expect(find.text('3 хода · 2 варианта'), findsOneWidget);

    // 2. f4 off the main line is a block of its own (with 3. Bc4 inside it
    // in brackets), between 2. Nf3 and 2... Nc6.
    final blocks = find.byWidgetPredicate(
      (w) => w.key is ValueKey<String> && (w.key! as ValueKey<String>).value.startsWith('variation-'),
    );
    expect(blocks, findsOneWidget);
    final variation = blocks.first;
    expect(find.descendant(of: variation, matching: find.text('f4')), findsOneWidget);
    expect(find.descendant(of: variation, matching: find.text('Bc4')), findsOneWidget);
    expect(find.descendant(of: variation, matching: find.text('Nc6')), findsNothing);
    final block = tester.getRect(variation);
    expect(tester.getRect(find.text('Nf3').first).bottom, lessThanOrEqualTo(block.top + 1));
    expect(tester.getRect(find.text('Nc6')).top, greaterThanOrEqualTo(block.bottom - 1));

    // A tap in the variation goes there.
    await tester.tap(find.descendant(of: variation, matching: find.text('f4')));
    await tester.pump();
    expect(h.controller.current.san, 'f4');

    // «Найти идею» on the left, the arrows on the right; no microphone.
    final search = tester.getRect(find.byKey(const Key('open-search')));
    final back = tester.getRect(find.byKey(const Key('nav-back')));
    final forward = tester.getRect(find.byKey(const Key('nav-forward')));
    expect(back.left, greaterThan(search.right));
    expect(forward.left, greaterThan(back.right));
    expect(find.byIcon(Icons.mic_none), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('board gestures: swipe through moves, draw an arrow; search opens and closes', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
    await tester.pumpWidget(h.app);
    expect(h.controller.loadPgn('1. e4 e5 2. Nf3 Nc6'), isNull);
    await tester.pump();
    expect(h.controller.current.san, 'Nc6');

    // d4 is empty: a horizontal swipe from it steps through the game.
    await tester.dragFrom(squareCenter(tester, 'd4'), const Offset(160, 0));
    await tester.pump();
    expect(h.controller.current.san, 'Nf3');
    await tester.dragFrom(squareCenter(tester, 'd4'), const Offset(-160, 0));
    await tester.pump();
    expect(h.controller.current.san, 'Nc6');

    await openSearch(tester);
    expect(find.byKey(const Key('query-field')), findsOneWidget);
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    expect(find.byKey(const Key('query-field')), findsNothing);

    // Long press on d2 and drag to d4: an arrow, no move.
    final g = await tester.startGesture(squareCenter(tester, 'd2'));
    await tester.pump(const Duration(milliseconds: 450));
    await g.moveTo(squareCenter(tester, 'd3'));
    await tester.pump();
    await g.moveTo(squareCenter(tester, 'd4'));
    await tester.pump();
    await g.up();
    await tester.pump();
    expect(h.controller.current.san, 'Nc6', reason: 'drawing must not play a move');
    final shapes = tester.widget<Chessboard>(find.byType(Chessboard)).shapes;
    expect(shapes.whereType<Arrow>().any((a) => a.orig == Square.d2 && a.dest == Square.d4), isTrue);

    // A normal drag still plays the move.
    await tester.dragFrom(squareCenter(tester, 'd2'), squareCenter(tester, 'd4') - squareCenter(tester, 'd2'));
    await tester.pump();
    expect(h.controller.current.san, 'd4');
    expect(h.controller.current.startsVariation, isFalse);
  });

  testWidgets('«почему нельзя Сxf7?»: the answer card, then the refutation on the board', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await pumpUntil(tester, () => !h.controller.analysing && h.controller.engineLines.length == 3);
    await openSearch(tester);

    // The example chip only starts the question: the move is the user's.
    await tester.ensureVisible(find.byKey(const Key('why-not-example')));
    await tester.tap(find.byKey(const Key('why-not-example')));
    await tester.pump();
    expect(tester.widget<TextField>(find.byKey(const Key('query-field'))).controller!.text, 'почему нельзя ');
    expect(h.controller.searching, isFalse);

    await tester.enterText(find.byKey(const Key('query-field')), 'почему нельзя Сxf7?');
    await tester.ensureVisible(find.byKey(const Key('search-button')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('search-button')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await settle(tester);
    expect(h.controller.outcome, isNull);
    expect(find.byKey(const Key('why-not-card')), findsOneWidget);
    expect(find.text('4. Bxf7+?'), findsOneWidget);
    expect(tester.widget<Text>(find.byKey(const Key('card-overline'))).data, 'ОШИБКА · ХУЖЕ НА 1,1');
    expect(find.text('лучше 4. O-O'), findsOneWidget);
    expect(tester.widget<ChessText>(find.byKey(const Key('why-not-refutation'))).text, startsWith('4... Kxf7 5. Nxe5+'));
    expect(find.textContaining('опровергнуть ход 4. Bxf7+'), findsOneWidget);

    // «Показать опровержение»: back to the board, after the move, the reply next.
    await tester.ensureVisible(find.byKey(const Key('why-not-show')));
    await tester.tap(find.byKey(const Key('why-not-show')));
    await settle(tester);
    expect(find.byType(SearchScreen), findsNothing);
    expect(h.controller.previewLine!.uci.first, 'c4f7');
    expect(h.controller.previewPly, 1);
    expect(h.controller.previewNextMove, 'e8f7');
    expect(tester.takeException(), isNull);

    // A move of the game: «Почему этот ход плохой?» in its menu.
    await tester.tap(find.byKey(const Key('back-to-results')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    h.controller.closeResults();
    h.controller.playMove(NormalMove(from: Square.c4, to: Square.f7));
    await pumpUntil(tester, () => !h.controller.analysing);
    await tester.ensureVisible(find.text('Bxf7+', findRichText: true).first);
    await settle(tester);
    await tester.longPress(find.text('Bxf7+', findRichText: true).first);
    await settle(tester);
    await tester.tap(find.byKey(const Key('why-not-node')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await settle(tester);
    expect(find.byType(SearchScreen), findsOneWidget);
    expect(h.controller.fen, evansFen);
    expect(find.byKey(const Key('why-not-card')), findsOneWidget);
    expect(find.text('«почему не 4. Bxf7+?»'), findsOneWidget);
  });

  testWidgets('plans: the button above the lines, the tree А/Б/В, a plan on the board', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await pumpUntil(tester, () => !h.controller.analysing && h.controller.engineLines.length == 3);
    await tester.pump();

    await tester.tap(find.byKey(const Key('compare-plans')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await settle(tester);
    expect(find.byType(SearchScreen), findsOneWidget);
    expect(find.text('«какие здесь планы?»'), findsOneWidget);
    expect(find.byKey(const Key('plan-tree')), findsOneWidget);
    final plans = h.controller.plansResult!.plans;
    expect(plans.length, greaterThanOrEqualTo(2));
    expect(plans.map((p) => p.title).toSet(), hasLength(plans.length));
    expect(find.text(plans.first.title), findsWidgets);
    await tester.ensureVisible(find.byKey(const Key('plan-0')));
    expect(find.byKey(const Key('plan-show-0')), findsOneWidget);
    for (final style in ['low', 'medium', 'high']) {
      final chip = find.byKey(Key('plan-0-$style'));
      await tester.ensureVisible(chip);
      await settle(tester);
      await tester.tap(chip);
      await settle(tester);
      expect(h.controller.selectedRoute(0).style.name, style);
    }
    expect(tester.takeException(), isNull);

    // A branch of the tree opens its plan on the board, with its arrows.
    await tester.ensureVisible(find.byKey(const Key('plan-branch-1')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('plan-branch-1')));
    await settle(tester);
    expect(find.byType(SearchScreen), findsNothing);
    expect(h.controller.previewPlan, same(plans[1]));
    expect(h.controller.previewPlanArrows, isNotEmpty);
    expect(tester.takeException(), isNull);
  });

  testWidgets('agent: the model picks «почему нельзя» for a free question; the checked answer sits over the card', (
    tester,
  ) async {
    phone(tester);
    final writer = FakeToolLlm(
      texts: [
        'Нет: после 4. Bxf7+ Kxf7 5. Nxe5+ Nxe5 6. Qh5 g6 7. Qxe5 белые отыгрывают лишь пешку и остаются без фигуры. '
            'Сильнее спокойное 4. O-O.',
      ],
    );
    final h = _Harness(
      fakeLlm: FakeToolLlm(
        calls: [
          const LlmToolCall('why_not', {'move': 'Bxf7+'}),
        ],
      ),
      writer: writer,
    );
    await h.settings.setLlmMode(LlmMode.gemini);
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await pumpUntil(tester, () => !h.controller.analysing && h.controller.engineLines.length == 3);
    await tester.pump();

    await openSearch(tester);
    // A free phrasing the offline rules do not read («можно ли взять на f7?»
    // they route themselves), so the model chooses.
    await tester.enterText(find.byKey(const Key('query-field')), 'а сработает ли сразу слон на f7?');
    await tester.tap(find.byKey(const Key('search-button')));
    await pumpUntil(
      tester,
      () => h.controller.phase == SearchPhase.done && !h.controller.answering && h.controller.agentAnswer != null,
    );
    await settle(tester);
    expect(h.controller.agentRoute!.tool, AgentTool.whyNot);
    expect(h.controller.whyNotResult!.uci, 'c4f7');
    expect(
      tester.widget<Text>(find.byKey(const Key('agent-route'))).data,
      'Инструмент: опровержение хода · выбрала модель',
    );
    expect(find.byKey(const Key('agent-answer')), findsOneWidget);
    expect(find.textContaining('остаются без фигуры'), findsOneWidget);
    expect(find.textContaining('ОТВЕТ · FAKEGEMINI'), findsOneWidget);
    expect(find.byKey(const Key('agent-answer-rewritten')), findsNothing);
    expect(writer.textRequests.single, contains('Инструмент: why_not'));
    expect(tester.takeException(), isNull);

    // Settings: the two models and the routing switch.
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('menu')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('settings-menu')));
    await settle(tester);
    await tester.scrollUntilVisible(
      find.byKey(const Key('agent-routing')),
      200,
      scrollable: find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first,
    );
    await tester.pump();
    expect(find.text('Рассуждающая модель'), findsOneWidget);
    await tester.tap(find.byKey(const Key('agent-routing')));
    await settle(tester);
    expect(h.settings.agentRouting, isFalse);
    expect(h.llm.router, isNull);
    expect(tester.takeException(), isNull);
  });

  testWidgets('novelty: the lamp above the lines finds 4. Nc3 and its trap; a card opens on the board', (tester) async {
    phone(tester);
    final h = _Harness(
      fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'),
      lines: (fen) => fen == evansFen || noveltyLines(fen).isNotEmpty ? noveltyLines(fen) : _engineLines(fen),
      people: _NoveltyPeople(),
      masters: LichessMastersClient(
        token: () async => 'token',
        client: MockClient((r) async => http.Response(jsonEncode(noveltyMastersJson), 200)),
      ),
    );
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await pumpUntil(tester, () => !h.controller.analysing && h.controller.engineLines.isNotEmpty);
    await tester.pump();

    await tester.tap(find.byKey(const Key('hunt-novelty')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await settle(tester);
    expect(find.byType(SearchScreen), findsOneWidget);
    expect(find.text('«найди новинку»'), findsOneWidget);
    final hunt = h.controller.noveltyResult!;
    expect(hunt.novelties.first.label, '4. Nc3');
    expect(find.textContaining('Мастера: ни одной партии из 12\u00A0000.'), findsOneWidget);
    await tester.ensureVisible(find.byKey(const Key('novelty-trap-0')));
    await tester.pump();
    expect(find.textContaining('Ловушка: люди ~1500 отвечают 4... Nd4? в 15\u202F% случаев'), findsOneWidget);
    expect(tester.takeException(), isNull);

    await tester.ensureVisible(find.byKey(const Key('novelty-show-0')));
    await tester.pump();
    await tester.tap(find.byKey(const Key('novelty-show-0')));
    await settle(tester);
    expect(find.byType(SearchScreen), findsNothing);
    expect(h.controller.previewLine!.uci.first, 'b1c3');
    expect(tester.takeException(), isNull);
  });

  testWidgets('Maia: people\'s moves under the lines, in «почему нельзя», in plans and in settings', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'), maia: true);
    await h.human!.refresh();
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await pumpUntil(tester, () => !h.controller.analysing && h.controller.humanMoves != null);
    await tester.pump();
    expect(find.text('Люди ~1500:'), findsOneWidget);
    expect(find.text('O-O 41\u202F%'), findsOneWidget);

    // «почему нельзя Сxf7?»: how rare the move is and that people take back.
    await openSearch(tester);
    await tester.enterText(find.byKey(const Key('query-field')), 'почему нельзя Сxf7?');
    await tester.tap(find.byKey(const Key('search-button')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done && h.controller.whyNotHuman != null);
    await settle(tester);
    await tester.ensureVisible(find.byKey(const Key('why-not-human')));
    expect(
      find.textContaining('Люди ~1500 играют 4. Bxf7+ в 3\u202F% случаев; чаще — 4. O-O (41\u202F%).'),
      findsOneWidget,
    );
    expect(find.textContaining('находят в 90\u202F% случаев: соперник почти наверняка ответит так.'), findsOneWidget);
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    h.controller.closeResults();
    await settle(tester);

    // Plans: how natural each first move is.
    await tester.tap(find.byKey(const Key('compare-plans')));
    await pumpUntil(tester, () => h.controller.phase == SearchPhase.done);
    await settle(tester);
    await tester.ensureVisible(find.byKey(const Key('plan-human-0')));
    expect(find.textContaining('Естественный ход: люди ~1500 чаще всего играют 4. O-O'), findsOneWidget);
    await tester.tap(find.byKey(const Key('close-search')));
    await settle(tester);
    h.controller.closeResults();
    await settle(tester);

    // A tap on a chip plays the move.
    await tester.ensureVisible(find.byKey(const Key('human-move-1')));
    await tester.pump();
    await tester.tap(find.byKey(const Key('human-move-1')));
    await tester.pump();
    expect(h.controller.current.san, 'c3');

    // Settings: the rating, and the network on the phone.
    await tester.tap(find.byKey(const Key('menu')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('settings-menu')));
    await settle(tester);
    await tester.scrollUntilVisible(find.byKey(const Key('maia-status')), 200);
    await tester.pump();
    expect(find.textContaining('Maia 1500 на телефоне'), findsOneWidget);
    await tester.ensureVisible(find.byKey(const Key('maia-1900')));
    await tester.pump();
    await tester.tap(find.byKey(const Key('maia-1900')));
    await settle(tester);
    expect(h.settings.maiaRating, 1900);
    // The board behind asks at once, so the new network comes by itself.
    await pumpUntil(tester, () => find.textContaining('Maia 1900 на телефоне').evaluate().isNotEmpty);
    // Deleted, it can be fetched again by hand.
    await tester.tap(find.byKey(const Key('maia-delete')));
    await settle(tester);
    expect(find.textContaining('Сеть скачается при первом использовании'), findsOneWidget);
    await tester.tap(find.byKey(const Key('maia-download')));
    await settle(tester);
    expect(find.textContaining('Maia 1900 на телефоне'), findsOneWidget);
    await tester.ensureVisible(find.byKey(const Key('human-moves-toggle')));
    await tester.pump();
    await tester.tap(find.byKey(const Key('human-moves-toggle')));
    await settle(tester);
    expect(h.settings.humanMoves, isFalse);
    expect(find.byKey(const Key('maia-1900')), findsNothing);
    expect(h.controller.humanMoves, isNull);
    expect(tester.takeException(), isNull);
  });

  testWidgets('variation tree: branches, glyphs, comments, promote, delete; opening name', (tester) async {
    phone(tester);
    final book = OpeningBook.parse(File('assets/openings.tsv').readAsStringSync());
    final h = _Harness(
      fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'),
      openings: book,
    );
    h.settings.setEngineEnabled(false);
    await tester.pumpWidget(h.app);
    expect(h.controller.loadPgn('1. e4 e5 (1... c5 2. Nf3) 2. Nf3 {План} Nc6 3. Bc4 Bc5 4. b4 *'), isNull);
    await tester.pump();

    expect(find.textContaining('C51 ', findRichText: true), findsOneWidget);
    expect(find.textContaining('Гамбит Эванса', findRichText: true), findsOneWidget);
    expect(find.textContaining('c5', findRichText: true), findsWidgets);
    expect(find.text('План'), findsOneWidget);

    // Going back into the variation and playing a new move adds a branch.
    final e4 = h.controller.tree.root.children.single;
    final c5 = e4.children[1];
    h.controller.goTo(c5);
    h.controller.playMove(NormalMove(from: Square.b1, to: Square.c3));
    await tester.pump();
    expect(c5.children.map((n) => n.san), ['Nf3', 'Nc3']);

    // Long press on 1... c5: glyph and promotion.
    await tester.ensureVisible(find.text('c5', findRichText: true).first);
    await settle(tester);
    await tester.longPress(find.text('c5', findRichText: true).first);
    await settle(tester);
    await tester.tap(find.byKey(const Key('nag-${Nag.interesting}')));
    await tester.pump();
    expect(c5.assessment, Nag.interesting);
    await tester.tap(find.text('Сделать главным'));
    await settle(tester);
    expect(e4.children.first.san, 'c5');
    expect(h.controller.pgn, contains(r'1. e4 c5 $5'));

    // Delete the Sicilian again.
    await tester.ensureVisible(find.textContaining('c5', findRichText: true).first);
    await settle(tester);
    await tester.longPress(find.textContaining('c5', findRichText: true).first);
    await settle(tester);
    await tester.tap(find.byKey(const Key('delete-node')));
    await settle(tester);
    expect(e4.children.map((n) => n.san), ['e5']);
  });

  testWidgets('engine settings live on the main screen; MultiPV 1–6', (tester) async {
    phone(tester);
    final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: '{"matches":[]}'));
    await tester.pumpWidget(h.app);
    h.controller.loadFen(evansFen);
    await pumpUntil(tester, () => h.controller.engineLines.length == 3);

    await tester.tap(find.byKey(const Key('engine-settings')));
    await settle(tester);
    await tester.tap(find.byKey(const Key('preset-custom')));
    await settle(tester);
    final slider = find.descendant(of: find.byKey(const Key('multipv-slider')), matching: find.byType(Slider));
    expect(tester.widget<Slider>(slider).max, 6);
    expect(tester.widget<Slider>(slider).min, 1);
    await tester.drag(slider, const Offset(600, 0));
    await tester.pump();
    expect(h.settings.customConfig.multiPv, 6);
    Navigator.of(tester.element(slider)).pop();
    await settle(tester);
    await pumpUntil(tester, () => h.transport.sent.contains('setoption name MultiPV value 6'));

    // Engine off: no lines, no analysis.
    await tester.tap(find.byKey(const Key('engine-toggle')));
    await tester.pump();
    expect(h.controller.engineOn, isFalse);
    expect(find.text('+0,25'), findsNothing);
    expect(find.text('Движок выключен'), findsOneWidget);
  });

  for (final (name, size, dpr) in [
    ('small phone', const Size(720, 1480), 2.0),
    ('tablet landscape', const Size(2560, 1600), 2.0),
  ]) {
    testWidgets('layout has no overflow on $name (board, sheets, settings)', (tester) async {
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = dpr;
      addTearDown(tester.view.reset);

      final h = _Harness(fakeLlm: FakeLlmProvider(jsonResponse: jsonEncode(_llmAnswer)));
      await tester.pumpWidget(h.app);
      await tester.pump();

      await tester.tap(find.byKey(const Key('menu')));
      await settle(tester);
      await tester.tap(find.byKey(const Key('load-position-menu')));
      await settle(tester);
      await tester.enterText(find.byKey(const Key('fen-field')), '1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. b4');
      await tester.tap(find.byKey(const Key('load-position')));
      await settle(tester);
      expect(h.controller.tree.mainline().length, 7);
      expect(h.controller.current.san, 'b4');

      await openSearch(tester);
      expect(find.byKey(const Key('query-field')), findsOneWidget);
      await tester.tap(find.byKey(const Key('close-search')));
      await settle(tester);

      await tester.tap(find.byKey(const Key('engine-settings')));
      await settle(tester);
      await tester.tap(find.byKey(const Key('preset-custom')));
      await settle(tester);
      expect(h.settings.preset, EnginePreset.custom);
      Navigator.of(tester.element(find.byKey(const Key('preset-custom')))).pop();
      await settle(tester);

      await tester.tap(find.byKey(const Key('menu')));
      await settle(tester);
      await tester.tap(find.byKey(const Key('settings-menu')));
      await settle(tester);
      expect(find.byType(SettingsScreen), findsOneWidget);
      await tester.tap(find.text('Gemini'));
      await settle(tester);
      await tester.drag(find.byType(Scrollable).first, const Offset(0, -3000));
      await settle(tester);
      expect(find.byKey(const Key('lichess-save')), findsOneWidget);
    });
  }
}
