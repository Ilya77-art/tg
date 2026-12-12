import 'dart:math' as math;

/// Engine score normalized to **White's** point of view.
///
/// Stockfish reports scores from the side to move; [UciParser] converts them
/// so that the rest of the app never has to think about whose turn it was.
class EngineScore {
  const EngineScore.cp(int this.cp) : mate = null;
  const EngineScore.mate(int this.mate) : cp = null;

  /// Centipawns, positive = White is better. `null` when [mate] is set.
  final int? cp;

  /// Mate in N moves, positive = White mates. `null` when [cp] is set.
  final int? mate;

  bool get isMate => mate != null;

  /// A single comparable number (mates dominate any centipawn value,
  /// faster mates rank higher for the mating side).
  int get sortValue {
    final m = mate;
    if (m != null) {
      return m > 0 ? 100000 - m * 10 : -100000 - m * 10;
    }
    return cp!;
  }

  /// Score from the point of view of [white] (true) or Black (false).
  EngineScore pov({required bool white}) {
    if (white) return this;
    return mate != null ? EngineScore.mate(-mate!) : EngineScore.cp(-cp!);
  }

  /// Winning chances in [-1, 1] (lichess formula), White POV.
  double get winningChances {
    final m = mate;
    if (m != null) return m > 0 ? 1 : -1;
    final c = cp!.clamp(-1000, 1000);
    return 2 / (1 + math.exp(-0.00368208 * c)) - 1;
  }

  /// Human readable string: `+0.45`, `-1.20`, `#3`, `#-2`.
  String format() {
    final m = mate;
    if (m != null) return '#$m';
    final v = cp! / 100;
    final s = v.abs().toStringAsFixed(2);
    if (cp! > 0) return '+$s';
    if (cp! < 0) return '-$s';
    return '0.00';
  }

  Map<String, Object?> toJson() => mate != null ? {'mate_in': mate} : {'eval_cp': cp};

  @override
  bool operator ==(Object other) =>
      other is EngineScore && other.cp == cp && other.mate == mate;

  @override
  int get hashCode => Object.hash(cp, mate);

  @override
  String toString() => 'EngineScore(${format()})';
}

/// Win/draw/loss expectation in per mille, **White's** point of view
/// (`info … wdl W D L` with `UCI_ShowWDL`).
class Wdl {
  const Wdl(this.win, this.draw, this.loss);

  final int win;
  final int draw;
  final int loss;

  /// Swaps the sides (the engine reports it for the side to move).
  Wdl get flipped => Wdl(loss, draw, win);

  /// Percentages that add up to 100.
  (int, int, int) get percent {
    final total = win + draw + loss;
    if (total <= 0) return (0, 100, 0);
    final w = (win * 100 / total).round();
    final l = (loss * 100 / total).round();
    return (w, 100 - w - l, l);
  }

  @override
  bool operator ==(Object other) => other is Wdl && other.win == win && other.draw == draw && other.loss == loss;

  @override
  int get hashCode => Object.hash(win, draw, loss);

  @override
  String toString() => 'Wdl($win/$draw/$loss)';
}

/// Whether the reported score is exact or only a search bound.
enum ScoreBound { exact, lowerbound, upperbound }

/// One principal variation reported by the engine (one MultiPV slot).
class EngineLine {
  const EngineLine({
    required this.multipv,
    required this.depth,
    required this.score,
    required this.pvUci,
    this.seldepth,
    this.nodes,
    this.nps,
    this.bound = ScoreBound.exact,
    this.wdl,
  });

  final int multipv;
  final int depth;
  final int? seldepth;
  final EngineScore score;
  final List<String> pvUci;
  final int? nodes;
  final int? nps;
  final ScoreBound bound;

  /// White's win/draw/loss chances, if the engine reported them.
  final Wdl? wdl;

