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
  });

  final int multipv;
  final int depth;
  final int? seldepth;
  final EngineScore score;
  final List<String> pvUci;
  final int? nodes;
  final int? nps;
  final ScoreBound bound;

  EngineLine copyWith({List<String>? pvUci}) => EngineLine(
        multipv: multipv,
        depth: depth,
        seldepth: seldepth,
        score: score,
        pvUci: pvUci ?? this.pvUci,
        nodes: nodes,
        nps: nps,
        bound: bound,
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
  }) : assert(depth != null || movetimeMs != null,
            'Either depth or movetime must be set');

  final int threads;
  final int hashMb;

  /// Number of alternative lines (the app uses 8–15).
  final int multiPv;

  /// Search depth limit (`go depth N`). Takes precedence over [movetimeMs].
  final int? depth;

  /// Time limit in ms (`go movetime N`).
  final int? movetimeMs;

  String get goCommand =>
      depth != null ? 'go depth $depth' : 'go movetime $movetimeMs';

  EngineConfig copyWith({
    int? threads,
    int? hashMb,
    int? multiPv,
    int? depth,
    int? movetimeMs,
    bool clearDepth = false,
    bool clearMovetime = false,
  }) =>
      EngineConfig(
        threads: threads ?? this.threads,
        hashMb: hashMb ?? this.hashMb,
        multiPv: multiPv ?? this.multiPv,
        depth: clearDepth ? null : (depth ?? this.depth),
        movetimeMs: clearMovetime ? null : (movetimeMs ?? this.movetimeMs),
      );

  @override
  bool operator ==(Object other) =>
      other is EngineConfig &&
      other.threads == threads &&
      other.hashMb == hashMb &&
      other.multiPv == multiPv &&
      other.depth == depth &&
      other.movetimeMs == movetimeMs;

  @override
  int get hashCode => Object.hash(threads, hashMb, multiPv, depth, movetimeMs);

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
  });

  final String fen;

  /// Lines sorted by MultiPV index (best first).
  final List<EngineLine> lines;
  final EngineConfig config;
  final String? bestMove;
  final bool cancelled;

  /// Set when the position has no legal moves ("checkmate" / "stalemate").
  final String? terminal;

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
