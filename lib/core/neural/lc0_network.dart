import 'dart:math' as math;
import 'dart:typed_data';

import 'package:dartchess/dartchess.dart';

import '../engine/engine_models.dart' show Wdl;
import 'lc0_moves.dart';
import 'lc0_weights.dart';

/// What the network says about a position.
class Lc0Prediction {
  const Lc0Prediction({required this.policy, required this.wdl, required this.q, required this.whiteToMove});

  /// Probability of every legal move (UCI, castling as king takes rook),
  /// most likely first.
  final List<(String uci, double p)> policy;

  /// Win/draw/loss in thousandths, White's point of view (as the engine's).
  final Wdl? wdl;

  /// Expected score for the side to move, −1…1.
  final double q;
  final bool whiteToMove;

  double probabilityOf(String uci) => policy.where((m) => m.$1 == uci).firstOrNull?.$2 ?? 0;
}

/// A Leela-style residual network run in plain Dart: Maia (how people of a
/// rating play) and small Leela nets (a second opinion next to Stockfish).
///
/// Follows lc0: 112 input planes from the side to move's point of view
/// (eight positions of history, castling, side, the 50-move counter), a
/// tower of 3×3 residual blocks with squeeze-and-excitation, a policy head
/// over 1858 moves and a win/draw/loss head.
class Lc0Network {
  Lc0Network(this.weights)
    : _buf = List.generate(3, (_) => Float32List(weights.channels * 64)),
      _inputs = Float32List(112 * 64);

  final Lc0Weights weights;
  final List<Float32List> _buf;
  final Float32List _inputs;

  /// Evaluates the last position of [history] (oldest first; the earlier
  /// positions feed the history planes, up to seven of them).
  Lc0Prediction evaluate(List<Position> history) {
    final (logits, value) = raw(history);
    return _decode(history.last, logits, value);
  }

  /// The heads' raw outputs: 1858 policy logits and the value outputs.
  (Float32List logits, Float32List value) raw(List<Position> history) {
    encode(history, _inputs);
    var x = _buf[0], t = _buf[1], r = _buf[2];
    _conv(_inputs, weights.input, x, relu: true);
    for (final block in weights.residual) {
      _conv(x, block.conv1, t, relu: true);
      _conv(t, block.conv2, r, relu: false);
      final se = block.se;
      if (se != null) {
        _se(r, se, x);
      } else {
        for (var i = 0; i < r.length; i++) {
          final v = r[i] + x[i];
          r[i] = v > 0 ? v : 0;
        }
      }
      // The block's output (in r) is the next block's input and residual.
      final s = x;
      x = r;
      r = s;
    }
    return (_policy(x), _value(x));
  }

  // ------------------------------------------------------------- encoding

  /// The 112 input planes of [history] into [out] (`[plane][square]`).
  static void encode(List<Position> history, Float32List out) {
    out.fillRange(0, out.length, 0);
    final pos = history.last;
    final us = pos.turn;
    final them = us.opposite;
    final black = us == Side.black;
    int flip(int sq) => black ? (sq ^ 56) : sq;
    void plane(int p, SquareSet set) {
      for (final s in set.squares) {
        out[p * 64 + flip(s)] = 1;
      }
    }

    void fill(int p, double v) => out.fillRange(p * 64, p * 64 + 64, v);

    // Earlier occurrences of each position, for the repetition plane.
    String key(Position p) => p.fen.split(' ').take(4).join(' ');
    final keys = [for (final p in history) key(p)];

    const roles = [Role.pawn, Role.knight, Role.bishop, Role.rook, Role.queen, Role.king];
    final startBoard = Chess.initial.board.fen;
    for (var i = 0; i < 8; i++) {
      var idx = history.length - 1 - i;
      Board board;
      var fromFen = false;
      if (idx >= 0) {
        board = history[idx].board;
      } else {
        // Before the known history: lc0 repeats the first position, unless
        // the game began from the standard start.
        final first = history.first;
        if (first.board.fen == startBoard) break;
        board = first.board;
        idx = 0;
        fromFen = true;
      }
      final base = i * 13;
      for (var k = 0; k < 6; k++) {
        plane(base + k, board.piecesOf(us, roles[k]));
        plane(base + 6 + k, board.piecesOf(them, roles[k]));
      }
      final reps = keys.sublist(0, idx).where((x) => x == keys[idx]).length;
      if (reps >= 1) fill(base + 12, 1);
      // An en-passant square on the first position: the pawn has just come;
      // lc0 puts it back for the filled-in history.
      final ep = history[idx].epSquare;
      if (fromFen && ep != null) {
        final moverWhite = history[idx].turn == Side.black; // the side that just pushed
        final to = ep + (moverWhite ? 8 : -8);
        final from = ep + (moverWhite ? -8 : 8);
        final p = moverWhite == (us == Side.white) ? base : base + 6;
        out[p * 64 + flip(to)] = 0;
        out[p * 64 + flip(from)] = 1;
      }
    }
    const aux = 104;
    final c = pos.castles;
    bool can(Side s, CastlingSide cs) => c.rookOf(s, cs) != null;
    if (can(us, CastlingSide.queen)) fill(aux, 1);
    if (can(us, CastlingSide.king)) fill(aux + 1, 1);
    if (can(them, CastlingSide.queen)) fill(aux + 2, 1);
    if (can(them, CastlingSide.king)) fill(aux + 3, 1);
    if (black) fill(aux + 4, 1);
    fill(aux + 5, pos.halfmoves.toDouble());
    fill(aux + 7, 1);
  }

