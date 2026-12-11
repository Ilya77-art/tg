import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/search/why_not.dart';
import 'package:flutter_test/flutter_test.dart';

import '../engine/fake_uci_transport.dart';

/// Italian after 3... Bc5: 4. Nxe5? is the move asked about.
const _italian = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';

void main() {
  test('moves are read in SAN, UCI, with Russian letters and look-alike Cyrillic', () {
    expect(WhyNotService.parseMove(_italian, 'Nxe5'), 'f3e5');
    expect(WhyNotService.parseMove(_italian, 'Кxe5'), 'f3e5');
    expect(WhyNotService.parseMove(_italian, 'Кxе5'), 'f3e5', reason: 'a Cyrillic е');
    expect(WhyNotService.parseMove(_italian, '4. Nxe5?'), 'f3e5');
    expect(WhyNotService.parseMove(_italian, 'f3e5'), 'f3e5');
    expect(WhyNotService.parseMove(_italian, '0-0'), 'e1h1');
    expect(WhyNotService.parseMove(_italian, 'Сxf7'), 'c4f7', reason: 'С is a bishop; the check sign is optional');
    expect(WhyNotService.parseMove(_italian, 'Qh5'), isNull, reason: 'illegal');
    expect(WhyNotService.parseMove(_italian, 'привет'), isNull);
  });

  test('a knight that hangs: the refutation takes it, the reason says so', () async {
    final transport = FakeUciTransport(
      infoLinesFor: (fen) => fen.startsWith(_italian.substring(0, 30))
          ? const ['info depth 16 multipv 1 score cp 25 pv e1g1 g8f6 d2d3 d7d6']
          : const [
              'info depth 14 multipv 1 score cp 190 pv c6e5 d2d3',
              'info depth 14 multipv 2 score cp -30 pv d7d6 e5f3',
            ],
      searchLinesFor: (fen, moves) => moves.first == 'f3e5'
          ? const ['info depth 16 multipv 1 score cp -180 pv f3e5 c6e5 d2d3 d7d6']
          : ['info depth 16 multipv 1 score cp 0 pv ${moves.first}'],
    );
    final engine = StockfishService(transport);
    final service = WhyNotService(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 16),
    );
    final r = await service.explain(_italian, 'f3e5');
    expect(r.san, 'Nxe5');
    expect(r.lossCp, 205);
    expect(r.verdict, WhyNotVerdict.mistake);
    expect(r.headline, '4. Nxe5? — ошибка: хуже 4. O-O на 2,1');
    expect(r.refutation, '4... Nxe5 5. d3 d6');
    expect(transport.searched, [
      ['f3e5'],
    ], reason: 'the move is forced with searchmoves');
    expect(r.reasons.first.kind, 'hanging');
    expect(r.reasons.first.text, 'Конь на e5 остаётся под боем и теряется: 4... Nxe5 5. d3 d6.');
    expect(r.reasons.first.arrow, 'c6e5');
    // After 4. Nxe5 the engine sees only one good reply for Black.
    expect(r.replySharpness!.onlyMove, isTrue);
    expect(r.reasons.map((x) => x.kind), isNot(contains('only_reply')), reason: 'taking a hanging piece is obvious');
    expect(r.toJson()['refutation'], '4... Nxe5 5. d3 d6');
    await engine.dispose();
  });

  test('the best move is called the best, with no reasons', () async {
    final transport = FakeUciTransport(
      infoLinesFor: (_) => const ['info depth 16 multipv 1 score cp 25 pv e1g1 g8f6 d2d3 d7d6'],
    );
    final engine = StockfishService(transport);
    final service = WhyNotService(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 16),
    );
    final r = await service.explain(_italian, 'e1g1');
    expect(r.isBest, isTrue);
    expect(r.reasons, isEmpty);
    expect(r.headline, '4. O-O — лучший ход');
    expect(transport.searched, isEmpty, reason: 'the best line already answers it');
    await engine.dispose();
  });
}
