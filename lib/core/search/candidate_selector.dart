import 'dart:math' as math;

import 'package:dartchess/dartchess.dart' show Role, Square;

import '../matching/query_intents.dart';
import 'move_facts.dart';

/// A root move chosen for a targeted engine search, with the reason.
class Candidate {
  const Candidate(this.facts, this.relevance, {this.fromLlm = false, this.fromEngine = false});

  final MoveFacts facts;

  /// How well the move itself fits the query, 0..1 (before any engine
  /// verification).
  final double relevance;
  final bool fromLlm;
  final bool fromEngine;

  String get uci => facts.uci;
  String get san => facts.san;
}

/// Picks the root moves whose own character fits the query, so that
/// Stockfish can be asked about exactly those moves (`searchmoves`).
abstract final class CandidateSelector {
  /// Intents whose idea can start with the very first move; for the others
  /// (plans: minority attack, king walk…) the first move only prepares and
  /// the line has to be followed further.
  static double moveRelevance(QueryIntent i, MoveFacts f) {
    final sacKind = f.sacrificeKind;
    switch (i.id) {
      case Intents.sacrifice:
        return f.sacrifice >= 1 ? 1 : 0;
      case Intents.pawnSacrifice:
        if (sacKind == 'pawn') return 1;
        return f.sacrifice >= 1 ? 0.3 : 0;
      case Intents.pieceSacrifice:
        if (sacKind == 'piece') return 1;
        if (sacKind == 'exchange' || sacKind == 'queen') return 0.5;
        return 0;
      case Intents.exchangeSacrifice:
        if (sacKind == 'exchange') return 1;
        return sacKind == 'piece' ? 0.3 : 0;
      case Intents.queenSacrifice:
        return sacKind == 'queen' ? 1 : 0;
      case Intents.kingAttack:
        var s = 0.0;
        if (f.check) s += 0.45;
        s += math.min(0.45, f.kingZoneHits * 0.15);
        if (f.approachesKing) s += 0.15;
        if (f.stormPush) s += 0.6;
        if (f.sacrifice > 0 && (f.kingZoneHits > 0 || f.check)) s += 0.3;
        return s.clamp(0.0, 1.0);
      case Intents.mate:
        var s = 0.0;
        if (f.check) s += 0.6;
        s += math.min(0.4, f.kingZoneHits * 0.15);
        return s.clamp(0.0, 1.0);
      case Intents.checks:
      case Intents.perpetual:
        return f.check ? 1 : 0;
      case Intents.initiative:
      case Intents.sharp:
        var s = 0.0;
        if (f.check) s += 0.5;
        if (f.sacrifice > 0) s += 0.5;
        if (f.capture) s += 0.25;
        if (f.forkTargets >= 2 || f.pinCreated) s += 0.4;
        if (f.centralBreak || f.stormPush) s += 0.3;
        return s.clamp(0.0, 1.0);
      case Intents.fork:
        if (f.forkTargets >= 2) return 1;
        return f.check && f.forkTargets >= 1 ? 0.5 : 0;
      case Intents.pin:
        return f.pinCreated ? 1 : 0;
      case Intents.centerOpened:
        if (f.centralBreak) return 1;
        return f.capture && f.to.file >= 2 && f.to.file <= 5 ? 0.4 : 0;
      case Intents.openFile:
        final file = i.arg;
        if (file == null) return f.leverFiles.isNotEmpty ? 0.8 : 0;
        if (f.leverFiles.contains(file)) return 1;
        if ((f.role.name == 'rook' || f.role.name == 'queen') && f.to.file.name == file) return 0.5;
        return 0;
      case Intents.fileOpened:
        return f.leverFiles.isNotEmpty ? 0.9 : 0;
      case Intents.pawnStorm:
        return f.stormPush ? 1 : 0;
      case Intents.minorityAttack:
        return f.minorityPush ? 1 : 0;
      case Intents.passedPawn:
        if (f.newPassed) return 1;
        return f.passedPush ? 0.8 : 0;
      case Intents.promotion:
        if (f.promotion) return 1;
        return f.passedPush ? 0.7 : 0;
      case Intents.queensTraded:
        return f.queenTrade ? 1 : 0;
      case Intents.simplification:
        if (f.queenTrade) return 0.8;
        if (f.tradeOffer) return 0.9;
        return f.capture && f.sacrifice == 0 && f.materialGain == 0 ? 0.6 : 0;
      case Intents.endgame:
        if (f.queenTrade) return 1;
        return f.tradeOffer ? 0.6 : 0;
      case Intents.extraPawn:
      case Intents.materialAdvantage:
      case Intents.winning:
        if (f.materialGain >= 1) return 1;
        return f.forkTargets >= 2 ? 0.7 : 0;
      case Intents.castles:
        return f.castle ? 1 : 0;
      case Intents.kingWalk:
        if (!f.kingMove) return 0;
        return f.kingToCenter || f.endgame ? 1 : 0.4;
      case Intents.outpost:
      case Intents.weakSquares:
        return f.outpost ? 1 : 0;
      case Intents.bishopPair:
        return f.takesBishopPair ? 1 : 0;
      case Intents.oppositeBishops:
        return f.captured?.name == 'bishop' || (f.role.name == 'bishop' && f.tradeOffer) ? 0.6 : 0;
      case Intents.doubledPawns:
      case Intents.isolatedPawn:
        if (f.doublesEnemyPawns) return 1;
        return f.capture && f.leverFiles.isNotEmpty ? 0.4 : 0;
      case Intents.badBishop:
        return f.role.name == 'bishop' && f.tradeOffer ? 0.5 : 0;
      case Intents.quiet:
      case Intents.prophylaxis:
        return f.quiet ? 0.6 : 0;
      case Intents.quietMove:
        return f.quiet ? 0.8 : 0;
      case Intents.ownKingSafe:
        return f.castle ? 0.8 : (f.quiet && f.role.name != 'king' ? 0.3 : 0);
      case Intents.skewer:
        if (f.skewer) return 1;
        return f.check && (f.role == Role.bishop || f.role == Role.rook || f.role == Role.queen) ? 0.4 : 0;
      case Intents.discoveredAttack:
        return f.discovered ? 1 : 0;
      case Intents.doubleCheck:
        if (f.doubleCheck) return 1;
        return f.discovered && f.check ? 0.6 : 0;
      case Intents.backRankMate:
        // A rook or queen checking along the enemy's back rank.
        final back = f.to.rank == 0 || f.to.rank == 7;
        if (f.check && back && (f.role == Role.rook || f.role == Role.queen)) return 1;
        return f.check ? 0.4 : 0;
      case Intents.smotheredMate:
        if (f.check && f.role == Role.knight) return 1;
        return f.check && f.role == Role.queen && f.sacrifice > 0 ? 0.7 : 0;
      case Intents.hangingPiece:
        if (f.freeCapture) return 1;
        return f.materialGain >= 1 ? 0.6 : 0;
      case Intents.trappedPiece:
        if (f.materialGain >= 3) return 0.6;
        return !f.capture && f.forkTargets >= 1 ? 0.5 : 0;
      case Intents.kingInCenter:
        var s = 0.0;
        if (f.check) s += 0.5;
        if (f.centralBreak) s += 0.5;
        s += math.min(0.3, f.kingZoneHits * 0.1);
        if (f.sacrifice > 0 && (f.check || f.kingZoneHits > 0)) s += 0.2;
        return s.clamp(0.0, 1.0);
      case Intents.pawnMajority:
        if (f.newPassed) return 1;
        if (f.passedPush) return 0.6;
        return f.role == Role.pawn && !f.capture && (f.to.file <= 2 || f.to.file >= 5) ? 0.5 : 0;
      case Intents.backwardPawn:
        // Fixing the pawn: a piece onto the square in front of it, or a
        // pawn lever next to it — the line shows whether it stays behind.
        return f.outpost ? 0.5 : 0;
      case Intents.diagonalOpened:
        if (f.opensDiagonal) return 1;
        return f.role == Role.bishop && f.kingZoneHits > 0 ? 0.4 : 0;
      case Intents.minorTrade:
        return f.tradeOffer && (f.role == Role.knight || f.role == Role.bishop) ? 1 : 0;
      case Intents.rookTrade:
        return f.tradeOffer && f.role == Role.rook ? 1 : 0;
      case Intents.temporarySacrifice:
        if (f.sacrifice == 0) return 0;
        return f.check || f.forkTargets >= 1 || f.discovered ? 1 : 0.7;
      case Intents.halfOpenFile:
        final file = i.arg;
        if (f.role == Role.pawn && f.capture) return file == null || f.from.file.name == file ? 1 : 0.4;
        final major = f.role == Role.rook || f.role == Role.queen;
        return major && file != null && f.to.file.name == file ? 0.5 : 0;
      case Intents.development:
        if (f.endgame) return 0;
        final home = f.white ? 0 : 7;
        if ((f.role == Role.knight || f.role == Role.bishop) && f.from.rank == home && f.sacrifice == 0) return 1;
        return f.castle ? 0.7 : 0;
      case Intents.centralization:
        bool central(Square q) => q.file >= 2 && q.file <= 5 && q.rank >= 2 && q.rank <= 5;
        if (f.role == Role.king) return f.endgame && f.kingToCenter ? 1 : 0;
        if (f.role == Role.pawn || f.sacrifice > 0) return 0;
        return central(f.to) && !central(f.from) ? 1 : 0;
      case Intents.space:
        if (f.role != Role.pawn || f.capture) return 0;
        final rel = f.white ? f.to.rank : 7 - f.to.rank;
        return rel >= 4 ? 1 : (rel == 3 ? 0.6 : 0);
      case Intents.stalemate:
        return f.sacrifice > 0 ? 0.4 : 0;
    }
    return 0;
  }