  // ------------------------------------------------------------- the tower

  static final List<List<int>> _neighbours = [
    for (var s = 0; s < 64; s++)
      [
        for (var ky = 0; ky < 3; ky++)
          for (var kx = 0; kx < 3; kx++)
            () {
              final y = s ~/ 8 + ky - 1, x = s % 8 + kx - 1;
              return y < 0 || y > 7 || x < 0 || x > 7 ? -1 : y * 8 + x;
            }(),
      ],
  ];

  /// `out[o][s] = bias[o] + Σ_c Σ_k w[o][c][k] · in[c][s + offset(k)]`.
  static void _conv(Float32List input, Lc0Conv conv, Float32List out, {required bool relu}) {
    final inC = conv.inputs, outC = conv.outputs;
    final w = conv.weights, b = conv.biases;
    final acc = Float64List(64);
    if (conv.kernel == 1) {
      for (var o = 0; o < outC; o++) {
        acc.fillRange(0, 64, b[o]);
        for (var c = 0; c < inC; c++) {
          final wv = w[o * inC + c];
          if (wv == 0) continue;
          final ib = c * 64;
          for (var s = 0; s < 64; s++) {
            acc[s] += wv * input[ib + s];
          }
        }
        for (var s = 0; s < 64; s++) {
          final v = acc[s];
          out[o * 64 + s] = relu && v < 0 ? 0 : v;
        }
      }
      return;
    }
    final nb = _neighbours;
    for (var o = 0; o < outC; o++) {
      acc.fillRange(0, 64, b[o]);
      for (var c = 0; c < inC; c++) {
        final wb = (o * inC + c) * 9;
        final ib = c * 64;
        final w0 = w[wb], w1 = w[wb + 1], w2 = w[wb + 2];
        final w3 = w[wb + 3], w4 = w[wb + 4], w5 = w[wb + 5];
        final w6 = w[wb + 6], w7 = w[wb + 7], w8 = w[wb + 8];
        // The inside of the board needs no bounds checks.
        for (var y = 1; y < 7; y++) {
          for (var x = 1; x < 7; x++) {
            final s = y * 8 + x;
            final i = ib + s;
            acc[s] +=
                w0 * input[i - 9] +
                w1 * input[i - 8] +
                w2 * input[i - 7] +
                w3 * input[i - 1] +
                w4 * input[i] +
                w5 * input[i + 1] +
                w6 * input[i + 7] +
                w7 * input[i + 8] +
                w8 * input[i + 9];
          }
        }
        for (final s in _edge) {
          final n = nb[s];
          var v = 0.0;
          for (var k = 0; k < 9; k++) {
            final q = n[k];
            if (q >= 0) v += w[wb + k] * input[ib + q];
          }
          acc[s] += v;
        }
      }
      for (var s = 0; s < 64; s++) {
        final v = acc[s];
        out[o * 64 + s] = relu && v < 0 ? 0 : v;
      }
    }
  }

  static final List<int> _edge = [
    for (var s = 0; s < 64; s++)
      if (s ~/ 8 == 0 || s ~/ 8 == 7 || s % 8 == 0 || s % 8 == 7) s,
  ];

  /// Squeeze-and-excitation: `out = relu(sigmoid(γ)·r + β + residual)`,
  /// with γ, β from the channel means through two small layers. Writes
  /// into [r]; [residual] is the block's input.
  static void _se(Float32List r, Lc0Se se, Float32List residual) {
    final ch = r.length ~/ 64;
    final pool = Float64List(ch);
    for (var c = 0; c < ch; c++) {
      var sum = 0.0;
      for (var s = 0; s < 64; s++) {
        sum += r[c * 64 + s];
      }
      pool[c] = sum / 64;
    }
    final hidden = Float64List(se.size);
    for (var h = 0; h < se.size; h++) {
      var v = se.b1[h].toDouble();
      for (var c = 0; c < ch; c++) {
        v += se.w1[h * ch + c] * pool[c];
      }
      hidden[h] = v > 0 ? v : 0;
    }
    for (var c = 0; c < ch; c++) {
      var g = se.b2[c].toDouble(), bt = se.b2[ch + c].toDouble();
      for (var h = 0; h < se.size; h++) {
        g += se.w2[c * se.size + h] * hidden[h];
        bt += se.w2[(ch + c) * se.size + h] * hidden[h];
      }
      final gamma = 1 / (1 + math.exp(-g));
      for (var s = 0; s < 64; s++) {
        final v = gamma * r[c * 64 + s] + bt + residual[c * 64 + s];
        r[c * 64 + s] = v > 0 ? v : 0;
      }
    }
  }

