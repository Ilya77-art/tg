import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/win_rate.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  const start = 'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1';

  test("Stockfish's model: one pawn is a 50 % win at the anchor material", () {
    expect(WinRateModel.wdl(const EngineScore.cp(100), 58), const Wdl(500, 500, 0));
  });

  test('values match the formula in the bundled Stockfish', () {
    // Reference values computed from uci.cpp's win_rate_params.
    expect(WinRateModel.ofFen(const EngineScore.cp(35), start), const Wdl(70, 925, 5));
    expect(WinRateModel.ofFen(const EngineScore.cp(0), start), const Wdl(18, 964, 18));
    expect(WinRateModel.wdl(const EngineScore.cp(28), 70), const Wdl(38, 959, 3));
    expect(WinRateModel.wdl(const EngineScore.cp(-250), 40), const Wdl(0, 0, 1000));
  });

  test('mates and symmetry', () {
    expect(WinRateModel.wdl(const EngineScore.mate(3), 30), const Wdl(1000, 0, 0));
    expect(WinRateModel.wdl(const EngineScore.mate(-2), 30), const Wdl(0, 0, 1000));
    final w = WinRateModel.wdl(const EngineScore.cp(60), 50);
    final b = WinRateModel.wdl(const EngineScore.cp(-60), 50);
    expect(b, w.flipped);
    expect(WinRateModel.expected(const Wdl(500, 500, 0)), 0.75);
  });
}
