import 'dart:io';

import 'package:chess_lens/core/engine/engine_models.dart';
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

void main() {
  test('with the engine on the chances never disappear: derived without WDL, held between positions', () async {
    final settings = AppSettings(store: MemoryKvStore(), cores: 2);
    await settings.setLlmMode(LlmMode.off);
    await settings.setPreset(EnginePreset.custom);
    await settings.setCustom(multiPv: 1, depth: 12, threads: 1, hashMb: 16);
    await settings.setGameReview(false);
    // No `wdl` in the engine output (like the lichess cloud). Scores are
    // the side to move's: Black is better after 1. e4, White after 1... e5.
    final transport = FakeUciTransport(
      infoLinesFor: (fen) => [
        fen.contains(' b ')
            ? 'info depth 12 multipv 1 score cp 40 pv e7e5'
            : 'info depth 12 multipv 1 score cp 60 pv d2d4',
      ],
    );
    final c = AnalysisController(
      engine: StockfishService(transport),
      settings: settings,
      llm: LlmRegistry(
        settings: settings,
        keyStore: MemoryKeyStore(),
        models: ModelManager(ModelDownloader(directory: () async => Directory.systemTemp)),
      ),
      runner: inlineRunner,
      session: MemoryKvStore(),
    );
    addTearDown(c.dispose);
    expect(c.loadPgn('1. e4 e5 2. Nf3 *'), isNull);
    c.goTo(c.tree.mainline()[0]);
    await c.analyse();
    final first = c.shownWdl;
    expect(first, isNotNull, reason: 'worked out from the evaluation');
    expect(first!.loss, greaterThan(first.win), reason: '−0,40: Black is better');
    expect(c.chancesHeld, isFalse);

    // Right after the move the new position has no lines yet: the previous
    // chances stay (dimmed), and so does the bar.
    c.goTo(c.tree.mainline()[1]);
    expect(c.engineLines, isEmpty);
    expect(c.shownWdl, first);
    expect(c.chancesHeld, isTrue);
    expect(c.shownEvaluation, const EngineScore.cp(-40));
    await c.analyse();
    expect(c.shownWdl, isNot(first));
    expect(c.shownWdl!.win, greaterThan(c.shownWdl!.loss));
    expect(c.chancesHeld, isFalse);

    // Off: nothing to show.
    c.setEngineOn(false);
    expect(c.shownWdl, isNull);
  });

  test('a finished game shows its result, not the chances of the position before', () async {
    final settings = AppSettings(store: MemoryKvStore(), cores: 2);
    await settings.setLlmMode(LlmMode.off);
    await settings.setPreset(EnginePreset.custom);
    await settings.setCustom(multiPv: 1, depth: 12, threads: 1, hashMb: 16);
    await settings.setGameReview(false);
    final transport = FakeUciTransport(infoLinesFor: (fen) => ['info depth 12 multipv 1 score mate 1 pv h5f7']);
    final c = AnalysisController(
      engine: StockfishService(transport),
      settings: settings,
      llm: LlmRegistry(
        settings: settings,
        keyStore: MemoryKeyStore(),
        models: ModelManager(ModelDownloader(directory: () async => Directory.systemTemp)),
      ),
      runner: inlineRunner,
      session: MemoryKvStore(),
    );
    addTearDown(c.dispose);
    expect(c.loadPgn('1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# *'), isNull);
    final line = c.tree.mainline();
    c.goTo(line[line.length - 2]);
    await c.analyse();
    expect(c.shownWdl, isNotNull);
    c.goTo(line.last);
    await c.analyse();
    expect(c.gameOver?.text, 'Мат · белые выиграли');
    expect(c.shownWdl!.percent, (100, 0, 0));
    expect(c.chancesHeld, isFalse);
    expect(c.shownEvaluation!.winningChances, 1);
    // Shown with the engine off as well: it is the rules, not a search.
    c.setEngineOn(false);
    expect(c.shownWdl!.percent, (100, 0, 0));

    expect(AnalysisController.gameOverOf('7k/5Q2/6K1/8/8/8/8/8 b - - 0 1')?.wdl.percent, (
      0,
      100,
      0,
    ), reason: 'stalemate');
    expect(AnalysisController.gameOverOf('8/8/4k3/8/8/3NK3/8/8 w - - 0 1')?.wdl.percent, (
      0,
      100,
      0,
    ), reason: 'K+N v K');
    expect(AnalysisController.gameOverOf('6rk/6pp/8/8/8/8/5PPP/6KR w - - 0 1'), isNull);
  });
}