  EngineLine copyWith({List<String>? pvUci, int? multipv}) => EngineLine(
        multipv: multipv ?? this.multipv,
        depth: depth,
        seldepth: seldepth,
        score: score,
        pvUci: pvUci ?? this.pvUci,
        nodes: nodes,
        nps: nps,
        bound: bound,
        wdl: wdl,
      );

  @override
  String toString() =>
      'EngineLine(#$multipv d$depth ${score.format()} ${pvUci.take(6).join(' ')})';
}

/// UCI configuration applied before a search.
class EngineConfig {
  const EngineConfig({
    required this.threads,
    required this.hashMb,
    required this.multiPv,
    this.depth,
    this.movetimeMs,
    this.searchMoves = const [],
  }) : assert(depth != null || movetimeMs != null,
            'Either depth or movetime must be set');

  final int threads;
  final int hashMb;

  /// Number of alternative lines (1–6).
  final int multiPv;

  /// Search depth limit (`go depth N`). Takes precedence over [movetimeMs].
  final int? depth;

  /// Time limit in ms (`go movetime N`).
  final int? movetimeMs;

  /// Root moves the search is restricted to (`go … searchmoves m1 m2`),
  /// standard UCI. Empty: all moves.
  final List<String> searchMoves;

  String get goCommand {
    final base = depth != null ? 'go depth $depth' : 'go movetime $movetimeMs';
    return searchMoves.isEmpty ? base : '$base searchmoves ${searchMoves.join(' ')}';
  }

  EngineConfig copyWith({
    int? threads,
    int? hashMb,
    int? multiPv,
    int? depth,
    int? movetimeMs,
    List<String>? searchMoves,
    bool clearDepth = false,
    bool clearMovetime = false,
  }) =>
      EngineConfig(
        threads: threads ?? this.threads,
        hashMb: hashMb ?? this.hashMb,
        multiPv: multiPv ?? this.multiPv,
        depth: clearDepth ? null : (depth ?? this.depth),
        movetimeMs: clearMovetime ? null : (movetimeMs ?? this.movetimeMs),
        searchMoves: searchMoves ?? this.searchMoves,
      );

  @override
  bool operator ==(Object other) =>
      other is EngineConfig &&
      other.threads == threads &&
      other.hashMb == hashMb &&
      other.multiPv == multiPv &&
      other.depth == depth &&
      other.movetimeMs == movetimeMs &&
      other.searchMoves.join(' ') == searchMoves.join(' ');

  @override
  int get hashCode => Object.hash(threads, hashMb, multiPv, depth, movetimeMs, searchMoves.join(' '));

  @override
  String toString() =>
      'EngineConfig(threads=$threads hash=${hashMb}MB multipv=$multiPv $goCommand)';
}

/// The final (or partial, if cancelled) result of a search.
class AnalysisResult {
  const AnalysisResult({
    required this.fen,
    required this.lines,
    required this.config,
    this.bestMove,
    this.cancelled = false,
    this.terminal,
    this.fromCache = false,
    this.bestSince,
  });

  final String fen;

  /// Lines sorted by MultiPV index (best first).
  final List<EngineLine> lines;
  final EngineConfig config;
  final String? bestMove;
  final bool cancelled;

  /// Set when the position has no legal moves ("checkmate" / "stalemate").
  final String? terminal;

  /// Remembered from an earlier search of the same position
  /// ([PositionCache]), not searched now.
  final bool fromCache;

  /// The depth from which the final best move stayed the best: how deep
  /// one has to look to find it («discovery depth»). Low — the move is
  /// natural; high — it is easy to miss.
  final int? bestSince;

  int get depth => lines.isEmpty ? 0 : lines.map((l) => l.depth).reduce(math.max);
}

/// Live progress of a running search.
class AnalysisProgress {
  const AnalysisProgress({
    required this.fen,
    required this.depth,
    required this.targetDepth,
    required this.lines,
    this.nps,
  });

  final String fen;
  final int depth;
  final int? targetDepth;
  final List<EngineLine> lines;
  final int? nps;
}
