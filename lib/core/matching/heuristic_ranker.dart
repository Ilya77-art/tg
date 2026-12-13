import 'dart:math' as math;

import '../features/motifs.dart';
import '../features/position_themes.dart';
import '../features/board_ideas.dart';


import '../features/feature_tags.dart';
import '../features/position_features.dart';
import 'query_intents.dart';

class HeuristicResult {
  const HeuristicResult({
    required this.lineId,
    required this.score,
    required this.matched,
  });

  final int lineId;

  /// 0..100
  final int score;

  /// Intents this line satisfies well (>= 0.6), strongest first.
  final List<QueryIntent> matched;
}

/// The numbers of [HeuristicRanker]: how much the fit to the request weighs
/// against soundness, and how hard a line that gives away material is
/// scaled down. Tuned on the golden set (test/golden,
/// tool/golden/REPORT.md): 70/30 with a penalty from 0.75 pawn beat the
/// former 85/15 from 1.5 pawns on the held-out puzzles and keeps every app
/// scenario (an asked-for sacrifice that loses 2.5 pawns is still found).
class RankerWeights {
  const RankerWeights({
    this.match = 70,
    this.soundness = 30,
    this.soundScale = 300,
    this.penaltyFrom = 75,
    this.penaltySpan = 450,
    this.penaltyFloor = 0.3,
    this.matchedAt = 0.6,
  });

  /// Points (of 100) for fitting the request and for soundness.
  final double match;
  final double soundness;

  /// Centipawns of loss at which soundness reaches zero.
  final double soundScale;

  /// A loss above [penaltyFrom] scales the score down linearly, to
  /// [penaltyFloor] at [penaltyFrom] + [penaltySpan].
  final double penaltyFrom;
  final double penaltySpan;
  final double penaltyFloor;

  /// An intent with this score or more counts as matched.
  final double matchedAt;

  static const defaults = RankerWeights();

  RankerWeights copyWith({
    double? match,
    double? soundness,
    double? soundScale,
    double? penaltyFrom,
    double? penaltySpan,
    double? penaltyFloor,
    double? matchedAt,
  }) => RankerWeights(
    match: match ?? this.match,
    soundness: soundness ?? this.soundness,
    soundScale: soundScale ?? this.soundScale,
    penaltyFrom: penaltyFrom ?? this.penaltyFrom,
    penaltySpan: penaltySpan ?? this.penaltySpan,
    penaltyFloor: penaltyFloor ?? this.penaltyFloor,
    matchedAt: matchedAt ?? this.matchedAt,
  );

  Map<String, double> toJson() => {
    'match': match,
    'soundness': soundness,
    'sound_scale': soundScale,
    'penalty_from': penaltyFrom,
    'penalty_span': penaltySpan,
    'penalty_floor': penaltyFloor,
    'matched_at': matchedAt,
  };

  @override
  String toString() => toJson().toString();
}

/// Deterministic ranker: scores each line profile against the intents
/// parsed from the query.
///
/// It is used (1) as the complete fallback when no LLM is available or the
/// LLM fails, (2) to pre-select candidates for the small on-device model and
/// (3) as a grounding term blended into the LLM relevance score, so that a
/// model cannot push a line to the top that plainly contradicts the facts.
abstract final class HeuristicRanker {
  static List<HeuristicResult> rank(
    List<QueryIntent> intents,
    List<LineProfile> profiles, {
    RankerWeights weights = RankerWeights.defaults,
  }) {
    final out = [for (final p in profiles) scoreLine(intents, p, weights: weights)];
    out.sort((a, b) {
      final c = b.score.compareTo(a.score);
      return c != 0 ? c : a.lineId.compareTo(b.lineId);
    });
    return out;
  }

