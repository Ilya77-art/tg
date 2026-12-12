import 'dart:io';

import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/search/why_not.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/matching_fixtures.dart';

/// After 4. Nxe5 in [evansFen].
final _afterNxe5 = Chess.fromSetup(Setup.parseFen(evansFen)).play(Move.parse('f3e5')!).fen;

List<String> _lines(String fen) {
  if (fen == evansFen) {
    return const [
      'info depth 16 multipv 1 score cp 25 wdl 120 820 60 pv e1g1 g8f6 d2d3 d7d6',
      'info depth 16 multipv 2 score cp 5 wdl 90 830 80 pv b2b4 c5b4 c2c3 b4a5 d2d4',
    ];
  }
  if (fen == _afterNxe5) {
    // Black to move: the knight is simply taken.
    return const [
      'info depth 16 multipv 1 score cp 150 pv c6e5 d2d4 c5d4',
      'info depth 16 multipv 2 score cp -20 pv d7d6 e5f3',
    ];
  }
  return const [];
}

Future<(AnalysisController, FakeUciTransport)> _controller({bool engineOn = false}) async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(LlmMode.off);
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 2, depth: 16, threads: 1, hashMb: 16);
  await settings.setEngineEnabled(engineOn);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(settings: settings, keyStore: MemoryKeyStore(), models: models);
  final transport = FakeUciTransport(
    infoLinesFor: _lines,
    searchLinesFor: (fen, moves) => switch (moves.first) {
      'f3e5' => const ['info depth 16 multipv 1 score cp -150 pv f3e5 c6e5 d2d4 c5d4'],
      final m => ['info depth 16 multipv 1 score cp 0 pv $m'],
    },
  );
  final c = AnalysisController(
    engine: StockfishService(transport),
    settings: settings,
    llm: llm,
    runner: inlineRunner,
    session: MemoryKvStore(),
  );
  return (c, transport);
}

Future<void> _settle(AnalysisController c) async {
  for (var i = 0; i < 200 && (c.analysing || c.searching); i++) {
    await Future<void>.delayed(const Duration(milliseconds: 5));
  }
}

void main() {
  test('questions about a move are recognised; other queries are not', () {
    String? q(String text) => AnalysisController.whyNotMoveIn(text, evansFen);
    expect(q('почему нельзя Nxe5?'), 'f3e5');
    expect(q('А почему нельзя 4. Кxe5'), 'f3e5');
    expect(q('а если Сxf7+'), 'c4f7');
    expect(q('что если b4'), 'b2b4');
    expect(q('почему не рокировка?'), 'e1h1');
    expect(q('почему нельзя взять на e5'), 'f3e5');
    expect(q('почему нельзя бить на f7'), 'c4f7');
    expect(q('почему не Qh5'), isNull, reason: 'illegal here');
    expect(q('жертва фигуры'), isNull);
    expect(q('почему нельзя атаковать короля'), isNull);
  });

  test('«почему нельзя Nxe5?» refutes the move and explains it instead of a search', () async {
    final (c, transport) = await _controller();
    c.loadFen(evansFen);
    final steps = <int>{};
    c.addListener(() {
      if (c.searchStep != null) steps.add(c.searchStep!);
    });
    await c.search('почему нельзя Nxe5?');
    expect(c.searchError, isNull);
    final r = c.whyNotResult!;
    expect(r.verdict, WhyNotVerdict.mistake);
    expect(r.lossCp, 175);
    expect(r.headline, '4. Nxe5? — ошибка: хуже 4. O-O на 1,8');
    expect(r.refutation, startsWith('4... Nxe5'));
    expect(r.reasons.first.kind, 'hanging');
    expect(transport.searched, [
      ['f3e5'],
    ]);
    expect(c.outcome, isNull, reason: 'no idea search ran');
    expect(c.showsResults, isTrue);
    expect(c.reading, 'опровергнуть ход 4. Nxe5');
    expect(c.searchSteps, AnalysisController.whyNotSteps);
    expect(steps, containsAll([0, 1]));

    c.openWhyNot();
    expect(c.previewLine!.uci.take(2), ['f3e5', 'c6e5']);
    expect(c.previewNextMove, 'c6e5', reason: 'the board shows the refutation as the next move');
    expect(c.previewKeySquares.map((k) => k.square), [Square.e5], reason: 'the knight left to be taken');
    c.openWhyNot(best: true);
    expect(c.previewLine!.uci.first, 'e1g1');

    c.closeResults();
    expect(c.whyNotResult, isNull);
    expect(c.showsResults, isFalse);
    c.dispose();
  });

  test('a move of the game is explained from the position before it', () async {
    final (c, _) = await _controller();
    c.loadFen(evansFen);
    expect(c.playMove(Move.parse('f3e5')!), isTrue);
    final node = c.current;
    await c.whyNotNode(node);
    expect(c.fen, evansFen, reason: 'the board goes back to before the move');
    expect(c.whyNotResult!.san, 'Nxe5');
    expect(c.query, 'почему не 4. Nxe5?');
    // Moving on drops the answer.
    c.forward();
    expect(c.whyNotResult, isNull);
    c.dispose();
  });

  test('a clearly worse move played on the board is offered for «почему?»', () async {
    final (c, _) = await _controller(engineOn: true);
    c.loadFen(evansFen);
    await _settle(c);
    expect(c.engineLines.first.depth, 16);
    expect(c.whyNotOffer, isNull);
    c.playMove(Move.parse('f3e5')!);
    await _settle(c);
    final offer = c.whyNotOffer!;
    expect(offer.node.san, 'Nxe5');
    expect(offer.lossCp, 175);

    // The best move is not offered.
    c.back();
    await _settle(c);
    c.playMove(Move.parse('e1g1')!);
    await _settle(c);
    expect(c.whyNotOffer, isNull);
    c.dispose();
  });
}
