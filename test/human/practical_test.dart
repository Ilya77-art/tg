import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/human/practical.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';

/// After 1. e4 e5 2. Nf3 Nc6 3. Bc4 Nd4?! 4. Nxe5: Black to move.
const _after = 'r1bqkbnr/pppp1ppp/8/4N3/2BnP3/8/PPPP1PPP/RNBQK2R b KQkq - 0 4';

HumanMoves _people(List<(String, double)> policy) => HumanMoves.fromPrediction(
  MaiaLevel.r1500,
  _after,
  Lc0Prediction(policy: policy, wdl: null, q: 0, whiteToMove: false),
);

void main() {
  test('discovery depth: at once, calculation, hard to find', () {
    expect(Discovery.of(1), Discovery.obvious);
    expect(Discovery.of(8), Discovery.obvious);
    expect(Discovery.of(9), Discovery.calculation);
    expect(Discovery.of(14), Discovery.calculation);
    expect(Discovery.of(15), Discovery.deep);
    expect(Discovery.text(18), 'видно с глубины 18 — трудно найти');
  });

  test('a move scored against human replies: weighed by how often they are played', () async {
    // Black's view: 4... Qg5 is the right reply (Black wins material back),
    // 4... Ne6 and 4... Nf6 lose a little, 4... Qe7 is bad.
    final transport = FakeUciTransport(
      infoLinesFor: (fen) => const [
        'info depth 6 multipv 1 score cp -20 pv f6e6',
        'info depth 15 multipv 1 score cp 120 pv d8g5 e5f7',
        'info depth 15 multipv 2 score cp -150 pv g8f6 c4f7',
        'info depth 15 multipv 3 score cp -300 pv d8e7 e5f7',
      ],
    );
    final engine = StockfishService(transport);
    addTearDown(engine.dispose);
    final scorer = PracticalScorer(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      replies: 3,
    );
    final pr = (await scorer.score(
      _after,
      _people([('g8f6', 0.5), ('d8e7', 0.3), ('d8g5', 0.15), ('a7a6', 0.02)]),
      const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 14),
      bestReply: 'd8g5',
    ))!;
    // One search, restricted to the human replies and the engine's.
    expect(transport.searched.single, ['d8g5', 'g8f6', 'd8e7']);
    expect(pr.rating, 1500);
    expect(pr.replies.map((r) => r.label), ['4... Nf6', '4... Qe7', '4... Qg5']);
    expect(pr.replies.map((r) => r.lossCp), [270, 420, 0]);
    expect(pr.replies.first.punish, '5. Bxf7+');
    expect(pr.coverage, closeTo(0.95, 1e-9));
    // White moved: against the best reply White is worse, against people
    // White scores well.
    expect(pr.engineExpected, lessThan(0.5));
    expect(pr.expected, greaterThan(0.75));
    expect(pr.gain, greaterThan(0.25));
    expect(pr.bestReply, '4... Qg5');
    expect(pr.replyDepth, 15);
    expect(pr.text, matches(RegExp(r'^Против людей ~1500: \d+ % очков \(при лучшем ответе \d+ %\)\.$')));
    expect(
      pr.depthText,
      'Правильный ответ 4... Qg5 видно с глубины 15 — трудно найти; люди ~1500 находят его в 15\u202F% случаев.',
    );
    expect(pr.toJson()['best_reply_depth'], 15);
  });

  test('no human reply common enough: nothing to score', () async {
    final transport = FakeUciTransport(infoLinesFor: (fen) => const []);
    final engine = StockfishService(transport);
    addTearDown(engine.dispose);
    final pr = await PracticalScorer(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
    ).score(_after, _people([('a7a6', 0.01)]), const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 14));
    expect(pr, isNull);
    expect(transport.searched, isEmpty);
  });
}
