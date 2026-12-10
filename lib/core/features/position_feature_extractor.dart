import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import 'feature_tags.dart';
import 'position_features.dart';

int roleValue(Role r) => switch (r) {
      Role.pawn => 1,
      Role.knight => 3,
      Role.bishop => 3,
      Role.rook => 5,
      Role.queen => 9,
      Role.king => 0,
    };

/// Engine score as centipawns, mates mapped to ±(10000 - N).
int scoreToCp(EngineScore s) {
  final m = s.mate;
  if (m != null) return m > 0 ? 10000 - m : -10000 - m;
  return s.cp!;
}

/// Deterministic, LLM-free analysis of an engine line.
///
/// Replays the validated line with dartchess and describes the start and the
/// end position plus what happened in between: material flow (sacrifices,
/// trades), king safety, pawn structure and tactical motifs.
class PositionFeatureExtractor {
  const PositionFeatureExtractor();

  // ---------------------------------------------------------------- public

  PositionContext context(String fen) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final phase = _phase(pos);
    return PositionContext(
      fen: fen,
      whiteToMove: pos.turn == Side.white,
      fullmove: pos.fullmoves,
      phase: phase,
      materialBalance: materialBalance(pos.board),
      materialSummary: materialSummary(pos.board),
      kingWhite: _kingStatus(pos, Side.white, phase),
      kingBlack: _kingStatus(pos, Side.black, phase),
      inCheck: pos.isCheck,
    );
  }

  /// Profiles all lines. [lines] must be sorted by engine rank (best first).
  List<LineProfile> extractAll(List<ValidatedLine> lines) {
    if (lines.isEmpty) return const [];
    final sorted = [...lines]..sort((a, b) => a.lineId.compareTo(b.lineId));
    final best = sorted.first.score;
    return [
      for (var i = 0; i < sorted.length; i++)
        extract(sorted[i], bestScore: best, rank: i + 1),
    ];
  }

  LineProfile extract(ValidatedLine line, {EngineScore? bestScore, int rank = 1}) {
    final start = Chess.fromSetup(Setup.parseFen(line.startFen));
    final moverWhite = start.turn == Side.white;
    final positions = <Position>[start];
    final moves = <NormalMove>[];
    Position pos = start;
    for (final u in line.uci) {
      final m = Move.parse(u)! as NormalMove;
      pos = pos.play(m);
      moves.add(m);
      positions.add(pos);
    }

    final evalWhite = scoreToCp(line.score);
    final evalMover = moverWhite ? evalWhite : -evalWhite;
    final bestWhite = bestScore == null ? evalWhite : scoreToCp(bestScore);
    final bestMover = moverWhite ? bestWhite : -bestWhite;
    final loss = math.max(0, bestMover - evalMover);

    final ctx = _LineCtx(line, positions, moves);
    final phaseEnd = _phase(positions.last);
    final material = _material(ctx, evalWhite);
    final tactics = _tactics(ctx);
    final pawns = _pawns(ctx);
    final kingW = _kingSafety(ctx, Side.white, tactics, phaseEnd);
    final kingB = _kingSafety(ctx, Side.black, tactics, phaseEnd);
    final endgameType = phaseEnd == 'endgame' ? _endgameType(positions.last.board) : null;

    final profile = LineProfile(
      lineId: line.lineId,
      rank: rank,
      movesSan: line.formatted(),
      sanList: line.san,
      uci: line.uci,
      score: line.score,
      moverWhite: moverWhite,
      evalForMoverCp: evalMover,
      evalLossCp: loss,
      material: material,
      kingWhite: kingW,
      kingBlack: kingB,
      pawns: pawns,
      tactics: tactics,
      phaseEnd: phaseEnd,
      endgameType: endgameType,
      tags: const [],
      plies: moves.length,
    );
    return profile.withTags(_tags(profile));
  }

  // -------------------------------------------------------------- material

  static int sideMaterial(Board b, Side s) {
    var sum = 0;
    for (final r in Role.values) {
      sum += b.piecesOf(s, r).size * roleValue(r);
    }
    return sum;
  }

  static int materialBalance(Board b) =>
      sideMaterial(b, Side.white) - sideMaterial(b, Side.black);

  static String materialSummary(Board b) {
    String side(Side s) {
      final parts = <String>[];
      for (final r in const [Role.queen, Role.rook, Role.bishop, Role.knight]) {
        final n = b.piecesOf(s, r).size;
        if (n == 1) parts.add(r.uppercaseLetter);
        if (n > 1) parts.add('$n${r.uppercaseLetter}');
      }
      final p = b.piecesOf(s, Role.pawn).size;
      if (p > 0) parts.add('${p}P');
      return parts.isEmpty ? 'K' : parts.join('+');
    }

    return '${side(Side.white)} vs ${side(Side.black)}';
  }

  MaterialProfile _material(_LineCtx c, int evalWhite) {
    final positions = c.positions;
    final start = positions.first;
    final end = positions.last;
    final balances = [for (final p in positions) materialBalance(p.board)];
    final startBal = balances.first;
    final endBal = balances.last;

    final sacrifices = <SacrificeInfo>[];
    for (final side in Side.values) {
      final sign = side == Side.white ? 1 : -1;
      final net = (endBal - startBal) * sign;
      final evalSide = evalWhite * sign;

      // Checkpoints: positions where the side is to move again, i.e. after
      // the opponent had the chance to take what was offered.
      final checkpoints = <int>[
        for (var i = 2; i < positions.length; i++)
          if (positions[i].turn == side) i,
        if (positions.length > 1) positions.length - 1,
      ];
      if (checkpoints.isEmpty) continue;
      var minDelta = 0;
      var minIdx = checkpoints.first;
      int? firstDrop;
      for (final idx in checkpoints) {
        final d = (balances[idx] - startBal) * sign;
        if (d < minDelta) {
          minDelta = d;
          minIdx = idx;
        }
        if (d <= -1 && firstDrop == null) firstDrop = idx;
      }
      String? at;
      if (firstDrop != null) {
        final ply = c.lastPlyBy(side, before: firstDrop);
        if (ply != null) at = c.label(ply);
      }

      if (net <= -1 && evalSide >= -60) {
        sacrifices.add(SacrificeInfo(
          byWhite: side == Side.white,
          kind: _sacrificeKind(start, end, side),
          amount: -net,
          temporary: false,
          atMove: at,
        ));
      } else if (minDelta <= -2 && net >= 0 && evalSide >= -60) {
        sacrifices.add(SacrificeInfo(
          byWhite: side == Side.white,
          kind: _sacrificeKind(start, positions[minIdx], side),
          amount: -minDelta,
          temporary: true,
          atMove: at,
        ));
      }
    }

    int count(Position p, Side s, Role r) => p.board.piecesOf(s, r).size;
    int lost(Side s, Role r) => math.max(0, count(start, s, r) - count(end, s, r));
    final minorW = lost(Side.white, Role.knight) + lost(Side.white, Role.bishop);
    final minorB = lost(Side.black, Role.knight) + lost(Side.black, Role.bishop);

    final queensTraded = count(start, Side.white, Role.queen) > 0 &&
        count(start, Side.black, Role.queen) > 0 &&
        count(end, Side.white, Role.queen) == 0 &&
        count(end, Side.black, Role.queen) == 0;
    final queensOnEnd =
        count(end, Side.white, Role.queen) > 0 && count(end, Side.black, Role.queen) > 0;

    final pairW = count(end, Side.white, Role.bishop) >= 2;
    final pairB = count(end, Side.black, Role.bishop) >= 2;

    return MaterialProfile(
      balanceStart: startBal,
      balanceEnd: endBal,
      summaryEnd: materialSummary(end.board),
      sacrifices: sacrifices,
      queensTraded: queensTraded,
      queensOnBoardEnd: queensOnEnd,
      minorTrades: math.min(minorW, minorB),
      rookTrades: math.min(lost(Side.white, Role.rook), lost(Side.black, Role.rook)),
      pawnDiffEnd: count(end, Side.white, Role.pawn) - count(end, Side.black, Role.pawn),
      bishopPairEnd: pairW && pairB
          ? 'both'
          : pairW
              ? 'white'
              : pairB
                  ? 'black'
                  : null,
    );
  }

  static String _sacrificeKind(Position a, Position b, Side side) {
    int l(Side s, Role r) =>
        math.max(0, a.board.piecesOf(s, r).size - b.board.piecesOf(s, r).size);
    final opp = side.opposite;
    final minorS = l(side, Role.knight) + l(side, Role.bishop);
    final minorO = l(opp, Role.knight) + l(opp, Role.bishop);
    if (l(side, Role.queen) > l(opp, Role.queen)) return 'queen';
    if (l(side, Role.rook) > l(opp, Role.rook)) {
      return minorO > minorS ? 'exchange' : 'rook';
    }
    if (minorS > minorO) return 'piece';
    return 'pawn';
  }

  // --------------------------------------------------------------- tactics

  TacticsProfile _tactics(_LineCtx c) {
    var checksW = 0, checksB = 0, capW = 0, capB = 0, forced = 0;
    var promotion = false;
    final markers = <TacticalMarker>[];
    final seenPins = <String>{};

    for (var i = 0; i < c.moves.length; i++) {
      final before = c.positions[i];
      final after = c.positions[i + 1];
      final move = c.moves[i];
      final san = c.line.san[i];
      final byWhite = before.turn == Side.white;
      final side = before.turn;
      final opp = side.opposite;
      final capture = san.contains('x');
      final castling = san.startsWith('O-O');

      if (after.isCheck) byWhite ? checksW++ : checksB++;
      if (capture) byWhite ? capW++ : capB++;
      if (move.promotion != null) {
        promotion = true;
        markers.add(TacticalMarker(
          type: 'promotion',
          byWhite: byWhite,
          text: '${c.label(i)} $san promotes',
          ply: i,
        ));
      }

      // Capture immediately answered by a recapture on the same square.
      if (i > 0 && capture && c.line.san[i - 1].contains('x') && move.to == c.moves[i - 1].to) {
        forced++;
        final prevBefore = c.positions[i - 1];
        final taken = prevBefore.board.roleAt(c.moves[i - 1].to);
        final taker = prevBefore.board.roleAt(c.moves[i - 1].from);
        if (taken != null && taker != null) {
          markers.add(TacticalMarker(
            type: 'exchange',
            byWhite: !byWhite,
            text: '${c.label(i - 1)} ${c.line.san[i - 1]} ${c.line.san[i]}: '
                '${taker.uppercaseLetter} for ${taken.uppercaseLetter}',
            ply: i - 1,
          ));
        }
      }

      if (castling) continue;
      final dest = move.to;
      final piece = after.board.pieceAt(dest);
      if (piece == null) continue;

      // Discovered check: the checker is not the piece that moved.
      if (after.isCheck) {
        final checkers = after.checkers;
        if (checkers.isNotEmpty && !checkers.has(dest)) {
          markers.add(TacticalMarker(
            type: 'discovered_check',
            byWhite: byWhite,
            text: '${c.label(i)} $san discovered check',
            ply: i,
          ));
        }
      }

      // Fork: the moved piece hits two or more worthwhile targets.
      final targets = attacks(piece, dest, after.board.occupied) & after.board.bySide(opp);
      final hit = <String>[];
      for (final t in targets.squares) {
        final tp = after.board.pieceAt(t)!;
        final defended = after.board.attacksTo(t, opp).isNotEmpty;
        final worth = tp.role == Role.king ||
            roleValue(tp.role) > roleValue(piece.role) ||
            (!defended && roleValue(tp.role) >= 3);
        if (worth) hit.add(_pieceName(tp.role, t));
      }
      if (hit.length >= 2) {
        markers.add(TacticalMarker(
          type: 'fork',
          byWhite: byWhite,
          text: '${c.label(i)} $san forks ${hit.join(', ')}',
          ply: i,
        ));
      }

      // Pins created by the moved piece.
      for (final p in _pins(after.board, opp, onlyPinner: dest)) {
        if (seenPins.add(p.key)) {
          markers.add(TacticalMarker(type: 'pin', byWhite: byWhite, text: p.text, ply: i));
        }
      }
    }

    // Pins still present at the end of the line.
    final end = c.positions.last;
    for (final side in Side.values) {
      for (final p in _pins(end.board, side)) {
        if (seenPins.add(p.key)) {
          markers.add(TacticalMarker(type: 'pin', byWhite: side == Side.black, text: p.text));
        }
      }
    }

    // Undefended pieces of the side that just moved, attacked by the side to move.
    if (c.moves.isNotEmpty && !end.isCheckmate) {
      final victim = end.turn.opposite;
      for (final sq in end.board.bySide(victim).squares) {
        final role = end.board.roleAt(sq)!;
        if (role == Role.king || roleValue(role) < 3) continue;
        final attacked = end.board.attacksTo(sq, end.turn).isNotEmpty;
        final defended = end.board.attacksTo(sq, victim).isNotEmpty;
        if (attacked && !defended) {
          markers.add(TacticalMarker(
            type: 'hanging',
            byWhite: end.turn == Side.white,
            text: '${_pieceName(role, sq)} hangs',
          ));
        }
      }
    }

    final mate = end.isCheckmate;
    if (mate) {
      markers.add(TacticalMarker(
        type: 'mate',
        byWhite: end.turn == Side.black,
        text: 'checkmate',
        ply: c.moves.length - 1,
      ));
    }

    final plies = math.max(1, c.moves.length);
    return TacticsProfile(
      checksWhite: checksW,
      checksBlack: checksB,
      capturesWhite: capW,
      capturesBlack: capB,
      markers: markers,
      forcedExchanges: forced,
      promotion: promotion,
      mateInLine: mate,
      density: math.min(1.0, (checksW + checksB + capW + capB) / plies),
    );
  }

  static String _pieceName(Role r, Square s) =>
      r == Role.pawn ? 'pawn ${s.name}' : '${r.uppercaseLetter}${s.name}';

  /// Absolute pins (to the king) and relative pins (to the queen) of
  /// [pinnedSide]'s pieces.
  static List<({String key, String text})> _pins(Board b, Side pinnedSide, {Square? onlyPinner}) {
    final out = <({String key, String text})>[];
    final opp = pinnedSide.opposite;
    final targets = b.piecesOf(pinnedSide, Role.king) | b.piecesOf(pinnedSide, Role.queen);
    final sliders = b.bySide(opp) & (b.bishops | b.rooks | b.queens);
    for (final t in targets.squares) {
      final targetRole = b.roleAt(t)!;
      for (final s in sliders.squares) {
        if (onlyPinner != null && s != onlyPinner) continue;
        final p = b.pieceAt(s)!;
        final straight = s.file == t.file || s.rank == t.rank;
        final diagonal = !straight && (s.file - t.file).abs() == (s.rank - t.rank).abs();
        if (!straight && !diagonal) continue;
        if (straight && p.role != Role.rook && p.role != Role.queen) continue;
        if (diagonal && p.role != Role.bishop && p.role != Role.queen) continue;
        if (targetRole == Role.queen && p.role == Role.queen) continue;
        final blockers = between(s, t) & b.occupied;
        if (blockers.size != 1) continue;
        final bl = blockers.first!;
        if (b.sideAt(bl) != pinnedSide) continue;
        final blRole = b.roleAt(bl)!;
        if (blRole == Role.king || blRole == Role.queen) continue;
        if (targetRole == Role.queen && roleValue(blRole) >= roleValue(p.role)) continue;
        out.add((
          key: '${s.name}${bl.name}${t.name}',
          text: '${_pieceName(p.role, s)} pins ${_pieceName(blRole, bl)} '
              'to ${_pieceName(targetRole, t)}',
        ));
      }
    }
    return out;
  }

  // ----------------------------------------------------------------- pawns

  PawnProfile _pawns(_LineCtx c) {
    final start = c.positions.first.board;
    final end = c.positions.last.board;

    PawnSideProfile side(Side s) {
      final passedEnd = _passed(end, s);
      final passedStartFiles = _passed(start, s).map((q) => q.file).toSet();
      final isoEnd = _isolated(end, s);
      final isoStartFiles = _isolated(start, s).map((q) => q.file).toSet();
      var storm = 0, pawnCaps = 0;
      for (var i = 0; i < c.moves.length; i++) {
        final before = c.positions[i];
        if (before.turn != s) continue;
        final m = c.moves[i];
        if (before.board.roleAt(m.from) != Role.pawn) continue;
        if (c.line.san[i].contains('x')) pawnCaps++;
        final enemyKing = before.board.kingOf(s.opposite);
        if (enemyKing == null) continue;
        final advanced = s == Side.white ? m.to.rank >= 3 : m.to.rank <= 4;
        final onWing = enemyKing.file <= 2 || enemyKing.file >= 5;
        if (advanced && onWing && (m.to.file - enemyKing.file).abs() <= 1) storm++;
      }
      return PawnSideProfile(
        count: end.piecesOf(s, Role.pawn).size,
        isolated: [for (final q in isoEnd) q.name],
        doubledFiles: _doubled(end, s),
        passed: [for (final q in passedEnd) q.name],
        islands: _islands(end, s),
        newPassed: [
          for (final q in passedEnd)
            if (!passedStartFiles.contains(q.file)) q.name,
        ],
        newIsolated: [
          for (final q in isoEnd)
            if (!isoStartFiles.contains(q.file)) q.name,
        ],
        stormMoves: storm,
        pawnCaptures: pawnCaps,
      );
    }

    final white = side(Side.white);
    final black = side(Side.black);
    final openStart = _openFiles(start).toSet();
    final openEnd = _openFiles(end);
    final opened = [
      for (final f in openEnd)
        if (!openStart.contains(f)) f,
    ];
    // Files that became half-open for the side to move (own pawn gone).
    final mover = c.positions.first.turn;
    for (final f in File.values) {
      final fileSet = SquareSet.fromFile(f);
      final ownBefore = (start.piecesOf(mover, Role.pawn) & fileSet).isNotEmpty;
      final ownAfter = (end.piecesOf(mover, Role.pawn) & fileSet).isNotEmpty;
      if (ownBefore && !ownAfter && !opened.contains(f.name)) opened.add(f.name);
    }
    opened.sort();

    int centerPawns(Board b) =>
        (b.pawns & (SquareSet.fromFile(File.d) | SquareSet.fromFile(File.e))).size;
    final cs = centerPawns(start);
    final ce = centerPawns(end);

    String? stormBy;
    if (white.stormMoves >= 2 || black.stormMoves >= 2) {
      stormBy = white.stormMoves >= black.stormMoves ? 'white' : 'black';
    }

    return PawnProfile(
      white: white,
      black: black,
      openFilesEnd: openEnd,
      filesOpened: opened,
      centerPawnsStart: cs,
      centerPawnsEnd: ce,
      centerOpened: opened.contains('d') || opened.contains('e') || cs - ce >= 2,
      stormBy: stormBy,
    );
  }

  static List<String> _openFiles(Board b) => [
        for (final f in File.values)
          if ((b.pawns & SquareSet.fromFile(f)).isEmpty) f.name,
      ];

  static List<Square> _passed(Board b, Side s) {
    final enemy = b.piecesOf(s.opposite, Role.pawn);
    final out = <Square>[];
    for (final sq in b.piecesOf(s, Role.pawn).squares) {
      var blocked = false;
      for (final e in enemy.squares) {
        if ((e.file - sq.file).abs() > 1) continue;
        if (s == Side.white ? e.rank > sq.rank : e.rank < sq.rank) {
          blocked = true;
          break;
        }
      }
      if (!blocked) out.add(sq);
    }
    return out;
  }

  static List<Square> _isolated(Board b, Side s) {
    final pawns = b.piecesOf(s, Role.pawn);
    final out = <Square>[];
    for (final sq in pawns.squares) {
      var neighbour = false;
      for (final df in const [-1, 1]) {
        final f = sq.file + df;
        if (f < 0 || f > 7) continue;
        if ((pawns & SquareSet.fromFile(File(f))).isNotEmpty) neighbour = true;
      }
      if (!neighbour) out.add(sq);
    }
    return out;
  }

  static List<String> _doubled(Board b, Side s) => [
        for (final f in File.values)
          if ((b.piecesOf(s, Role.pawn) & SquareSet.fromFile(f)).size >= 2) f.name,
      ];

  static int _islands(Board b, Side s) {
    var islands = 0;
    var inIsland = false;
    for (final f in File.values) {
      final has = (b.piecesOf(s, Role.pawn) & SquareSet.fromFile(f)).isNotEmpty;
      if (has && !inIsland) islands++;
      inIsland = has;
    }
    return islands;
  }

  // ----------------------------------------------------------- king safety

  static String _kingStatus(Position pos, Side side, String phase) {
    final k = pos.board.kingOf(side);
    if (k == null) return 'none';
    final backRank = side == Side.white ? 0 : 7;
    String status;
    if (k.rank == backRank && k.file >= 6) {
      status = 'castled_kingside';
    } else if (k.rank == backRank && k.file <= 2) {
      status = 'castled_queenside';
    } else if (k.rank == backRank) {
      final rights = pos.castles.castlingRights & SquareSet.backrankOf(side);
      status = rights.isNotEmpty ? 'uncastled' : 'center';
    } else {
      status = 'exposed';
    }
    if (phase == 'endgame' && (status == 'exposed' || status == 'center')) status = 'active';
    return status;
  }

  KingSafety _kingSafety(_LineCtx c, Side side, TacticsProfile t, String phaseEnd) {
    final start = c.positions.first;
    final end = c.positions.last;
    final ks = end.board.kingOf(side) ?? Square.e1;
    final status = _kingStatus(end, side, phaseEnd);
    final shield = _pawnShield(end.board, side);
    final open = _openNearKing(end.board, side);
    final attackers = _zoneAttackers(end.board, side);
    final checks = t.checksBy(side == Side.black);
    final castledInLine = [
      for (var i = 0; i < c.moves.length; i++)
        if (c.positions[i].turn == side && c.line.san[i].startsWith('O-O')) i,
    ].isNotEmpty;

    final phaseStart = _phase(start);
    final exposureEnd = _exposure(
      end.board,
      side,
      status,
      shield,
      open.length,
      attackers,
      checks,
      phaseEnd,
    );
    final statusStart = _kingStatus(start, side, phaseStart);
    final exposureStart = _exposure(
      start.board,
      side,
      statusStart,
      _pawnShield(start.board, side),
      _openNearKing(start.board, side).length,
      _zoneAttackers(start.board, side),
      0,
      phaseStart,
    );

    return KingSafety(
      white: side == Side.white,
      square: ks.name,
      status: status,
      castledInLine: castledInLine,
      pawnShield: shield,
      openFilesNearKing: open,
      zoneAttackers: attackers,
      checksReceived: checks,
      inCheckEnd: end.turn == side && end.isCheck,
      mated: end.turn == side && end.isCheckmate,
      exposure: exposureEnd,
      exposureStart: exposureStart,
    );
  }

  static int _pawnShield(Board b, Side side) {
    final k = b.kingOf(side);
    if (k == null) return 0;
    final dir = side == Side.white ? 1 : -1;
    var n = 0;
    for (var df = -1; df <= 1; df++) {
      final f = k.file + df;
      if (f < 0 || f > 7) continue;
      for (var dr = 1; dr <= 2; dr++) {
        final r = k.rank + dr * dir;
        if (r < 0 || r > 7) continue;
        final sq = Square(f | (r << 3));
        final p = b.pieceAt(sq);
        if (p != null && p.role == Role.pawn && p.color == side) {
          n++;
          break;
        }
      }
    }
    return n;
  }

  static List<String> _openNearKing(Board b, Side side) {
    final k = b.kingOf(side);
    if (k == null) return const [];
    return [
      for (var df = -1; df <= 1; df++)
        if (k.file + df >= 0 &&
            k.file + df <= 7 &&
            (b.piecesOf(side, Role.pawn) & SquareSet.fromFile(File(k.file + df))).isEmpty)
          File(k.file + df).name,
    ];
  }

  static int _zoneAttackers(Board b, Side side) {
    final k = b.kingOf(side);
    if (k == null) return 0;
    final zone = kingAttacks(k).withSquare(k);
    var attackers = SquareSet.empty;
    for (final sq in zone.squares) {
      attackers = attackers | b.attacksTo(sq, side.opposite);
    }
    // Pawns and the enemy king are not "attackers" in the attacking sense.
    attackers = attackers.diff(b.kings).diff(b.pawns);
    return attackers.size;
  }

  static int _exposure(
    Board b,
    Side side,
    String status,
    int shield,
    int openFiles,
    int attackers,
    int checks,
    String phase,
  ) {
    final enemyQueen = b.piecesOf(side.opposite, Role.queen).isNotEmpty;
    var e = (3 - shield).clamp(0, 3) * 1.2 + openFiles * 1.2 + attackers * 0.8 + checks * 0.6;
    if ((status == 'center' || status == 'exposed') && enemyQueen) e += 2;
    if (status == 'uncastled' && enemyQueen) e += 1;
    if (phase == 'endgame') e *= 0.5;
    return e.round().clamp(0, 10);
  }

  // ----------------------------------------------------------------- phase

  static String _phase(Position pos) {
    var nonPawn = 0;
    for (final side in Side.values) {
      for (final r in const [Role.knight, Role.bishop, Role.rook, Role.queen]) {
        nonPawn += pos.board.piecesOf(side, r).size * roleValue(r);
      }
    }
    final queens = pos.board.queens.size;
    if ((queens == 0 && nonPawn <= 26) || nonPawn <= 18) return 'endgame';
    if (pos.fullmoves <= 12 && nonPawn >= 56) return 'opening';
    return 'middlegame';
  }

  static String _endgameType(Board b) {
    final present = <Role>{
      for (final r in const [Role.knight, Role.bishop, Role.rook, Role.queen])
        if (b.byRole(r).isNotEmpty) r,
    };
    if (present.isEmpty) return 'pawn_endgame';
    if (present.length == 1) {
      return switch (present.first) {
        Role.rook => 'rook_endgame',
        Role.bishop => 'bishop_endgame',
        Role.knight => 'knight_endgame',
        Role.queen => 'queen_endgame',
        _ => 'mixed_endgame',
      };
    }
    if (!present.contains(Role.rook) && !present.contains(Role.queen)) {
      return 'minor_piece_endgame';
    }
    if (!present.contains(Role.queen)) return 'rook_and_minor_endgame';
    return 'mixed_endgame';
  }

  // ------------------------------------------------------------------ tags

  static List<String> _tags(LineProfile p) {
    final tags = <String>[];
    final mw = p.moverWhite;
    final moverName = sideName(mw);
    final own = p.king(mw);
    final enemy = p.king(!mw);
    final t = p.tactics;
    final m = p.material;
    final endgame = p.phaseEnd == 'endgame';

    final moverSacs = m.sacrifices.where((s) => s.byWhite == mw).toList();
    for (final s in moverSacs) {
      final kindTag = switch (s.kind) {
        'pawn' => FeatureTags.pawnSacrifice,
        'exchange' => FeatureTags.exchangeSacrifice,
        'queen' => FeatureTags.queenSacrifice,
        _ => FeatureTags.pieceSacrifice,
      };
      tags.add(kindTag);
      if (s.temporary) tags.add(FeatureTags.temporarySacrifice);
    }
    if (m.sacrifices.any((s) => s.byWhite != mw)) tags.add(FeatureTags.opponentSacrifice);

    final moverChecks = t.checksBy(mw);
    final moverMate = t.mateInLine && enemy.mated;
    final stormByMover = p.pawns.stormBy == moverName;
    final kingAttack = moverMate ||
        moverChecks >= 2 ||
        (enemy.exposure >= 6 && enemy.exposure > enemy.exposureStart) ||
        (stormByMover && enemy.status.startsWith('castled')) ||
        (enemy.zoneAttackers >= 3 && !endgame) ||
        (moverSacs.isNotEmpty && (moverChecks >= 1 || enemy.exposure >= 5));
    if (kingAttack && !endgame) tags.add(FeatureTags.kingAttack);
    if (stormByMover) tags.add(FeatureTags.pawnStorm);
    if (!endgame && (enemy.status == 'center' || enemy.status == 'exposed')) {
      tags.add(FeatureTags.enemyKingInCenter);
    }
    if (!endgame && own.exposure >= 6) tags.add(FeatureTags.ownKingExposed);
    if (own.castledInLine) tags.add(FeatureTags.castles);

    if (m.queensTraded) tags.add(FeatureTags.queensTraded);
    if (m.queensOnBoardEnd) tags.add(FeatureTags.queensKept);
    if (m.totalTrades >= 2) tags.add(FeatureTags.simplification);

    if (p.pawns.centerOpened) tags.add(FeatureTags.centerOpened);
    if (p.pawns.filesOpened.isNotEmpty) {
      tags.add(FeatureTags.fileOpened);
      for (final f in p.pawns.filesOpened) {
        tags.add(FeatureTags.openFile(f));
      }
    }
    if (p.pawns.of(mw).newPassed.isNotEmpty) tags.add(FeatureTags.passedPawnCreated);
    if (p.pawns.white.isolated.isNotEmpty || p.pawns.black.isolated.isNotEmpty) {
      tags.add(FeatureTags.isolatedPawn);
    }
    if (p.pawns.white.doubledFiles.isNotEmpty || p.pawns.black.doubledFiles.isNotEmpty) {
      tags.add(FeatureTags.doubledPawns);
    }

    if (endgame) tags.add(FeatureTags.endgame);
    final balMover = mw ? m.balanceEnd : -m.balanceEnd;
    final pawnDiffMover = mw ? m.pawnDiffEnd : -m.pawnDiffEnd;
    if (pawnDiffMover >= 1 && balMover >= 1 && balMover <= 2) tags.add(FeatureTags.extraPawn);
    if (balMover >= 2) tags.add(FeatureTags.materialAdvantage);
    if (balMover <= -1) tags.add(FeatureTags.materialDeficit);

    final totalChecks = t.checksWhite + t.checksBlack;
    final totalCaptures = t.capturesWhite + t.capturesBlack;
    final anySac = m.sacrifices.isNotEmpty;
    if (totalChecks == 0 && totalCaptures <= 2 && !anySac && t.density < 0.25) {
      tags.add(FeatureTags.quiet);
    }
    if (t.density >= 0.45 || anySac || totalChecks >= 3 || t.mateInLine) {
      tags.add(FeatureTags.sharp);
    }
    if (t.ofType('pin').any((x) => x.byWhite == mw)) tags.add(FeatureTags.pin);
    if (t.ofType('fork').any((x) => x.byWhite == mw)) tags.add(FeatureTags.fork);
    if (moverChecks >= 2) tags.add(FeatureTags.checks);
    if (t.forcedExchanges >= 2) tags.add(FeatureTags.forcedExchanges);
    if (t.promotion) tags.add(FeatureTags.promotion);
    if (moverMate || (p.score.mate != null && (p.score.mate! > 0) == mw)) {
      tags.add(FeatureTags.mate);
    }

    if (p.evalForMoverCp >= 200) tags.add(FeatureTags.winning);
    if (p.evalForMoverCp.abs() <= 60) tags.add(FeatureTags.equal);
    if (p.evalForMoverCp <= -100) tags.add(FeatureTags.worse);
    if (p.rank == 1) tags.add(FeatureTags.bestLine);
    return tags;
  }
}

/// Replayed line with helpers.
class _LineCtx {
  _LineCtx(this.line, this.positions, this.moves);

  final ValidatedLine line;
  final List<Position> positions;
  final List<NormalMove> moves;

  String label(int ply) => '${SanFormatter.moveLabel(line.startFen, ply)} ${line.san[ply]}';

  /// Index of the last ply made by [side] strictly before position [before].
  int? lastPlyBy(Side side, {required int before}) {
    for (var i = before - 1; i >= 0; i--) {
      if (positions[i].turn == side) return i;
    }
    return null;
  }
}
