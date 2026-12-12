// Data model produced by PositionFeatureExtractor.
//
// Everything here is computed deterministically from the board — no LLM is
// involved. The JSON form is what gets sent to Qwen / Gemini, so keys are
// short, stable snake_case and empty values are pruned.

import '../engine/engine_models.dart';
import 'position_delta.dart';
import 'strategic_features.dart';

String sideName(bool white) => white ? 'white' : 'black';

/// Sacrifice detected along a line.
class SacrificeInfo {
  const SacrificeInfo({
    required this.byWhite,
    required this.kind,
    required this.amount,
    required this.temporary,
    this.atMove,
  });

  final bool byWhite;

  /// `pawn`, `exchange`, `piece`, `rook`, `queen`.
  final String kind;

  /// Net material given (pawn units). For temporary sacrifices — the
  /// maximum deficit reached before material was regained.
  final int amount;
  final bool temporary;

  /// Move that started the sacrifice, e.g. `14. f5`.
  final String? atMove;

  Map<String, Object?> toJson() => {
        'by': sideName(byWhite),
        'kind': kind,
        'amount': amount,
        if (temporary) 'temporary': true,
        'at': atMove,
      };
}

class MaterialProfile {
  const MaterialProfile({
    required this.balanceStart,
    required this.balanceEnd,
    required this.summaryEnd,
    required this.sacrifices,
    required this.queensTraded,
    required this.queensOnBoardEnd,
    required this.minorTrades,
    required this.rookTrades,
    required this.pawnDiffEnd,
    required this.bishopPairEnd,
    this.unsoundSacrifices = const [],
  });

  /// White minus Black, pawn units (P1 N3 B3 R5 Q9).
  final int balanceStart;
  final int balanceEnd;

  /// e.g. `R+B+5P vs R+N+4P`.
  final String summaryEnd;
  final List<SacrificeInfo> sacrifices;

  /// Material given away on purpose right at the start of the line that the
  /// engine does not consider compensated (end evaluation below −0.6 for
  /// the giving side). Kept apart from [sacrifices]: they answer a query
  /// for a sacrifice, but are never called sound.
  final List<SacrificeInfo> unsoundSacrifices;
  final bool queensTraded;
  final bool queensOnBoardEnd;
  final int minorTrades;
  final int rookTrades;

  /// White pawns minus Black pawns at the end of the line.
  final int pawnDiffEnd;

  /// `white`, `black`, `both` or `null`.
  final String? bishopPairEnd;

  int get totalTrades => minorTrades + rookTrades + (queensTraded ? 1 : 0);

  Map<String, Object?> toJson() => {
        'balance_start': balanceStart,
        'balance_end': balanceEnd,
        'end': summaryEnd,
        'sacrifices': [for (final s in sacrifices) s.toJson()],
        if (unsoundSacrifices.isNotEmpty) 'unsound_sacrifices': [for (final s in unsoundSacrifices) s.toJson()],
        'queens_traded': queensTraded,
        'minor_trades': minorTrades,
        'rook_trades': rookTrades,
        'pawn_diff_end': pawnDiffEnd,
        'bishop_pair': bishopPairEnd,
      };
}

class KingSafety {
  const KingSafety({
    required this.white,
    required this.square,
    required this.status,
    required this.castledInLine,
    required this.pawnShield,
    required this.openFilesNearKing,
    required this.zoneAttackers,
    required this.checksReceived,
    required this.inCheckEnd,
    required this.mated,
    required this.exposure,
    required this.exposureStart,
  });

  final bool white;
  final String square;

  /// `castled_kingside`, `castled_queenside`, `uncastled`, `center`,
  /// `exposed`, `active` (endgame king).
  final String status;
  final bool castledInLine;
  final int pawnShield;
  final List<String> openFilesNearKing;
  final int zoneAttackers;
  final int checksReceived;
  final bool inCheckEnd;
  final bool mated;

  /// 0 (safe) … 10 (very exposed), heuristic.
  final int exposure;
  final int exposureStart;

  Map<String, Object?> toJson() => {
        'king': square,
        'status': status,
        'castled_in_line': castledInLine,
        'pawn_shield': pawnShield,
        'open_files_near_king': openFilesNearKing,
        'zone_attackers': zoneAttackers,
        'checks_received': checksReceived,
        'in_check': inCheckEnd,
        'mated': mated,
        'exposure': exposure,
        if (exposure != exposureStart) 'exposure_start': exposureStart,
      };
}

class PawnSideProfile {
  const PawnSideProfile({
    required this.count,
    required this.isolated,
    required this.doubledFiles,
    required this.passed,
    required this.islands,
    required this.newPassed,
    required this.newIsolated,
    required this.stormMoves,
    required this.pawnCaptures,
  });

  final int count;
  final List<String> isolated;
  final List<String> doubledFiles;
  final List<String> passed;
  final int islands;
  final List<String> newPassed;
  final List<String> newIsolated;

  /// Pawn advances towards the enemy king made in the line.
  final int stormMoves;
  final int pawnCaptures;

