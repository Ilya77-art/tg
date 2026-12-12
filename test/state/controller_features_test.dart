import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/engine/uci_parser.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/matching/scenario_matcher_service.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/search/targeted_search.dart';
import 'package:chess_lens/core/search/move_facts.dart';
import 'package:chess_lens/core/search/search_plan.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/fake_llm_provider.dart';
import '../matching/matching_fixtures.dart';

List<String> _lines(String fen) {
  if (fen == evansFen) {
    return const [
      'info depth 16 multipv 1 score cp 25 wdl 120 820 60 pv e1g1 g8f6 d2d3 d7d6',
      'info depth 16 multipv 2 score cp 5 wdl 90 830 80 pv b2b4 c5b4 c2c3 b4a5 d2d4',
      'info depth 16 multipv 3 score cp 0 pv d2d3 g8f6 c2c3 d7d6',
    ];
  }
  return const [];
}

Future<(AnalysisController, FakeUciTransport, MemoryKvStore)> _controller({
  MemoryKvStore? session,
  int f7Cp = -230,
  FakeLlmProvider? model,
}) async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(model == null ? LlmMode.off : (model.isLocal ? LlmMode.localQwen : LlmMode.gemini));
  await settings.setReasoningModel('');
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 3, depth: 16, threads: 1, hashMb: 16);
  await settings.setEngineEnabled(false);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(
    settings: settings,
    keyStore: MemoryKeyStore('k'),
    models: models,
    geminiFactory: (_) => model!,
    localFactory: (_) => model!,
    reasoningFactory: (_) => model!,
  );
  final transport = FakeUciTransport(
    infoLinesFor: _lines,
    // Bxf7+ loses the bishop for a pawn; Nxe5 is roughly as bad.
    searchLinesFor: (fen, moves) => [
      for (var i = 0; i < moves.length; i++)
        switch (moves[i]) {
          'c4f7' => 'info depth 14 multipv ${i + 1} score cp $f7Cp pv c4f7 e8f7 f3e5 c6e5 d1h5 g7g6 h5e5',
          'f3e5' => 'info depth 14 multipv ${i + 1} score cp -150 pv f3e5 c6e5 d2d4 c5d4 d1d4',
          // Other root moves mostly hang something.
          final m => 'info depth 14 multipv ${i + 1} score cp ${-320 - 10 * i} pv $m',
        },
    ],
  );
  final store = session ?? MemoryKvStore();
  final c = AnalysisController(
    engine: StockfishService(transport),
    settings: settings,
    llm: llm,
    runner: inlineRunner,
    session: store,
  );
  return (c, transport, store);
}

