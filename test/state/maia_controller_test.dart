import 'dart:io';

import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/maia_manager.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/matching_fixtures.dart';

final _afterNxe5 = Chess.fromSetup(Setup.parseFen(evansFen)).play(Move.parse('f3e5')!).fen;

/// Scripted "network": fixed move probabilities per position.
Lc0Prediction _script(String fen) {
  if (fen == evansFen) {
    return const Lc0Prediction(
      policy: [('e1h1', 0.41), ('c2c3', 0.2), ('f3e5', 0.04)],
      wdl: null,
      q: 0,
      whiteToMove: true,
    );
  }
  if (fen == _afterNxe5) {
    return const Lc0Prediction(policy: [('d7d6', 0.5), ('c6e5', 0.12)], wdl: null, q: 0, whiteToMove: false);
  }
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final legal = [
    for (final e in pos.legalMoves.entries)
      for (final to in e.value.squares) Move.parse('${e.key.name}${to.name}')!.uci,
  ];
  return Lc0Prediction(
    policy: [for (final m in legal) (m, 1 / legal.length)],
    wdl: null,
    q: 0,
    whiteToMove: pos.turn == Side.white,
  );
}

class _FakePredictor implements HumanMovePredictor {
  _FakePredictor(this.level);
  @override
  final MaiaLevel level;
  final asked = <List<String>>[];
  bool disposed = false;

  @override
  Future<HumanMoves> predict(List<String> fens) async {
    asked.add(fens);
    return HumanMoves.fromPrediction(level, fens.last, _script(fens.last));
  }

  @override
  Future<void> dispose() async => disposed = true;
}

/// A store that "downloads" by creating the file name it is asked for.
class _FakeStore implements MaiaStore {
  final installed = <MaiaLevel>{};
  final downloads = <MaiaLevel>[];
  String? failWith;

  @override
  Future<Directory> Function() get directory =>
      () async => Directory.systemTemp;

  @override
  Future<String?> installedPath(MaiaLevel level) async => installed.contains(level) ? '/maia/${level.fileName}' : null;

  @override
  Future<void> delete(MaiaLevel level) async => installed.remove(level);

  @override
  Future<String> download(MaiaLevel level, {void Function(double)? onProgress, CancelToken? cancel}) async {
    downloads.add(level);
    if (failWith != null) throw MaiaException(failWith!);
    onProgress?.call(1);
    installed.add(level);
    return '/maia/${level.fileName}';
  }
}

class _Source extends ChangeNotifier implements HumanMoveSource {
  @override
  bool enabled = true;
  @override
  MaiaLevel level = MaiaLevel.r1500;
  final predictor = _FakePredictor(MaiaLevel.r1500);

  @override
  Future<HumanMoves?> predict(List<String> fens) async => enabled ? predictor.predict(fens) : null;
}

Future<AnalysisController> _controller(HumanMoveSource human) async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(LlmMode.off);
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 2, depth: 16, threads: 1, hashMb: 16);
  await settings.setEngineEnabled(false);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(settings: settings, keyStore: MemoryKeyStore(), models: models);
  final transport = FakeUciTransport(
    infoLinesFor: (fen) => fen == evansFen
        ? const [
            'info depth 16 multipv 1 score cp 25 pv e1g1 g8f6 d2d3 d7d6',
            'info depth 16 multipv 2 score cp 5 pv b2b4 c5b4 c2c3 b4a5 d2d4',
          ]
        : fen == _afterNxe5
        ? const ['info depth 16 multipv 1 score cp 150 pv c6e5 d2d4 c5d4']
        : const [],
    searchLinesFor: (fen, moves) => switch (moves.first) {
      'f3e5' => const ['info depth 16 multipv 1 score cp -150 pv f3e5 c6e5 d2d4 c5d4'],
      final m => ['info depth 16 multipv 1 score cp 0 pv $m'],
    },
  );
  return AnalysisController(
    engine: StockfishService(transport),
    settings: settings,
    llm: llm,
    runner: inlineRunner,
    session: MemoryKvStore(),
    human: human,
  );
}

Future<void> _wait() => Future<void>.delayed(const Duration(milliseconds: 200));