  Map<String, Object?> toJson() => {
        'count': count,
        'isolated': isolated,
        'doubled_files': doubledFiles,
        'passed': passed,
        'islands': islands,
        'new_passed': newPassed,
        'new_isolated': newIsolated,
        'storm_moves': stormMoves,
        'pawn_captures': pawnCaptures,
      };
}

class PawnProfile {
  const PawnProfile({
    required this.white,
    required this.black,
    required this.openFilesEnd,
    required this.filesOpened,
    required this.centerPawnsStart,
    required this.centerPawnsEnd,
    required this.centerOpened,
    required this.stormBy,
  });

  final PawnSideProfile white;
  final PawnSideProfile black;
  final List<String> openFilesEnd;

  /// Files that had pawns at the start and are fully open at the end.
  final List<String> filesOpened;
  final int centerPawnsStart;
  final int centerPawnsEnd;
  final bool centerOpened;

  /// `white`, `black` or `null`.
  final String? stormBy;

  PawnSideProfile of(bool white) => white ? this.white : black;

  Map<String, Object?> toJson() => {
        'white': white.toJson(),
        'black': black.toJson(),
        'open_files': openFilesEnd,
        'files_opened': filesOpened,
        'center_pawns': '$centerPawnsStart->$centerPawnsEnd',
        'center_opened': centerOpened,
        'storm_by': stormBy,
      };
}

class TacticalMarker {
  const TacticalMarker({required this.type, required this.byWhite, required this.text, this.ply});

  /// `pin`, `fork`, `exchange`, `hanging`, `promotion`, `mate`, `discovered_check`,
  /// `double_check`, `discovered_attack`, `skewer`, `free_capture`, `trapped`,
  /// `back_rank_mate`, `smothered_mate`.
  final String type;
  final bool byWhite;

  /// Compact human/LLM readable description, e.g. `Bg5 pins Nf6 to Qd8`.
  final String text;
  final int? ply;

  Map<String, Object?> toJson() => {'type': type, 'by': sideName(byWhite), 'text': text};
}

class TacticsProfile {
  const TacticsProfile({
    required this.checksWhite,
    required this.checksBlack,
    required this.capturesWhite,
    required this.capturesBlack,
    required this.markers,
    required this.forcedExchanges,
    required this.promotion,
    required this.mateInLine,
    required this.density,
    this.stalemateInLine = false,
  });

  final int checksWhite;
  final int checksBlack;
  final int capturesWhite;
  final int capturesBlack;
  final List<TacticalMarker> markers;

  /// Capture immediately answered by a recapture on the same square.
  final int forcedExchanges;
  final bool promotion;
  final bool mateInLine;

  /// The line ends in stalemate.
  final bool stalemateInLine;

  /// (checks + captures) / plies, 0..1.
  final double density;

  int checksBy(bool white) => white ? checksWhite : checksBlack;
  Iterable<TacticalMarker> ofType(String t) => markers.where((m) => m.type == t);

  Map<String, Object?> toJson() => {
        'checks': {'white': checksWhite, 'black': checksBlack},
        'captures': {'white': capturesWhite, 'black': capturesBlack},
        'markers': [for (final m in markers) m.toJson()],
        'forced_exchanges': forcedExchanges,
        'promotion': promotion,
        'mate': mateInLine,
        if (stalemateInLine) 'stalemate': true,
        'density': double.parse(density.toStringAsFixed(2)),
      };
}

/// Feature profile of one engine line — the unit the matcher ranks.
class LineProfile {
  const LineProfile({
    required this.lineId,
    required this.rank,
    required this.movesSan,
    required this.sanList,
    required this.uci,
    required this.score,
    required this.moverWhite,
    required this.evalForMoverCp,
    required this.evalLossCp,
    required this.material,
    required this.kingWhite,
    required this.kingBlack,
    required this.pawns,
    required this.tactics,
    required this.phaseEnd,
    required this.endgameType,
    required this.tags,
    required this.plies,
    this.strategy = StrategicProfile.none,
    this.origin,
    this.delta,
  });

  final int lineId;

  /// 1 = engine's best line.
  final int rank;
  final String movesSan;
  final List<String> sanList;
  final List<String> uci;
  final EngineScore score;

  /// Side to move in the starting position.
  final bool moverWhite;

  /// Eval for the side to move, mate mapped to ±10000.
  final int evalForMoverCp;

  /// How much worse than the best line, for the side to move (>= 0).
  final int evalLossCp;
  final MaterialProfile material;
  final KingSafety kingWhite;
  final KingSafety kingBlack;
  final PawnProfile pawns;
  final TacticsProfile tactics;

  /// `opening`, `middlegame`, `endgame`.
  final String phaseEnd;
  final String? endgameType;

  /// Deterministic semantic tags (see [FeatureTags]).
  final List<String> tags;
  final int plies;

  /// Positional plans (outposts, bad bishop, minority attack, …).
  final StrategicProfile strategy;

  /// Where the line comes from when it is not an engine line, e.g.
  /// `Carlsen – Anand, 2014, 1-0` for a fragment of a master game.
  final String? origin;