void main() {
  group('UCI', () {
    test('WDL is read and turned to White\'s point of view', () {
      final w = UciParser.parseInfo('info depth 20 multipv 1 score cp 30 wdl 300 600 100 pv e2e4', whiteToMove: true)!;
      expect(w.wdl, const Wdl(300, 600, 100));
      final b = UciParser.parseInfo('info depth 20 multipv 1 score cp 30 wdl 300 600 100 pv e7e5', whiteToMove: false)!;
      expect(b.wdl, const Wdl(100, 600, 300));
      expect(const Wdl(300, 600, 100).percent, (30, 60, 10));
      expect(const Wdl(1, 1, 1).percent.$1 + const Wdl(1, 1, 1).percent.$2 + const Wdl(1, 1, 1).percent.$3, 100);
    });

    test('searchmoves restricts the root moves', () {
      const c = EngineConfig(threads: 1, hashMb: 16, multiPv: 2, depth: 12, searchMoves: ['b2b4', 'c4f7']);
      expect(c.goCommand, 'go depth 12 searchmoves b2b4 c4f7');
      expect(c, isNot(c.copyWith(searchMoves: const [])));
    });
  });

  group('SearchPlanner', () {
    final sanToUci = {'Bxf7+': 'c4f7', 'b4': 'b2b4', 'O-O': 'e1g1', 'Qxd8+': 'd1d8'};

    test('the model restates the query; moves only from the legal list', () {
      final schema = SearchPlanner.schema(sanToUci.keys.toList());
      final props = schema['properties']! as Map;
      expect((props['meaning']! as Map)['type'], 'string');
      expect(((props['candidate_moves']! as Map)['items']! as Map)['enum'], sanToUci.keys.toList());
      expect(SearchPlanner.system(compact: true), contains('meaning'));
    });

    test('every theme word is read back by the rules as that theme', () {
      for (final t in SearchPlanner.themes.where((t) => t != Intents.equal)) {
        final read = QueryIntentParser.parse(SearchPlanner.labelOf(t));
        expect(read.any((i) => i.id == t && !i.negated), isTrue, reason: '$t ← «${SearchPlanner.labelOf(t)}»');
      }
    });

    test('parse reads the restatement with the rule parser, and the moves', () {
      final p = SearchPlanner.parse(
        'ok {"meaning":"размен ферзей, эндшпиль","avoid":"жертва, острая игра","file":"",'
        '"candidate_moves":["1. b4","Bxf7","Nf9"]}',
        sanToUci,
      );
      expect(p.themes, containsAll([Intents.queensTraded, Intents.endgame]));
      expect(p.avoid, containsAll([Intents.sacrifice, Intents.sharp]));
      expect(p.meaning, 'размен ферзей, эндшпиль');
      expect(p.file, isNull);
      expect(p.moves, ['b2b4', 'c4f7']);
    });

    test('a negation inside the restatement is something to avoid; a file comes along', () {
      final p = SearchPlanner.parse(
        '{"meaning":"без размена ферзей, вскрытие линии e","avoid":"","file":"","candidate_moves":[]}',
        sanToUci,
      );
      expect(p.themes, contains(Intents.queensKept));
      expect(p.file, 'e');
    });

    test('older answers with theme lists still work', () {
      final p = SearchPlanner.parse(
        '{"themes":["размен ферзей","fork"],"avoid":["жертва"],"candidate_moves":[]}',
        sanToUci,
      );
      expect(p.themes, containsAll([Intents.queensTraded, Intents.fork]));
      expect(p.avoid, [Intents.sacrifice]);
    });

    test('broken output is a FormatException', () {
      expect(() => SearchPlanner.parse('no json here', sanToUci), throwsFormatException);
    });

    test("the model's themes only widen an understood query and never contradict it", () {
      final rules = QueryIntentParser.parse('спокойная игра');
      final merged = SearchPlanner.merge(rules, [Intents.pawnSacrifice, Intents.castles], const [], null);
      expect(merged.map((i) => i.id), isNot(contains(Intents.pawnSacrifice)));
      final castles = merged.firstWhere((i) => i.id == Intents.castles);
      expect(castles.weight, 0.5);
      expect(SearchPlan(intents: merged).hard.map((i) => i.id), isNot(contains(Intents.castles)));
    });

    test("a model-only reading needs one of the model's themes, not all", () async {
      final p = await SearchPlanner.plan(
        query: 'убрать королев с доски',
        context: const PositionFeatureExtractor().context(evansFen),
        moves: MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(evansFen))),
        provider: FakeLlmProvider(
          jsonResponse: '{"meaning":"размен ферзей, жертва фигуры","avoid":"","file":"","candidate_moves":["O-O"]}',
        ),
      );
      expect(p.meaning, 'размен ферзей, жертва фигуры');
      expect(p.llmMoves, ['e1g1']);
      expect(p.hard, isEmpty);
      expect(p.alternatives.map((i) => i.id), containsAll([Intents.queensTraded, Intents.pieceSacrifice]));
    });

    test('a model reading next to an understood query only widens it', () async {
      final p = await SearchPlanner.plan(
        query: 'жертва фигуры',
        context: const PositionFeatureExtractor().context(evansFen),
        moves: MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(evansFen))),
        provider: FakeLlmProvider(
          jsonResponse: '{"meaning":"атака на короля","avoid":"","file":"","candidate_moves":[]}',
        ),
      );
      expect(p.hard.map((i) => i.id), [Intents.pieceSacrifice]);
      expect(p.alternatives, isEmpty);
    });

    test('an on-device model is asked for the meaning alone, without the moves', () async {
      final model = FakeLlmProvider(isLocal: true, jsonResponse: '{"meaning":"размен ферзей","avoid":"","file":""}');
      final p = await SearchPlanner.plan(
        query: 'убрать королев с доски',
        context: const PositionFeatureExtractor().context(evansFen),
        moves: MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(evansFen))),
        provider: model,
      );
      expect(model.lastUser, 'Запрос: «убрать королев с доски»');
      expect(model.lastUser, isNot(contains('legal_moves')));
      expect((model.lastSchema!['properties']! as Map).keys, isNot(contains('candidate_moves')));
      expect(p.fromLlm, isTrue);
      expect(p.llmMoves, isEmpty);
      expect(p.alternatives.map((i) => i.id), [Intents.queensTraded]);
      // Every example of the short prompt is read back as JSON.
      for (final m in RegExp(r'→ (\{.*\})').allMatches(SearchPlanner.meaningSystem())) {
        expect(SearchPlanner.parse(m.group(1)!, const {}).themes, isNotEmpty, reason: m.group(1));
      }
    });

    test('a file counts only when the query names one', () async {
      Future<SearchPlan> ask(String query) => SearchPlanner.plan(
        query: query,
        context: const PositionFeatureExtractor().context(evansFen),
        moves: MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(evansFen))),
        provider: FakeLlmProvider(
          isLocal: true,
          jsonResponse: '{"meaning":"вскрытие линий","avoid":"","file":"g"}',
        ),
      );
      final vague = await ask('пустить ладьи в дело');
      expect(vague.intents.map((i) => i.id), contains(Intents.fileOpened));
      expect(vague.intents.where((i) => i.id == Intents.openFile), isEmpty);
      final named = await ask('пустить ладьи по линии g');
      final open = named.intents.where((i) => i.id == Intents.openFile && !i.negated).toList();
      expect(open.map((i) => i.arg), contains('g'));
    });

    test('the full prompt (cloud) ends with the query, after the move notes', () {
      final facts = MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(evansFen)));
      final u = SearchPlanner.user(
        query: 'убрать королев с доски',
        context: const PositionFeatureExtractor().context(evansFen),
        moves: facts,
        compact: false,
      );
      expect(u.trim().split('\n').last, 'Запрос ещё раз: «убрать королев с доски»');
      expect(SearchPlanner.system(compact: false), contains('не переписывай их в meaning'));
    });

    test('a rook for a minor piece is the exchange, not a rook trade', () {
      for (final q in ['обменять ладью на коня', 'поменять ладью на слона', 'trade a rook for a knight']) {
        expect(QueryIntentParser.parse(q).map((i) => i.id), [Intents.exchangeSacrifice], reason: q);
      }
      expect(QueryIntentParser.parse('разменять ладьи').map((i) => i.id), [Intents.rookTrade]);
    });

    test('colloquial queens: «поменять королев» is a queen trade', () {
      expect(QueryIntentParser.parse('поменять королев').map((i) => i.id), [Intents.queensTraded]);
      expect(QueryIntentParser.parse('атака на королевском фланге').map((i) => i.id), isNot(contains(Intents.queensTraded)));
    });

    test('for a query the rules did not understand the model decides', () {
      final rules = QueryIntentParser.parse('убрать королев с доски');
      final merged = SearchPlanner.merge(rules, [Intents.queensTraded], [Intents.sharp], null);
      final hard = SearchPlan(intents: merged).hard;
      expect(hard.map((i) => i.id), contains(Intents.queensTraded));
      expect(merged.firstWhere((i) => i.id == Intents.sharp).negated, isTrue);
    });
  });

  group('targeted search with a scripted engine', () {
    test('a piece sacrifice is looked for with searchmoves and found', () async {
      final (c, transport, _) = await _controller();
      c.loadFen(evansFen);
      final percents = <int>[];
      c.addListener(() {
        final p = c.searchPercent;
        if (p != null) percents.add(p);
      });
      await c.search('жертва фигуры');
      expect(c.searchError, isNull);
      expect(transport.searched, isNotEmpty, reason: 'root moves were examined with searchmoves');
      expect(transport.searched.first, contains('c4f7'));
      final o = c.outcome!;
      expect(o.examined, contains('Bxf7+'));
      expect(o.exact, isTrue);
      final shown = [for (final m in o.matches) c.profileFor(m.lineId)!.movesSan];
      expect(shown.first, startsWith('4. Bxf7+'), reason: '$shown');
      for (var i = 1; i < percents.length; i++) {
        expect(percents[i], greaterThanOrEqualTo(percents[i - 1]));
      }
      expect(c.searchPercent, isNull, reason: 'no percent once done');
      c.dispose();
    });

    test('exact lines too poor to show give way to the closest ones', () async {
      // Bxf7+ now drops almost four pawns: the lines that sacrifice the
      // b-pawn and then the bishop contain both asked-for themes but rank
      // below what is shown. The gambit itself (4. b4 Bxb4 5. c3) is shown,
      // marked as not exact, instead of an empty result.
      final (c, _, _) = await _controller(f7Cp: -360);
      c.loadFen(evansFen);
      await c.search('жертва пешки за инициативу');
      final o = c.outcome!;
      final hard = SearchPlan(intents: o.intents).hard;
      expect(c.profiles.where((p) => TargetedSearch.isExact(hard, p)), isNotEmpty);
      expect(o.exact, isFalse);
      expect(o.matches, isNotEmpty);
      expect(c.profileFor(o.matches.first.lineId)!.movesSan, startsWith('4. b4 Bxb4 5. c3'));
      c.dispose();
    });

    test('the model sees what Stockfish found and its picks are checked too', () async {
      final model = FakeLlmProvider(
        jsonFor: (schema, user) {
          final keys = (schema['properties']! as Map).keys.toSet();
          if (keys.contains('matches')) return '{"matches":[]}';
          if (keys.contains('meaning')) {
            return '{"meaning":"","avoid":"","file":"","candidate_moves":[]}';
          }
          // The second word: a move already tried, an illegal one and d4.
          return '{"candidate_moves":["O-O","Ke2??","d4"]}';
        },
      );
      final (c, transport, _) = await _controller(model: model);
      c.loadFen(evansFen);
      // No move here gives up the queen: the selector has nothing to add.
      await c.search('жертва ферзя');
      final calls = model.jsonCalls.where((k) {
        final keys = (k.schema['properties']! as Map).keys;
        return keys.length == 1 && keys.contains('candidate_moves');
      }).toList();
      expect(calls, hasLength(1), reason: 'nothing found: the model is asked again');
      final told = calls.single.user;
      expect(told, contains('Ищем: жертва ферзя'));
      expect(told, contains('O-O — не хуже лучшего — нашлось: ничего из запроса; нет: жертва ферзя'));
      expect(told, contains('b4 — хуже лучшего на 0.2'));
      // Only moves not yet tried are offered.
      final offered = ((calls.single.schema['properties']! as Map)['candidate_moves']! as Map)['items']! as Map;
      expect(offered['enum'], isNot(contains('O-O')));
      expect(offered['enum'], contains('d4'));
      // d4 is searched with searchmoves.
      expect(transport.searched.last, ['d2d4']);
      expect(c.outcome!.rethought, ['d4']);
      expect(c.outcome!.examined, contains('d4'));
      c.dispose();
    });

    test("the cards are shown at once; the model's titles replace them when ready", () async {
      var firstId = 0;
      final model = _GatedModel(
        isLocal: true,
        jsonFor: (schema, user) {
          final keys = (schema['properties']! as Map).keys.toSet();
          if (keys.contains('matches')) {
            return jsonEncode({
              'matches': [
                {
                  'line_id': firstId,
                  'relevance_score': 95,
                  'title': 'Удар по пункту f7 ради атаки',
                  'explanation': 'Белые отдают слона, чтобы выманить короля в центр.',
                },
              ],
            });
          }
          return '{"meaning":"","avoid":"","file":"","candidate_moves":[]}';
        },
      );
      final (c, _, _) = await _controller(model: model);
      c.loadFen(evansFen);
      final done = c.search('жертва фигуры');
      for (var i = 0; i < 200 && !c.refining; i++) {
        await Future<void>.delayed(Duration.zero);
      }
      expect(c.refining, isTrue, reason: 'the model is still writing');
      expect(c.searching, isFalse, reason: 'the progress card gives way to the cards');
      final draft = c.outcome!;
      expect(draft.matches, isNotEmpty);
      expect(draft.providerName, ScenarioMatcherService.heuristicProviderName);
      expect(draft.examined, contains('Bxf7+'), reason: 'the draft carries what Stockfish examined');
      firstId = draft.matches.first.lineId;
      model.gate.complete();
      await done;
      expect(c.refining, isFalse);
      expect(c.outcome!.providerName, model.name);
      expect(c.outcome!.matches.first.title, 'Удар по пункту f7 ради атаки');
      expect(c.outcome!.examined, contains('Bxf7+'));

      // A new search drops the refinement of the old one.
      final gated = _GatedModel(isLocal: true, jsonFor: model.jsonFor);
      final (c2, _, _) = await _controller(model: gated);
      c2.loadFen(evansFen);
      unawaited(c2.search('жертва фигуры'));
      for (var i = 0; i < 200 && !c2.refining; i++) {
        await Future<void>.delayed(Duration.zero);
      }
      expect(c2.refining, isTrue);
      c2.cancelSearch();
      expect(c2.refining, isFalse);
      expect(c2.outcome, isNotNull, reason: 'the quick ranking stays');
      gated.gate.complete();
      c.dispose();
      c2.dispose();
    });

    test('a search in the position under analysis takes that analysis over', () async {
      final (c, transport, _) = await _controller();
      c.loadFen(evansFen);
      transport.holdSearch = true;
      unawaited(c.analyse());
      for (var i = 0; i < 20; i++) {
        await Future<void>.delayed(Duration.zero);
      }
      expect(c.analysing, isTrue);
      transport.holdSearch = false;
      final done = c.search('жертва фигуры');
      for (var i = 0; i < 20; i++) {
        await Future<void>.delayed(Duration.zero);
      }
      expect(transport.sent, isNot(contains('stop')), reason: 'the running analysis is not started over');
      transport.finish();
      await done;
      expect(c.searchError, isNull);
      expect(c.outcome!.examined, contains('Bxf7+'));
      final plain = transport.sent.where((s) => s.startsWith('go') && !s.contains('searchmoves'));
      expect(plain, hasLength(1), reason: '${transport.sent}');
      c.dispose();
    });

    test('an on-device model only restates the query: no second round', () async {
      final model = FakeLlmProvider(
        isLocal: true,
        jsonFor: (schema, user) {
          final keys = (schema['properties']! as Map).keys.toSet();
          if (keys.contains('matches')) return '{"matches":[]}';
          if (keys.contains('meaning')) return '{"meaning":"","avoid":"","file":""}';
          return '{"candidate_moves":["d4"]}';
        },
      );
      final (c, _, _) = await _controller(model: model);
      c.loadFen(evansFen);
      await c.search('жертва ферзя');
      final kinds = [for (final k in model.jsonCalls) (k.schema['properties']! as Map).keys.toSet()];
      expect(kinds.first, {'meaning', 'avoid', 'file'});
      expect(kinds.where((k) => k.length == 1 && k.contains('candidate_moves')), isEmpty);
      expect(c.outcome!.rethought, isEmpty);
      c.dispose();
    });

    test('without a model the search widens by the facts alone', () async {
      final (c, _, _) = await _controller();
      c.loadFen(evansFen);
      await c.search('жертва фигуры');
      expect(c.outcome!.rethought, isEmpty);
      c.dispose();
    });

    test('an idea no line contains is reported as "no exact match"', () async {
      final (c, _, _) = await _controller();
      c.loadFen(evansFen);
      await c.search('вечный шах');
      final o = c.outcome!;
      expect(o.exact, isFalse);
      c.dispose();
    });
  });

  group('session and undo', () {
    test('game, position, side and results survive a restart', () async {
      final (c, _, store) = await _controller();
      c.loadPgn('[White "A"]\n[Black "B"]\n\n1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 *');
      c.back();
      c.flip();
      await c.saveSession();
      c.dispose();

      final (d, _, _) = await _controller(session: store);
      await d.restoreSession();
      expect(d.gameLabel, startsWith('A – B'));
      expect(d.current.san, 'Bc4');
      expect(d.flipped, isTrue);
      d.dispose();
    });

    test('search results are restored for the same position', () async {
      final (c, _, store) = await _controller();
      c.loadFen(evansFen);
      await c.search('жертва фигуры');
      final ids = c.outcome!.matches.map((m) => m.lineId).toList();
      await c.saveSession();
      c.dispose();

      final (d, _, _) = await _controller(session: store);
      await d.restoreSession();
      expect(d.showsResults, isTrue);
      expect(d.outcome!.matches.map((m) => m.lineId), ids);
      expect(d.outcome!.exact, isTrue);
      expect(d.profileFor(ids.first), isNotNull);
      d.dispose();
    });

    test('a damaged session is ignored', () async {
      final store = MemoryKvStore();
      await store.setString('session_v1', '{"pgn": 5');
      final (c, _, _) = await _controller(session: store);
      await c.restoreSession();
      expect(c.hasMoves, isFalse);
      c.dispose();
    });

    test('a pasted FEN or PGN starts a completely new analysis', () async {
      final (c, transport, _) = await _controller();
      c.setEngineOn(true);
      c.loadFen(evansFen);
      await c.analyse();
      await c.search('жертва фигуры');
      expect(c.outcome, isNotNull);
      expect(c.shownWdl, isNotNull);
      final goes = transport.sent.where((x) => x.startsWith('go ')).length;

      // The same position again: searched anew, after a new game for Stockfish.
      expect(c.startNewAnalysis(evansFen), isNull);
      expect(c.outcome, isNull);
      expect(c.query, isEmpty);
      expect(c.scope, SearchScope.engine);
      expect(c.chancesHeld, isFalse, reason: 'no chances of the previous analysis on screen');
      await c.analyse();
      for (var i = 0; i < 20 && c.analysing; i++) {
        await Future<void>.delayed(const Duration(milliseconds: 10));
      }
      final sent = transport.sent;
      final newGame = sent.lastIndexOf('ucinewgame');
      expect(newGame, greaterThanOrEqualTo(0));
      expect(sent.skip(newGame).where((x) => x.startsWith('go ')), isNotEmpty, reason: 'not answered from memory');
      expect(sent.where((x) => x.startsWith('go ')).length, greaterThan(goes));
      expect(c.engineLines, isNotEmpty);

      // A game: it opens at its end; the previous one comes back with «Отменить».
      expect(c.startNewAnalysis('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 *'), isNull);
      expect(c.current.san, 'Bc5');
      expect(c.startNewAnalysis('[Event "x"]\n\n1. d4 d5 *'), isNull);
      expect(c.undoLabel, 'Начат новый анализ');
      c.undo();
      expect(c.tree.toPgn(), contains('Bc5'));

      // A board without the rest of the FEN is still a FEN.
      expect(c.startNewAnalysis('8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8'), isNull);
      expect(c.fen, startsWith('8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8 w'));
      // No white king.
      expect(c.startNewAnalysis('rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQ1BNR w kq - 0 1'), startsWith('Некорректный FEN'));
      expect(c.fen, startsWith('8/R4pk1'), reason: 'a failed paste changes nothing');
      expect(c.startNewAnalysis('просто текст'), 'Не похоже ни на FEN, ни на PGN');
      // A main line move that cannot be played is named, not cut off silently.
      expect(
        c.startNewAnalysis('1. e4 e5 2. Nf3 Nc6 3. Bb5 Qxe4 *'),
        'Ход 3... Qxe4 невозможен в этой позиции — проверьте PGN',
      );
      // A bad move in a side line only drops that line.
      expect(c.startNewAnalysis('1. e4 e5 (1... Qxe4) 2. Nf3 *'), isNull);
      expect(c.current.san, 'Nf3');
      expect(c.startNewAnalysis('  '), 'Вставьте FEN или PGN');
      c.dispose();
    });

    test('a deleted branch and a replaced game can be brought back', () async {
      final (c, _, _) = await _controller();
      c.loadPgn('1. e4 e5 2. Nf3 (2. f4 exf4) 2... Nc6 *');
      expect(c.undoLabel, isNull);
      final serial = c.undoSerial;
      final f4 = c.tree.root.children.first.children.first.children[1];
      expect(f4.san, 'f4');
      c.deleteFrom(f4);
      expect(c.undoSerial, serial + 1);
      expect(c.undoLabel, 'Ветка удалена');
      expect(c.tree.toPgn(), isNot(contains('f4')));
      c.undo();
      expect(c.tree.toPgn(), contains('f4'));
      expect(c.undoLabel, isNull);

      c.loadPgn('1. d4 d5 *');
      expect(c.undoLabel, 'Загружена партия');
      c.undo();
      expect(c.tree.toPgn(), contains('e4'));
      c.dispose();
    });
  });
}

/// Holds the ranking answer back until [gate] opens, like an on-device
/// model that takes a minute.
class _GatedModel extends FakeLlmProvider {
  _GatedModel({super.jsonFor, super.isLocal});

  final gate = Completer<void>();

  @override
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  }) async {
    if ((schema['properties']! as Map).containsKey('matches')) await gate.future;
    return super.generateJson(system: system, user: user, schema: schema, maxTokens: maxTokens, cancel: cancel);
  }
}