void main() {
  test('the current position gets the moves people play; moving on asks again with the game so far', () async {
    final src = _Source();
    final c = await _controller(src);
    c.loadFen(evansFen);
    expect(c.humanMoves, isNull, reason: 'asked only once the user stops on a position');
    await _wait();
    expect(c.humanMoves!.moves.first.$2, 'O-O');
    expect(src.predictor.asked.last, [evansFen]);

    c.playMove(Move.parse('f3e5')!);
    expect(c.humanMoves, isNull, reason: 'the old answer is for another position');
    await _wait();
    expect(c.humanMoves!.fen, _afterNxe5);
    expect(src.predictor.asked.last, [evansFen, _afterNxe5]);

    // Quick steps through the game ask only for where the user stops.
    final before = src.predictor.asked.length;
    c.back();
    c.forward();
    c.back();
    await _wait();
    expect(src.predictor.asked.length, before + 1);
    expect(c.humanMoves!.fen, evansFen);

    src.enabled = false;
    src.notifyListeners();
    expect(c.humanMoves, isNull);
    c.dispose();
  });

  test('«почему нельзя»: how often people play the move and find the refutation', () async {
    final src = _Source();
    final c = await _controller(src);
    c.loadFen(evansFen);
    await c.search('почему нельзя Nxe5?');
    expect(c.whyNotResult, isNotNull);
    await _wait();
    final h = c.whyNotHuman!;
    expect(h.playedText, 'Люди ~1500 играют 4. Nxe5 в 4 % случаев; чаще — 4. O-O (41 %).');
    expect(
      h.refutationText,
      'Опровержение 4... Nxe5 люди ~1500 находят лишь в 12 % случаев: на практике ход может пройти.',
    );
    expect(src.predictor.asked, anyElement(equals([evansFen, _afterNxe5])), reason: 'the position after the move');
    c.closeResults();
    expect(c.whyNotHuman, isNull);
    c.dispose();
  });

  group('MaiaManager', () {
    late AppSettings settings;
    late _FakeStore store;
    late List<_FakePredictor> spawned;
    late MaiaManager m;

    setUp(() async {
      settings = AppSettings(store: MemoryKvStore(), cores: 2);
      store = _FakeStore();
      spawned = [];
      m = MaiaManager(
        store: store,
        settings: settings,
        spawn: (level, path) async {
          expect(path, '/maia/${level.fileName}');
          return _FakePredictor(level)..let(spawned.add);
        },
      );
      await m.refresh();
    });

    test('downloads the chosen level on first use, then reuses the running network', () async {
      expect(m.level, MaiaLevel.r1500);
      expect(m.isInstalled(MaiaLevel.r1500), isFalse);
      final r = await m.predict([evansFen]);
      expect(r!.moves.first.$2, 'O-O');
      expect(store.downloads, [MaiaLevel.r1500]);
      expect(m.isInstalled(MaiaLevel.r1500), isTrue);
      expect(m.ready, isTrue);
      await m.predict([evansFen]);
      expect(spawned, hasLength(1));
    });

    test('a new rating swaps the network; switching off stops it', () async {
      await m.predict([evansFen]);
      await settings.setMaiaRating(1900);
      expect(spawned.first.disposed, isTrue);
      expect(m.ready, isFalse);
      final r = await m.predict([evansFen]);
      expect(r!.level, MaiaLevel.r1900);
      expect(store.downloads, [MaiaLevel.r1500, MaiaLevel.r1900]);
      await settings.setHumanMoves(false);
      expect(spawned.last.disposed, isTrue);
      expect(await m.predict([evansFen]), isNull);
    });

    test('a failed download is reported once and not retried on every move', () async {
      store.failWith = 'Нет сети';
      expect(await m.predict([evansFen]), isNull);
      expect(m.error, 'Нет сети');
      expect(await m.predict([evansFen]), isNull);
      expect(store.downloads, hasLength(1));
      // The settings screen's button tries again.
      store.failWith = null;
      expect(await m.download(MaiaLevel.r1500), isTrue);
      expect(m.error, isNull);
      expect(await m.predict([evansFen]), isNotNull);
    });
  });
}

extension<T> on T {
  void let(void Function(T) f) => f(this);
}