  /// What the line changes on the board, start against end: weak squares,
  /// outposts, opened files and diagonals, the pawn structure, the king.
  final PositionDelta? delta;

  KingSafety king(bool white) => white ? kingWhite : kingBlack;

  LineProfile withTags(List<String> newTags) => copyWith(tags: newTags);

  LineProfile copyWith({List<String>? tags, String? origin, int? lineId, int? rank, int? evalLossCp}) => LineProfile(
        lineId: lineId ?? this.lineId,
        rank: rank ?? this.rank,
        movesSan: movesSan,
        sanList: sanList,
        uci: uci,
        score: score,
        moverWhite: moverWhite,
        evalForMoverCp: evalForMoverCp,
        evalLossCp: evalLossCp ?? this.evalLossCp,
        material: material,
        kingWhite: kingWhite,
        kingBlack: kingBlack,
        pawns: pawns,
        tactics: tactics,
        phaseEnd: phaseEnd,
        endgameType: endgameType,
        tags: tags == null ? this.tags : List.unmodifiable(tags),
        plies: plies,
        strategy: strategy,
        origin: origin ?? this.origin,
        delta: delta,
      );
  bool hasTag(String t) => tags.contains(t);

  /// Full JSON profile (pruned).
  Map<String, Object?> toJson() => pruneJson({
        'line_id': lineId,
        'rank': rank,
        'moves': movesSan,
        ...score.toJson(),
        'eval': score.format(),
        'side_to_move': sideName(moverWhite),
        'eval_for_side_to_move_cp': evalForMoverCp,
        'eval_loss_vs_best_cp': evalLossCp,
        'material': material.toJson(),
        'king_safety': {'white': kingWhite.toJson(), 'black': kingBlack.toJson()},
        'pawns': pawns.toJson(),
        'tactics': tactics.toJson(),
        'phase_end': phaseEnd,
        'endgame_type': endgameType,
        'strategy': strategy.toJson(),
        'delta': delta?.toJson(),
        'game': origin,
        'tags': tags,
      })!;

  /// Smaller profile for on-device models with a tight context window.
  Map<String, Object?> toCompactJson() {
    final markers = tactics.markers.map((m) => m.text).take(4).toList();
    return pruneJson({
      'line_id': lineId,
      'moves': movesSan,
      'eval': score.format(),
      'loss_cp': evalLossCp,
      'material': '${material.balanceStart}->${material.balanceEnd}',
      'sacrifice': material.sacrifices.isEmpty
          ? null
          : material.sacrifices
              .map((s) => '${s.by} ${s.kind}${s.temporary ? ' (temporary)' : ''} ${s.atMove ?? ''}'.trim())
              .join('; '),
      'queens_traded': material.queensTraded,
      'king_w': '${kingWhite.status}, exposure ${kingWhite.exposure}',
      'king_b': '${kingBlack.status}, exposure ${kingBlack.exposure}',
      'checks': 'W${tactics.checksWhite}/B${tactics.checksBlack}',
      'files_opened': pawns.filesOpened,
      'center_opened': pawns.centerOpened,
      'passed': [
        ...pawns.white.passed.map((s) => 'W$s'),
        ...pawns.black.passed.map((s) => 'B$s'),
      ],
      'markers': markers,
      'changes': delta?.structuralSentences().take(3).toList(),
      'phase_end': phaseEnd,
      'game': origin,
      'tags': tags,
    })!;
  }
}

extension on SacrificeInfo {
  String get by => sideName(byWhite);
}

/// Summary of the starting position, sent once per query.
class PositionContext {
  const PositionContext({
    required this.fen,
    required this.whiteToMove,
    required this.fullmove,
    required this.phase,
    required this.materialBalance,
    required this.materialSummary,
    required this.kingWhite,
    required this.kingBlack,
    required this.inCheck,
  });

  final String fen;
  final bool whiteToMove;
  final int fullmove;
  final String phase;
  final int materialBalance;
  final String materialSummary;
  final String kingWhite;
  final String kingBlack;
  final bool inCheck;

  Map<String, Object?> toJson() => pruneJson({
        'fen': fen,
        'side_to_move': sideName(whiteToMove),
        'move_number': fullmove,
        'phase': phase,
        'material_balance': materialBalance,
        'material': materialSummary,
        'king_white': kingWhite,
        'king_black': kingBlack,
        'in_check': inCheck,
      })!;
}

/// Removes nulls, `false`, empty strings, empty lists and empty maps
/// recursively (zeros are kept — they carry information).
Map<String, Object?>? pruneJson(Map<String, Object?> m) {
  Object? prune(Object? v) {
    if (v == null || v == false) return null;
    if (v is String && v.isEmpty) return null;
    if (v is Map<String, Object?>) return pruneJson(v);
    if (v is List) {
      final l = v.map(prune).where((e) => e != null).toList();
      return l.isEmpty ? null : l;
    }
    return v;
  }

  final out = <String, Object?>{};
  m.forEach((k, v) {
    final p = prune(v);
    if (p != null) out[k] = p;
  });
  return out.isEmpty ? null : out;
}
