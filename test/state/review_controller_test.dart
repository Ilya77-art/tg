import 'dart:io';

import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/review/game_review.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';

const _pgn = '1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# *';

/// The side to move's score and best move for each position before the
/// mate (Stockfish's own view).
const _script = [
  'score cp 30 pv e2e4',
  'score cp -30 pv e7e5',
  'score cp 30 pv g1f3',
  'score cp 0 pv b8c6',
  'score cp 0 pv f1c4',
  'score cp 0 pv g7g6',
  'score mate 1 pv h5f7',
];

Future<void> _until(bool Function() done) async {
  for (var i = 0; i < 400 && !done(); i++) {
    await Future<void>.delayed(Duration.zero);
  }
}

void main() {
  test('the background review: every position once, marks, why-not, instant lines, game search reuses it', () async {
    final settings = AppSettings(store: MemoryKvStore(), cores: 2);
    await settings.setLlmMode(LlmMode.off);
    await settings.setPreset(EnginePreset.custom);
    await settings.setCustom(multiPv: 1, depth: 12, threads: 1, hashMb: 16);
    final t = GameTree.fromPgn(_pgn);
    final fens = [t.root.fen, for (final n in t.mainline()) n.fen];
    final transport = FakeUciTransport(
      infoLinesFor: (fen) {
        final i = fens.indexWhere((f) => f.split(' ').take(4).join(' ') == fen.split(' ').take(4).join(' '));
        return ['info depth 12 multipv 1 ${i >= 0 && i < _script.length ? _script[i] : 'score cp 0 pv a2a3'}'];
      },
    );
    int plainGo() => transport.sent.where((s) => s.startsWith('go') && !s.contains('searchmoves')).length;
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
    expect(settings.gameReview, isTrue, reason: 'on by default');
    expect(c.loadPgn(_pgn), isNull);
    await _until(() => c.review?.complete ?? false);
    final r = c.review!;
    expect(r.complete, isTrue);
    expect(r.total, 8);
    expect(c.reviewing, isFalse);
    // Each position with moves searched once (the final mate needs no engine).
    final searched = plainGo();
    expect(searched, lessThanOrEqualTo(7 + 1), reason: 'live analysis of the shown position may repeat once');
    await _until(() => false);
    expect(plainGo(), searched, reason: 'nothing more to do once the game is reviewed');

    final line = c.tree.mainline();
    final nf6 = r.moveOf(line[5])!;
    expect(nf6.judgement, MoveJudgement.blunder);
    expect(nf6.bestSan, 'g6');
    expect(r.marked(), [nf6]);
    final (w, b) = r.accuracy;
    expect(w, isNotNull);
    expect(b, lessThan(w!));

    // Going to a position shows the review's lines at once and offers «why
    // not» on the blunder.
    c.goTo(line[5]);
    expect(c.engineLines, isNotEmpty);
    expect(c.engineLines.first.san.first, 'Qxf7#');
    expect(c.whyNotOffer?.node, same(line[5]));
    expect(c.whyNotOffer?.bestSan, 'g6');
    expect(c.whyNotOffer?.bestSince, nf6.bestSince);
    expect(nf6.bestSince, isNotNull);
    c.goTo(line[4]);
    expect(c.whyNotOffer, isNull, reason: '3. Bc4 was fine');
    await _until(() => !c.analysing);

    // The game search takes the evaluations from the review.
    final before = plainGo();
    await c.search('вилка', scope: SearchScope.game);
    expect(c.searchError, isNull);
    expect(plainGo(), before, reason: 'no position of the game searched again');

    // Off in the settings: a new game is not reviewed.
    await settings.setGameReview(false);
    expect(c.loadPgn('1. d4 d5 2. c4 *'), isNull);
    await _until(() => !c.analysing);
    await _until(() => false);
    expect(c.review!.complete, isFalse);
    await settings.setEngineEnabled(false);
    expect(c.loadPgn(_pgn), isNull);
    final original = c.fen;
    final cancelled = await c.prepareLessons(false, (i, _) { if (i == 0) c.cancelPractice(); });
    expect(cancelled, isNull);
    final deck = await c.prepareLessons(false, (_, _) {});
    expect(deck!.single.played, 'Nf6');
    expect(deck.single.theme, 'Защита от мата');
    expect(deck.single.answers.first.san.first, 'g6');
    expect(c.fen, original);
    expect(c.engineOn, isFalse);
  });
}