  // ---------------------------------------------------------------- heads

  Float32List _policy(Float32List x) {
    final logits = Float32List(Lc0Moves.all.length);
    if (weights.policyFormat == Lc0Policy.convolution) {
      final p1 = Float32List(weights.policy1!.outputs * 64);
      _conv(x, weights.policy1!, p1, relu: true);
      final p = Float32List(weights.policy.outputs * 64);
      _conv(p1, weights.policy, p, relu: false);
      final map = Lc0Moves.convPolicyMap;
      for (var i = 0; i < map.length; i++) {
        if (map[i] >= 0) logits[map[i]] = p[i];
      }
    } else {
      final p = Float32List(weights.policy.outputs * 64);
      _conv(x, weights.policy, p, relu: true);
      _dense(p, weights.ipPolW!, weights.ipPolB!, logits, relu: false);
    }
    return logits;
  }

  Float32List _value(Float32List x) {
    final v = Float32List(weights.value.outputs * 64);
    _conv(x, weights.value, v, relu: true);
    final h = Float32List(weights.ip1ValB.length);
    _dense(v, weights.ip1ValW, weights.ip1ValB, h, relu: true);
    final out = Float32List(weights.ip2ValB.length);
    _dense(h, weights.ip2ValW, weights.ip2ValB, out, relu: false);
    return out;
  }

  static void _dense(Float32List input, Float32List w, Float32List b, Float32List out, {required bool relu}) {
    final n = input.length;
    for (var o = 0; o < out.length; o++) {
      var v = b[o].toDouble();
      final base = o * n;
      for (var i = 0; i < n; i++) {
        v += w[base + i] * input[i];
      }
      out[o] = relu && v < 0 ? 0 : v;
    }
  }

  // --------------------------------------------------------------- output

  Lc0Prediction _decode(Position pos, Float32List logits, Float32List value) {
    final black = pos.turn == Side.black;
    final moves = <(String, double)>[];
    for (final e in pos.legalMoves.entries) {
      for (final to in e.value.squares) {
        final role = pos.board.roleAt(e.key);
        final promo = role == Role.pawn && (to.rank == Rank.first || to.rank == Rank.eighth);
        for (final p in promo ? const ['q', 'r', 'b', 'n'] : const ['']) {
          final uci = '${e.key.name}${to.name}$p';
          final idx = Lc0Moves.indexOf(lc0Uci(uci, black: black));
          if (idx >= 0) moves.add((uci, logits[idx].toDouble()));
        }
      }
    }
    final top = moves.fold<double>(-double.infinity, (a, m) => math.max(a, m.$2));
    var sum = 0.0;
    final exps = [for (final m in moves) math.exp(m.$2 - top)];
    for (final e in exps) {
      sum += e;
    }
    final policy = [for (var i = 0; i < moves.length; i++) (moves[i].$1, exps[i] / sum)]
      ..sort((a, b) => b.$2.compareTo(a.$2));

    Wdl? wdl;
    double q;
    if (weights.wdl && value.length == 3) {
      final m = math.max(value[0], math.max(value[1], value[2]));
      final e = [for (final v in value) math.exp(v - m)];
      final s = e[0] + e[1] + e[2];
      final win = e[0] / s, draw = e[1] / s, loss = e[2] / s;
      q = win - loss;
      final w = (win * 1000).round(), d = (draw * 1000).round(), l = 1000 - w - d;
      wdl = black ? Wdl(l, d, w) : Wdl(w, d, l);
    } else {
      q = _tanh(value[0]);
    }
    return Lc0Prediction(policy: policy, wdl: wdl, q: q, whiteToMove: !black);
  }

  static double _tanh(double x) {
    final e = math.exp(2 * x);
    return (e - 1) / (e + 1);
  }

  /// [uci] as the network writes it: mirrored for Black, a knight
  /// promotion without its letter.
  static String lc0Uci(String uci, {required bool black}) {
    String sq(String s) => black ? '${s[0]}${9 - int.parse(s[1])}' : s;
    final base = '${sq(uci.substring(0, 2))}${sq(uci.substring(2, 4))}';
    final promo = uci.length > 4 ? uci[4] : '';
    return promo == 'n' ? base : '$base$promo';
  }
}
