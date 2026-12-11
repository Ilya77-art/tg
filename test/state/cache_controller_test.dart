import 'dart:io';

import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/position_cache.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';

List<String> _lines(String fen) {
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final moves = [
    for (final e in pos.legalMoves.entries)
      for (final to in e.value.squares) NormalMove(from: e.key, to: to).uci,
  ]..sort();
  return [for (var i = 0; i < 3; i++) 'info depth 16 multipv ${i + 1} score cp ${20 - 10 * i} pv ${moves[i]}'];
}

void main() {
  test('a transposition is answered from the Zobrist cache and marked so', () async {
    final settings = AppSettings(store: MemoryKvStore(), cores: 2);
    await settings.setLlmMode(LlmMode.off);
    await settings.setPreset(EnginePreset.custom);
    await settings.setCustom(multiPv: 3, depth: 16, threads: 1, hashMb: 16);
    await settings.setEngineEnabled(false);
    final transport = FakeUciTransport(infoLinesFor: _lines);
    final cache = PositionCache();
    final c = AnalysisController(
      engine: StockfishService(transport, cache: cache),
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
    int goes() => transport.sent.where((s) => s.startsWith('go ')).length;

    expect(c.loadPgn('1. Nf3 Nf6 2. g3 g6 *'), isNull);
    c.goTo(c.tree.mainline().last);
    await c.analyse();
    expect(c.engineLines, hasLength(3));
    expect(c.linesFromCache, isFalse);
    expect(goes(), 1);

    expect(c.loadPgn('1. g3 g6 2. Nf3 Nf6 *'), isNull);
    c.goTo(c.tree.mainline().last);
    await c.analyse();
    expect(goes(), 1, reason: 'the same position by another move order');
    expect(c.linesFromCache, isTrue);
    expect(c.engineLines.first.san.first, isNotEmpty);
    expect(cache.hits, 1);
  });
}