  static HeuristicResult scoreLine(
    List<QueryIntent> intents,
    LineProfile p, {
    RankerWeights weights = RankerWeights.defaults,
  }) {
    final w = weights;
    // Soundness: how close the line is to the engine's best (0..1).
    final soundness = 1 - math.min(1.0, p.evalLossCp / w.soundScale);
    if (intents.isEmpty) {
      return HeuristicResult(
        lineId: p.lineId,
        score: (25 + 60 * soundness).round(),
        matched: const [],
      );
    }

    var sum = 0.0, wsum = 0.0;
    final matched = <(QueryIntent, double)>[];
    for (final i in QueryIntent.bestOf(intents, (i) => intentScore(i, p))) {
      var s = intentScore(i, p).clamp(0.0, 1.0);
      if (i.negated) s = 1 - s;
      sum += s * i.weight;
      wsum += i.weight;
      if (s >= w.matchedAt) matched.add((i, s));
    }
    final match = wsum == 0 ? 0.0 : sum / wsum;
    matched.sort((a, b) => b.$2.compareTo(a.$2));
    // A line that throws away more than [RankerWeights.penaltyFrom] against
    // the engine's best is a mistake, not a scenario to play for: scale it
    // down hard so that an outright blunder never outranks a sound line.
    final loss = p.evalLossCp;
    final penalty = loss <= w.penaltyFrom
        ? 1.0
        : (1 - (loss - w.penaltyFrom) / w.penaltySpan).clamp(w.penaltyFloor, 1.0);
    final total = w.match + w.soundness;
    final score = ((100 * (w.match * match + w.soundness * soundness) / total) * penalty).round().clamp(0, 100);
    return HeuristicResult(
      lineId: p.lineId,
      score: score,
      matched: [for (final m in matched) m.$1],
    );
  }

  /// A nearest match may lack a desired motif, but must never reverse an
  /// explicit exclusion. Weak suggestions from a model cannot veto a line.
  static bool allowed(List<QueryIntent> intents, LineProfile p) {
    for (final i in intents) {
      if (i.weight < 0.7 || i.alternative != null) continue;
      if (i.negated) {
        if (i.id == Intents.simplification && p.material.totalTrades > 0) return false;
        if (intentScore(i, p) >= 0.5) return false;
      } else if (i.id == Intents.queensKept && !p.material.queensOnBoardEnd) {
        return false;
      }
    }
    return true;
  }