  /// Weighted fit of a move to all intents, -1..1: negated intents
  /// subtract, so a move the query asks to avoid scores below a neutral one.
  static double score(List<QueryIntent> intents, MoveFacts f) {
    if (intents.isEmpty) return 0;
    var sum = 0.0, wsum = 0.0;
    for (final i in intents) {
      final r = moveRelevance(i, f);
      if (i.negated) {
        sum -= r * i.weight;
      } else {
        sum += r * i.weight;
        wsum += i.weight;
      }
    }
    if (wsum == 0) return sum.clamp(-1.0, 0.0);
    return (sum / wsum).clamp(-1.0, 1.0);
  }

  /// Intents that the first move can already show; for these the root
  /// search is the main tool. Others are plans and need probes deeper in
  /// the line.
  static const immediate = {
    Intents.sacrifice,
    Intents.pawnSacrifice,
    Intents.pieceSacrifice,
    Intents.exchangeSacrifice,
    Intents.queenSacrifice,
    Intents.checks,
    Intents.fork,
    Intents.pin,
    Intents.castles,
    Intents.queensTraded,
    Intents.skewer,
    Intents.discoveredAttack,
    Intents.doubleCheck,
    Intents.hangingPiece,
    Intents.minorTrade,
    Intents.rookTrade,
    Intents.temporarySacrifice,
  };

