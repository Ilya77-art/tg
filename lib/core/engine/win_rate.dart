import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import 'engine_models.dart';

/// Stockfish's own win/draw/loss model, the one behind `UCI_ShowWDL`: a
/// logistic curve of the evaluation whose slope and centre depend on the
/// material on the board. With it the chances of White, a draw and Black
/// can be shown for any evaluation — the lichess cloud, an old cache entry,
/// a master line — and they match what the engine itself would say.
///
/// Coefficients from the Stockfish sources built into the app (`uci.cpp`,
/// `win_rate_params`), fitted on fishtest games by the Stockfish team
/// (github.com/official-stockfish/WDL_model).
abstract final class WinRateModel {
  static const _as = [-142.72052667, 372.35176398, -340.71073572, 415.23490212];
  static const _bs = [5.93832785, 15.61267078, -30.57816876, 69.63866711];

  /// Pawns + 3 × minor pieces + 5 × rooks + 9 × queens, both sides.
  static int material(Board board) =>
      board.pawns.size + 3 * (board.knights.size + board.bishops.size) + 5 * board.rooks.size + 9 * board.queens.size;

  static (double, double) _params(int material) {
    final m = material.clamp(17, 78) / 58.0;
    final a = ((_as[0] * m + _as[1]) * m + _as[2]) * m + _as[3];
    final b = ((_bs[0] * m + _bs[1]) * m + _bs[2]) * m + _bs[3];
    return (a, b);
  }

  /// White's chances in per mille for [score] (White's point of view) with
  /// [material] on the board.
  static Wdl wdl(EngineScore score, int material) {
    final mate = score.mate;
    if (mate != null) return mate > 0 ? const Wdl(1000, 0, 0) : const Wdl(0, 0, 1000);
    final (a, b) = _params(material);
    // Stockfish prints cp = 100 · v / a; back to its internal units.
    final v = score.cp!.clamp(-4000, 4000) * a / 100;
    int rate(double x) => (0.5 + 1000 / (1 + math.exp((a - x) / b))).floor();
    final w = rate(v), l = rate(-v);
    return Wdl(w, 1000 - w - l, l);
  }

  /// [wdl] for the position [fen].
  static Wdl ofFen(EngineScore score, String fen) {
    try {
      return wdl(score, material(Setup.parseFen(fen).board));
    } catch (_) {
      return wdl(score, 58);
    }
  }

  /// Expected score (win + half a draw), 0…1, for White.
  static double expected(Wdl w) => (w.win + w.draw / 2) / math.max(1, w.win + w.draw + w.loss);
}