  /// How well [p] satisfies a single (non-negated) intent, 0..1.
  static double intentScore(QueryIntent i, LineProfile p) {
    final mw = p.moverWhite;
    final sacs = p.material.sacrifices.where((s) => s.byWhite == mw).toList();
    final enemyKing = p.king(!mw);
    final ownKing = p.king(mw);
    final moverChecks = p.tactics.checksBy(mw);
    final balMover = mw ? p.material.balanceEnd : -p.material.balanceEnd;
    double has(String tag) => p.hasTag(tag) ? 1 : 0;
    // A motif of the side that plays the line.
    double mine(String marker) => p.tactics.ofType(marker).any((m) => m.byWhite == mw) ? 1 : 0;

    final unsound = p.material.unsoundSacrifices.where((s) => s.byWhite == mw).toList();

    // A sound sacrifice of the asked kind fits best; one the engine
    // refutes still is what was asked for, but ranks lower.
    double sacOfKind(String kind) {
      if (sacs.any((s) => s.kind == kind && !s.temporary)) return 1;
      if (sacs.any((s) => s.kind == kind)) return 0.75;
      if (kind == 'piece' && sacs.any((s) => s.kind == 'rook')) return 0.9;
      if (unsound.any((s) => s.kind == kind || (kind == 'piece' && s.kind == 'rook'))) return 0.65;
      return sacs.isNotEmpty ? 0.45 : 0;
    }

    if (Motifs.labels.containsKey(i.id)) return Motifs.inLine(p).contains(i.id) ? 1 : 0;
    if (i.id == 'iqp' && i.arg != null) return has('iqp_${i.arg}');
    if (PositionThemes.labels.containsKey(i.id)) return has(i.id);
    if (BoardIdeas.labels.containsKey(i.id)) {
      final hit = p.tactics.ofType(i.id).where((m) => m.byWhite == mw).firstOrNull;
      return hit == null ? 0 : math.max(0.75, 1.0 - 0.04 * (hit.ply ?? 0));
    }
    switch (i.id) {
      case Intents.sacrifice:
        if (sacs.isEmpty) return unsound.isNotEmpty ? 0.65 : 0;
        return sacs.any((s) => !s.temporary) ? 1 : 0.8;
      case Intents.pawnSacrifice:
        return sacOfKind('pawn');
      case Intents.exchangeSacrifice:
        return sacOfKind('exchange');
      case Intents.pieceSacrifice:
        return sacOfKind('piece');
      case Intents.queenSacrifice:
        return sacOfKind('queen');
      case Intents.kingAttack:
        if (p.hasTag(FeatureTags.mate)) return 1;
        if (p.hasTag(FeatureTags.kingAttack)) return 0.75 + 0.08 * math.min(3, moverChecks);
        return math.min(0.55, enemyKing.exposure / 10 * 0.6 + moverChecks * 0.1);
      case Intents.mate:
        if (!p.hasTag(FeatureTags.mate)) return 0;
        if (i.arg == null) return 1;
        // A truncated PV can end before mate. Use the engine distance,
        // falling back to the played plies only if mate is on the board.
        final distance = p.score.mate?.abs() ?? (enemyKing.mated ? (p.plies + 1) ~/ 2 : null);
        return distance != null && distance.toString() == i.arg ? 1 : 0;
      case Intents.initiative:
        return math.min(
          1,
          p.tactics.density * 0.6 +
              (moverChecks > 0 ? 0.2 : 0) +
              has(FeatureTags.kingAttack) * 0.3 +
              (sacs.isNotEmpty ? 0.2 : 0),
        );
      case Intents.queensTraded:
        return has(FeatureTags.queensTraded);
      case Intents.queensKept:
        return p.material.queensOnBoardEnd ? 1 : 0;
      case Intents.simplification:
        final t = p.material.totalTrades;
        return t >= 3 ? 1 : (t == 2 ? 0.8 : (t == 1 ? 0.4 : 0));
      case Intents.endgame:
        if (p.phaseEnd == 'endgame' || p.tags.any((t) => t.startsWith('pure_'))) return 1;
        if (p.material.queensTraded) return 0.6;
        return 0;
      case Intents.extraPawn:
        if (p.hasTag(FeatureTags.extraPawn)) return 1;
        if (balMover >= 2) return 0.6;
        return balMover >= 1 ? 0.5 : 0;
      case Intents.materialAdvantage:
        if (balMover >= 2) return 1;
        return balMover >= 1 ? 0.6 : 0;
      case Intents.quiet:
        if (p.hasTag(FeatureTags.quiet)) return 1;
        var q = 1 - p.tactics.density;
        if (p.material.sacrifices.isNotEmpty) q -= 0.4;
        q -= 0.1 * (p.tactics.checksWhite + p.tactics.checksBlack);
        return q.clamp(0.0, 0.8);
      case Intents.quietMove:
        // A move with no check, capture or promotion that wins later: the
        // threat it makes is what decides.
        final first = p.sanList.isEmpty ? '' : p.sanList.first;
        if (first.isEmpty || RegExp(r'[x+#=]').hasMatch(first)) return 0;
        final gain = (mw ? 1 : -1) * (p.material.balanceEnd - p.material.balanceStart);
        if (p.hasTag(FeatureTags.mate) || gain >= 2) return 1;
        if (gain >= 1 || p.evalForMoverCp >= 300) return 0.7;
        return 0.3;
      case Intents.sharp:
        if (p.hasTag(FeatureTags.sharp)) return 1;
        return math.min(0.7, p.tactics.density * 1.4);
      case Intents.centerOpened:
        if (p.pawns.centerOpened) return 1;
        return p.pawns.centerPawnsStart - p.pawns.centerPawnsEnd >= 1 ? 0.45 : 0;
      case Intents.openFile:
        final f = i.arg;
        if (f == null) return has(FeatureTags.fileOpened);
        if (p.pawns.filesOpened.contains(f)) return 1;
        if (p.pawns.openFilesEnd.contains(f)) return 0.6;
        if (enemyKing.openFilesNearKing.contains(f)) return 0.4;
        return 0;
      case Intents.fileOpened:
        return has(FeatureTags.fileOpened);
      case Intents.pawnStorm:
        if (p.hasTag(FeatureTags.pawnStorm)) return 1;
        return p.pawns.of(mw).stormMoves == 1 ? 0.4 : 0;
      case Intents.passedPawn:
        if (p.pawns.of(mw).newPassed.isNotEmpty) return 1;
        return p.pawns.of(mw).passed.isNotEmpty ? 0.6 : 0;
      case Intents.isolatedPawn:
        if (p.hasTag('iqp')) return 1;
        if (p.pawns.of(!mw).isolated.isNotEmpty) return 1;
        return p.pawns.of(mw).isolated.isNotEmpty ? 0.7 : 0;
      case Intents.doubledPawns:
        if (p.pawns.of(!mw).doubledFiles.isNotEmpty) return 1;
        return p.pawns.of(mw).doubledFiles.isNotEmpty ? 0.6 : 0;
      case Intents.pin:
      case Intents.fork:
        // Prefer a motif created early to a coincidental one deep in a PV.
        // A pin merely found on the final board has no known onset.
        var fit = 0.0;
        for (final marker in p.tactics.ofType(i.id)) {
          if (marker.byWhite != mw) continue;
          final ply = marker.ply;
          if (i.id == Intents.fork && i.arg != null &&
              (ply == null || ply >= p.sanList.length || !i.acceptsActor(p.sanList[ply]))) {
            continue;
          }
          final strength = ply == null ? 0.65 : math.max(0.75, 1.0 - 0.04 * ply);
          fit = math.max(fit, strength);
        }
        if (fit == 0 && i.id == Intents.pin && p.tactics.ofType('pin').isNotEmpty) return 0.4;
        return fit;
      case Intents.checks:
        if (i.arg == '1') return moverChecks > 0 ? 1 : 0;
        return math.min(1, moverChecks / 2);
      case Intents.castles:
        if (i.arg != null) {
          for (var ply = 0; ply < p.sanList.length; ply += 2) {
            if (p.sanList[ply].replaceAll(RegExp(r'[+#]'), '') == i.arg) return 1;
          }
          return 0;
        }
        if (ownKing.castledInLine) return 1;
        return ownKing.status.startsWith('castled') ? 0.5 : 0;
      case Intents.promotion:
        // The global promotion tag can belong to the opponent.
        for (var ply = 0; ply < p.uci.length; ply += 2) {
          final move = p.uci[ply];
          if (move.length == 5 && (i.arg == null || move[4].toUpperCase() == i.arg)) return 1;
        }
        return 0;
      case Intents.bishopPair:
        final pair = p.material.bishopPairEnd;
        return pair == sideName(mw) ? 1 : (pair == 'both' ? 0.5 : 0);
      case Intents.best:
        return p.rank == 1 ? 1 : (1 - math.min(1.0, p.evalLossCp / 120)) * 0.9;
      case Intents.winning:
        if (p.evalForMoverCp >= 200) return 1;
        return (p.evalForMoverCp / 200).clamp(0.0, 1.0);
      case Intents.equal:
        final e = p.evalForMoverCp.abs();
        return e <= 30 ? 1 : (e <= 80 ? 0.6 : 0.2);
      case Intents.ownKingSafe:
        return 1 - ownKing.exposure / 10;
      case Intents.outpost:
        if (p.hasTag(FeatureTags.outpost)) return 1;
        return p.hasTag(FeatureTags.weakSquares) ? 0.5 : 0;
      case Intents.weakSquares:
        if (p.hasTag(FeatureTags.weakSquares)) return 1;
        return p.hasTag(FeatureTags.outpost) ? 0.6 : 0;
      case Intents.badBishop:
        if (p.hasTag(FeatureTags.enemyBadBishop)) return 1;
        final own = p.strategy.of(mw);
        return own.badBishopStart && !own.badBishop ? 0.8 : 0;
      case Intents.oppositeBishops:
        return has(FeatureTags.oppositeBishops);
      case Intents.minorityAttack:
        return has(FeatureTags.minorityAttack);
      case Intents.kingWalk:
        return has(FeatureTags.kingWalk);
      case Intents.fortress:
        if (p.hasTag(FeatureTags.fortress)) return 1;
        return p.hasTag(FeatureTags.materialDeficit) && p.evalForMoverCp >= -80 ? 0.5 : 0;
      case Intents.perpetual:
        return has(FeatureTags.perpetual);
      case Intents.prophylaxis:
        return has(FeatureTags.prophylaxis);
      case Intents.skewer:
        return mine('skewer');
      case Intents.discoveredAttack:
        return math.max(mine('discovered_attack'), math.max(mine('discovered_check'), mine('double_check')));
      case Intents.doubleCheck:
        return mine('double_check');
      case Intents.backRankMate:
        return mine('back_rank_mate');
      case Intents.smotheredMate:
        return mine('smothered_mate');
      case Intents.hangingPiece:
        return mine('free_capture');
      case Intents.trappedPiece:
        return mine('trapped');
    }
    return 0;
  }
}