  /// Chooses up to [limit] root moves: the best-fitting ones by their own
  /// character, the moves the language model proposed and the engine's
  /// best moves (an idea often comes a move later in the best line).
  static List<Candidate> select({
    required List<QueryIntent> intents,
    required List<MoveFacts> moves,
    List<String> llmUci = const [],
    List<String> engineUci = const [],
    int limit = 8,
    int engineSlots = 2,
    Set<String> exclude = const {},
  }) {
    final byUci = {for (final m in moves) m.uci: m};
    final out = <Candidate>[];
    final used = <String>{...exclude};

    void add(Candidate c) {
      if (used.add(c.uci)) out.add(c);
    }

    final scored = [
      for (final m in moves)
        if (!exclude.contains(m.uci)) (m, score(intents, m)),
    ]..sort((a, b) {
        final c = b.$2.compareTo(a.$2);
        if (c != 0) return c;
        // Prefer forcing moves among equals: checks, captures.
        int forcing(MoveFacts f) => (f.check ? 2 : 0) + (f.capture ? 1 : 0);
        return forcing(b.$1).compareTo(forcing(a.$1));
      });

    for (final u in llmUci) {
      final m = byUci[u];
      if (m != null) add(Candidate(m, score(intents, m), fromLlm: true));
    }
    for (final (m, s) in scored) {
      if (out.length >= limit - engineSlots) break;
      if (s < 0.3) break;
      add(Candidate(m, s));
    }
    var engineAdded = 0;
    for (final u in engineUci) {
      if (engineAdded >= engineSlots || out.length >= limit) break;
      final m = byUci[u];
      if (m == null) continue;
      if (used.contains(u)) continue;
      add(Candidate(m, score(intents, m), fromEngine: true));
      engineAdded++;
    }
    return out.take(limit).toList();
  }
}
