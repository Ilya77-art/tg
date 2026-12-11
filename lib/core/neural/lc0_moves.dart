/// The move vocabulary of Leela Chess Zero networks, built by rule rather
/// than copied: 1858 moves from the side to move's point of view, and the
/// 73×64 map from convolutional policy planes to those moves.
///
/// Moves are written from White's side: a position with Black to move is
/// mirrored (ranks flipped) before the network sees it, and its moves too.
abstract final class Lc0Moves {
  /// «a1b1», «a1c1» … «h7h8b»: every queen or knight move by from-square
  /// (a1, b1 … h8) then to-square, then the promotions to queen, rook and
  /// bishop. A plain move from the 7th to the 8th rank by a pawn is the
  /// promotion to a knight.
  static final List<String> all = _build();

  static final Map<String, int> _index = {for (var i = 0; i < all.length; i++) all[i]: i};

  /// Index of [uci] (already from the side to move's point of view), or -1.
  static int indexOf(String uci) => _index[uci] ?? -1;

  /// For each of the 73×64 outputs of a convolutional policy head, the
  /// move index, or -1.
  static final List<int> convPolicyMap = _buildConvMap();

  static String _name(int sq) => '${String.fromCharCode(97 + sq % 8)}${sq ~/ 8 + 1}';

  static List<String> _build() {
    final out = <String>[];
    for (var f = 0; f < 64; f++) {
      final fr = f ~/ 8, ff = f % 8;
      for (var t = 0; t < 64; t++) {
        if (t == f) continue;
        final dr = t ~/ 8 - fr, df = t % 8 - ff;
        final queen = dr == 0 || df == 0 || dr.abs() == df.abs();
        final knight = (dr.abs() == 1 && df.abs() == 2) || (dr.abs() == 2 && df.abs() == 1);
        if (queen || knight) out.add('${_name(f)}${_name(t)}');
      }
    }
    for (var f = 48; f < 56; f++) {
      for (final t in [f + 7, f + 8, f + 9]) {
        if (t ~/ 8 != 7 || (t % 8 - f % 8).abs() > 1) continue;
        for (final p in const ['q', 'r', 'b']) {
          out.add('${_name(f)}${_name(t)}$p');
        }
      }
    }
    return List.unmodifiable(out);
  }

  // Planes 0–55: eight directions (N, NE, E, SE, S, SW, W, NW) × seven
  // distances; 56–63: knight jumps; 64–72: under/promotions to rook,
  // bishop, queen diagonally left, straight, diagonally right.
  static const _dirs = [(1, 0), (1, 1), (0, 1), (-1, 1), (-1, 0), (-1, -1), (0, -1), (1, -1)];
  static const _knights = [(2, 1), (1, 2), (-1, 2), (-2, 1), (-2, -1), (-1, -2), (1, -2), (2, -1)];
  static const _promotions = [(1, -1), (1, 0), (1, 1)];

  static List<int> _buildConvMap() {
    final out = List<int>.filled(73 * 64, -1);
    for (var p = 0; p < 73; p++) {
      for (var f = 0; f < 64; f++) {
        final r = f ~/ 8, c = f % 8;
        int dr, dc;
        var suffix = '';
        if (p < 56) {
          final d = _dirs[p ~/ 7];
          final n = p % 7 + 1;
          dr = d.$1 * n;
          dc = d.$2 * n;
        } else if (p < 64) {
          (dr, dc) = _knights[p - 56];
        } else {
          (dr, dc) = _promotions[(p - 64) ~/ 3];
          suffix = const ['r', 'b', 'q'][(p - 64) % 3];
          if (r != 6) continue;
        }
        final tr = r + dr, tc = c + dc;
        if (tr < 0 || tr > 7 || tc < 0 || tc > 7) continue;
        out[p * 64 + f] = indexOf('${_name(f)}${_name(tr * 8 + tc)}$suffix');
      }
    }
    return List.unmodifiable(out);
  }
}
