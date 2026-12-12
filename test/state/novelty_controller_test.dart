import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/masters/lichess_masters.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/maia_manager.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/matching_fixtures.dart';
import '../novelty/novelty_fixtures.dart';

class _People extends ChangeNotifier implements HumanMoveSource {
  @override
  bool enabled = true;
  @override
  MaiaLevel level = MaiaLevel.r1500;
  @override
  Future<HumanMoves?> predict(List<String> fens) => noveltyHuman(fens);
}

void main() {
  test('novelty questions are recognised; other queries are not', () {
    bool q(String s) => AnalysisController.isNoveltyQuery(s);
    expect(q('найди новинку'), isTrue);
    expect(q('Есть ли здесь новинка?'), isTrue);
    expect(q('сюрприз для соперника'), isTrue);
    expect(q('редкий ход за белых'), isTrue);
    expect(q('ядовитое продолжение'), isTrue);
    expect(q('какие здесь планы?'), isFalse);
    expect(q('жертва пешки за атаку на короля'), isFalse);
    expect(q('почему нельзя Nxe5?'), isFalse);
  });

  test('the lichess rating band follows the people\'s rating', () {
    void band(int rating, List<int> ratings, String text) {
      final (r, t) = AnalysisController.explorerBand(rating);
      expect(r, ratings);
      expect(t, text);
    }

    band(1500, [1400, 1600], '1400–1800');
    band(1100, [1000, 1200], '1000–1400');
    band(1900, [1800, 2000], '1800–2200');
  });

  test('«найди новинку»: the hunt runs with the masters, lichess and Maia; a card opens on the board', () async {
    final settings = AppSettings(store: MemoryKvStore(), cores: 2);
    await settings.setLlmMode(LlmMode.off);
    await settings.setPreset(EnginePreset.custom);
    await settings.setCustom(multiPv: 2, depth: 18, threads: 1, hashMb: 16);
    await settings.setEngineEnabled(false);
    final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
    final asked = <Uri>[];
    final c = AnalysisController(
      engine: StockfishService(FakeUciTransport(infoLinesFor: noveltyLines)),
      settings: settings,
      llm: LlmRegistry(settings: settings, keyStore: MemoryKeyStore(), models: models),
      runner: inlineRunner,
      session: MemoryKvStore(),
      human: _People(),
      masters: LichessMastersClient(
        token: () async => 'token',
        client: MockClient((r) async {
          asked.add(r.url);
          return http.Response(jsonEncode(noveltyMastersJson), 200);
        }),
      ),
    );
    addTearDown(c.dispose);
    c.loadFen(evansFen);
    final steps = <int>{};
    c.addListener(() {
      if (c.searchStep != null) steps.add(c.searchStep!);
    });
    await c.search('найди новинку');
    expect(c.searchError, isNull);
    final hunt = c.noveltyResult!;
    expect(hunt.novelties.first.label, '4. Nc3');
    expect(hunt.novelties.first.lichessRatings, '1400–1800');
    expect(hunt.novelties.first.trapText, contains('4... Nd4?'));
    expect(hunt.notes, isEmpty);
    expect(asked.map((u) => u.path), containsAll(['/masters', '/lichess']));
    expect(asked.firstWhere((u) => u.path == '/lichess').queryParameters['ratings'], '1400,1600');
    expect(c.reading, 'найти новинку за белых');
    expect(c.searchSteps, AnalysisController.noveltySteps);
    expect(steps, containsAll([0, 1, 2, 3]));
    expect(c.showsResults, isTrue);
    expect(c.outcome, isNull, reason: 'no idea search ran');

    c.openNovelty(0);
    expect(c.previewLine!.uci.take(2), ['b1c3', 'g8f6']);
    expect(c.previewPly, 0);

    c.closeResults();
    expect(c.noveltyResult, isNull);
  });
}
