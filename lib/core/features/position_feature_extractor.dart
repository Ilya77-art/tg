import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import 'board_ideas.dart';
import 'position_themes.dart';
import 'feature_tags.dart';
import 'position_delta.dart';
import 'position_features.dart';
import 'strategic_features.dart';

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
    return [for (var i = 0; i < sorted.length; i++) extract(sorted[i], bestScore: best, rank: i + 1)];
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
    final pawns = _pawns(ctx, endgame: phaseEnd == 'endgame');
    final kingW = _kingSafety(ctx, Side.white, tactics, phaseEnd);
    final kingB = _kingSafety(ctx, Side.black, tactics, phaseEnd);
    final endgameType = phaseEnd == 'endgame' ? _endgameType(positions.last.board) : null;
    final strategy = StrategicAnalyzer.analyze(
      positions: positions,
      moves: moves,
      label: ctx.label,
      endgame: phaseEnd == 'endgame',
    );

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
      strategy: strategy,
      delta: PositionDelta.compute(line.startFen, line.endFen),
    );
    final themes = <String>{};
    for (final (i, pos) in positions.indexed) {
      if (i > 0) {
        final role = positions[i - 1].board.roleAt(moves[i - 1].from);
        if (role != Role.pawn && role != Role.king && !line.san[i - 1].contains('x')) continue;
      }
      themes.addAll(PositionThemes.read(pos.board));
    }
    return profile.withTags([..._tags(profile), ...themes]);
  }

  // -------------------------------------------------------------- material

  static int sideMaterial(Board b, Side s) {
    var sum = 0;
    for (final r in Role.values) {
      sum += b.piecesOf(s, r).size * roleValue(r);
    }
    return sum;
  }

  static int materialBalance(Board b) => sideMaterial(b, Side.white) - sideMaterial(b, Side.black);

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

  /// Static exchange evaluation: material (pawn units) that [stm] can win by
  /// starting a capture sequence on [sq], each side always recapturing with
  /// its least valuable attacker and free to stop. 0 if nothing to win.
  static int staticExchange(Board b, Square sq, Side stm) {
    final target = b.roleAt(sq);
    if (target == null || b.pieceAt(sq)!.color == stm) return 0;
    int v(Role r) => r == Role.king ? 100 : roleValue(r);
    var occupied = b.occupied;
    final gain = <int>[];
    var onSquare = v(target);
    var side = stm;
    while (true) {
      final attackers = b.attacksTo(sq, side, occupied: occupied).intersect(occupied);
      if (attackers.isEmpty) break;
      Square? from;
      var fromValue = 1 << 20;
      for (final a in attackers.squares) {
        final av = v(b.roleAt(a)!);
        if (av < fromValue) {
          fromValue = av;
          from = a;
        }
      }
      gain.add(onSquare - (gain.isEmpty ? 0 : gain.last));
      onSquare = fromValue;
      occupied = occupied.withoutSquare(from!);
      side = side.opposite;
    }
    if (gain.isEmpty) return 0;
    for (var d = gain.length - 1; d > 0; d--) {
      gain[d - 1] = -math.max(-gain[d - 1], gain[d]);
    }
    return math.max(0, math.min(gain.first, 9));
  }

  /// Material balance after position [i] of the line with the pending
  /// recapture on the square just moved to resolved by [staticExchange].
  /// Without it every exchange shows a one-ply "deficit", and PVs cut at a
  /// fixed length ("18. Nxd6" with "18... Qxd6" left out) look like
  /// sacrifices.
  static int _settledBalance(_LineCtx c, int i) {
    final pos = c.positions[i];
    final raw = materialBalance(pos.board);
    if (i == 0) return raw;
    final win = staticExchange(pos.board, c.moves[i - 1].to, pos.turn);
    return raw + (pos.turn == Side.white ? win : -win);
  }

  MaterialProfile _material(_LineCtx c, int evalWhite) {
    final positions = c.positions;
    final start = positions.first;
    final end = positions.last;
    final balances = [for (var i = 0; i < positions.length; i++) _settledBalance(c, i)];
    final startBal = materialBalance(start.board);
    final settledBal = balances.last;

    final sacrifices = <SacrificeInfo>[];
    final unsound = <SacrificeInfo>[];
    for (final side in Side.values) {
      final sign = side == Side.white ? 1 : -1;
      final net = (settledBal - startBal) * sign;
      final evalSide = evalWhite * sign;

      // Checkpoints: positions right after one of the side's own moves.
      // A deficit that survives the side's next move is real; one that only
      // shows up between a capture and the recapture is just an exchange.
      final checkpoints = <int>[
        for (var i = 1; i < positions.length; i++)
          if (positions[i].turn != side) i,
      ];
      var minDelta = 0;
      var minIdx = checkpoints.isEmpty ? 0 : checkpoints.first;
      var persisting = 0;
      var maxPersisting = 0;
      int? firstDrop;
      for (final idx in checkpoints) {
        final d = (balances[idx] - startBal) * sign;
        if (d < minDelta) {
          minDelta = d;
          minIdx = idx;
        }
        if (d <= -1) {
          persisting++;
          maxPersisting = math.max(maxPersisting, persisting);
        } else {
          persisting = 0;
        }
        if (d <= -1 && firstDrop == null) firstDrop = idx;
      }
      // The sacrificing move is the side's last move before the deficit
      // first appeared (usually right before the opponent's capture).
      String? at;
      if (firstDrop != null) {
        var j = firstDrop;
        while (j > 1 && (balances[j - 1] - startBal) * sign <= -1) {
          j--;
        }
        final ply = c.lastPlyBy(side, before: j);
        if (ply != null) at = c.label(ply);
      } else if (net <= -1) {
        // The deficit only shows at the end of the line: blame the side's
        // move before the position where the final deficit was first reached.
        var k = positions.length - 1;
        while (k > 1 && (balances[k - 1] - startBal) * sign <= net) {
          k--;
        }
        final ply = c.lastPlyBy(side, before: k);
        if (ply != null) at = c.label(ply);
      }

      // Given by the side to move with its first or second move and never
      // compensated: an incorrect sacrifice, not a lost exchange.
      if (net <= -1 &&
          evalSide < -60 &&
          side == start.turn &&
          firstDrop != null &&
          checkpoints.take(2).contains(firstDrop)) {
        // What was given is what the first deficit shows (material won
        // back later in a losing line does not make it a pawn sacrifice).
        final given = -(balances[firstDrop] - startBal) * sign;
        final after = positions[math.min(firstDrop + 1, positions.length - 1)];
        unsound.add(
          SacrificeInfo(
            byWhite: side == Side.white,
            kind: _kindForAmount(_sacrificeKind(start, after, side), given),
            amount: given,
            temporary: false,
            atMove: at,
          ),
        );
      }

      if (net <= -1 && evalSide >= -60) {
        sacrifices.add(
          SacrificeInfo(
            byWhite: side == Side.white,
            kind: _kindForAmount(_sacrificeKind(start, end, side), -net),
            amount: -net,
            temporary: false,
            atMove: at,
          ),
        );
      } else if (minDelta <= -1 && maxPersisting >= 2 && net >= 0 && evalSide >= -60) {
        // Temporary sacrifice: down material for at least two of the side's
        // own moves, then won back.
        sacrifices.add(
          SacrificeInfo(
            byWhite: side == Side.white,
            // Count pieces one ply later: the settled balance at minIdx
            // already assumes the opponent's recapture.
            kind: _kindForAmount(
              _sacrificeKind(start, positions[math.min(minIdx + 1, positions.length - 1)], side),
              -minDelta,
            ),
            amount: -minDelta,
            temporary: true,
            atMove: at,
          ),
        );
      }
    }

    int count(Position p, Side s, Role r) => p.board.piecesOf(s, r).size;
    int lost(Side s, Role r) => math.max(0, count(start, s, r) - count(end, s, r));
    final minorW = lost(Side.white, Role.knight) + lost(Side.white, Role.bishop);
    final minorB = lost(Side.black, Role.knight) + lost(Side.black, Role.bishop);

    final queensTraded =
        count(start, Side.white, Role.queen) > 0 &&
        count(start, Side.black, Role.queen) > 0 &&
        count(end, Side.white, Role.queen) == 0 &&
        count(end, Side.black, Role.queen) == 0;
    final queensOnEnd = count(end, Side.white, Role.queen) > 0 && count(end, Side.black, Role.queen) > 0;

    final pairW = count(end, Side.white, Role.bishop) >= 2;
    final pairB = count(end, Side.black, Role.bishop) >= 2;

    return MaterialProfile(
      balanceStart: startBal,
      balanceEnd: settledBal,
      summaryEnd: materialSummary(end.board),
      sacrifices: sacrifices,
      unsoundSacrifices: unsound,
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

  /// Piece counts can be misleading when a line ends in the middle of a
  /// trade; the net amount given is not. Keeps the two consistent.
  static String _kindForAmount(String kind, int amount) {
    if (amount <= 1) return 'pawn';
    if (kind == 'queen' && amount < 6) kind = 'piece';
    if (kind == 'rook' && amount < 4) kind = 'exchange';
    if (kind == 'pawn' && amount >= 3) kind = 'piece';
    return kind;
  }

  static String _sacrificeKind(Position a, Position b, Side side) {
    int l(Side s, Role r) => math.max(0, a.board.piecesOf(s, r).size - b.board.piecesOf(s, r).size);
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
    final seenTrapped = <String>{};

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
        markers.add(
          TacticalMarker(type: 'promotion', byWhite: byWhite, text: '${c.label(i)}: превращение пешки', ply: i),
        );
      }

      // Capture immediately answered by a recapture on the same square.
      if (i > 0 && capture && c.line.san[i - 1].contains('x') && move.to == c.moves[i - 1].to) {
        forced++;
        final prevBefore = c.positions[i - 1];
        final taken = prevBefore.board.roleAt(c.moves[i - 1].to);
        final taker = prevBefore.board.roleAt(c.moves[i - 1].from);
        // Only a real trade of pieces is worth a marker; pawn recaptures
        // and intermediate steps of a capture chain are just noise.
        if (taken != null &&
            taker != null &&
            taken != Role.pawn &&
            taker != Role.pawn &&
            (roleValue(taken) - roleValue(taker)).abs() <= 1) {
          markers.add(
            TacticalMarker(
              type: 'exchange',
              byWhite: !byWhite,
              text:
                  '${c.label(i - 1)} ${c.line.san[i]}: размен '
                  '${taker.uppercaseLetter} на ${taken.uppercaseLetter}',
              ply: i - 1,
            ),
          );
        }
      }

      if (castling) continue;
      final seen = BoardIdeas.after(before, move, after)
        ..addAll(BoardIdeas.sequence(c.positions, c.moves, i));
      for (final e in seen.entries) {
        markers.add(TacticalMarker(type: e.key, byWhite: byWhite, text: '${c.label(i)}. ${e.value}', ply: i));
      }
      final dest = move.to;
      final piece = after.board.pieceAt(dest);
      if (piece == null) continue;

      // Discovered check: the checker is not the piece that moved.
      if (after.isCheck) {
        final checkers = after.checkers;
        if (checkers.isNotEmpty && !checkers.has(dest)) {
          markers.add(
            TacticalMarker(type: 'discovered_check', byWhite: byWhite, text: '${c.label(i)}: вскрытый шах', ply: i),
          );
        }
        if (checkers.size >= 2) {
          markers.add(
            TacticalMarker(type: 'double_check', byWhite: byWhite, text: '${c.label(i)}: двойной шах', ply: i),
          );
        }
      }

      // Discovered attack: the move opens a line for another piece of the
      // same side, which now hits something worth more than itself (or
      // something left without defence).
      if (!after.isCheck) {
        for (final sq
            in (after.board.bySide(side) & (after.board.bishops | after.board.rooks | after.board.queens)).squares) {
          if (sq == dest) continue;
          final slider = after.board.pieceAt(sq)!;
          final now = attacks(slider, sq, after.board.occupied) & after.board.bySide(opp);
          final was = attacks(slider, sq, before.board.occupied);
          for (final t in now.squares) {
            if (was.has(t) || !between(sq, t).has(move.from)) continue;
            final tp = after.board.pieceAt(t)!;
            final defended = after.board.attacksTo(t, opp).isNotEmpty;
            if (tp.role == Role.king) continue;
            if (roleValue(tp.role) > roleValue(slider.role) || (!defended && roleValue(tp.role) >= 3)) {
              markers.add(
                TacticalMarker(
                  type: 'discovered_attack',
                  byWhite: byWhite,
                  text: '${c.label(i)} открывает ${_pieceName(slider.role, sq)} путь к ${_pieceName(tp.role, t)}',
                  ply: i,
                ),
              );
            }
          }
        }
      }

      // Skewer: a long-range piece hits a valuable piece with a lesser one
      // behind it on the same line; the front piece steps aside and the one
      // behind is taken by the same piece next move.
      if (piece.role == Role.bishop || piece.role == Role.rook || piece.role == Role.queen) {
        final hits = attacks(piece, dest, after.board.occupied) & after.board.bySide(opp);
        for (final a in hits.squares) {
          final front = after.board.pieceAt(a)!;
          if (front.role != Role.king && front.role != Role.queen && front.role != Role.rook) continue;
          // The first piece beyond the front one, away from the attacker.
          Square? behind;
          for (final s2 in (ray(dest, a) & after.board.occupied).squares) {
            if (s2 == a || s2 == dest || !between(dest, s2).has(a)) continue;
            if (behind == null || between(a, s2).size < between(a, behind).size) behind = s2;
          }
          if (behind == null) continue;
          final back = after.board.pieceAt(behind)!;
          if (back.color != opp || back.role == Role.pawn) continue;
          if (front.role != Role.king && roleValue(back.role) > roleValue(front.role)) continue;
          final next = i + 2;
          if (next < c.moves.length && c.moves[next].from == dest && c.moves[next].to == behind) {
            markers.add(
              TacticalMarker(
                type: 'skewer',
                byWhite: byWhite,
                text:
                    '${c.label(i)}: линейный удар по ${_pieceName(front.role, a)}, '
                    'за ним ${_pieceName(back.role, behind)}',
                ply: i,
              ),
            );
          }
        }
      }

      // A piece taken for free right away: nothing defended it.
      if (i == 0 && capture && !castling) {
        final taken = before.board.pieceAt(move.to);
        if (taken != null && before.board.attacksTo(move.to, opp).isEmpty) {
          markers.add(
            TacticalMarker(
              type: 'free_capture',
              byWhite: byWhite,
              text: '${c.label(i)}: ${_pieceName(taken.role, move.to)} брошен без защиты',
              ply: i,
            ),
          );
        }
      }

      // A trapped piece: attacked, with no square to go to that is not
      // attacked, and taken a little later.
      for (final t in after.board.bySide(opp).diff(after.board.pawns | after.board.kings).squares) {
        if (after.board.attacksTo(t, side).isEmpty) continue;
        final tp = after.board.pieceAt(t)!;
        final occ = after.board.occupied.withoutSquare(t);
        final escapes = attacks(tp, t, after.board.occupied).diff(after.board.bySide(opp));
        if (escapes.squares.any((e) => after.board.attacksTo(e, side, occupied: occ).isEmpty)) continue;
        // Taken within the next two moves of this side (on any square: it
        // may run to an attacked one first).
        var taken = false;
        for (var j = i + 2; j <= i + 4 && j < c.moves.length; j += 2) {
          if (c.positions[j].board.roleAt(c.moves[j].to) == tp.role) taken = true;
        }
        if (taken && seenTrapped.add('${tp.role}${t.name}')) {
          markers.add(
            TacticalMarker(
              type: 'trapped',
              byWhite: byWhite,
              text: '${c.label(i)}: ${_pieceName(tp.role, t)} пойман',
              ply: i,
            ),
          );
        }
      }

      // Fork: the moved piece hits two or more worthwhile targets.
      final targets = attacks(piece, dest, after.board.occupied) & after.board.bySide(opp);
      final hit = <String>[];
      for (final t in targets.squares) {
        final tp = after.board.pieceAt(t)!;
        final defended = after.board.attacksTo(t, opp).isNotEmpty;
        final worth =
            tp.role == Role.king ||
            roleValue(tp.role) > roleValue(piece.role) ||
            (!defended && roleValue(tp.role) >= 3);
        if (worth) hit.add(_pieceName(tp.role, t));
      }
      if (hit.length >= 2) {
        markers.add(
          TacticalMarker(
            type: 'fork',
            byWhite: byWhite,
            text: '${c.label(i)} нападает сразу на ${hit.join(', ')}',
            ply: i,
          ),
        );
      }

      // Pins created by the moved piece.
      for (final p in pins(after.board, opp, onlyPinner: dest)) {
        if (seenPins.add(p.key)) {
          markers.add(TacticalMarker(type: 'pin', byWhite: byWhite, text: p.text, ply: i));
        }
      }
    }

    // Pins still present at the end of the line.
    final end = c.positions.last;
    for (final side in Side.values) {
      for (final p in pins(end.board, side)) {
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
          markers.add(
            TacticalMarker(
              type: 'hanging',
              byWhite: end.turn == Side.white,
              text: '${_pieceName(role, sq)} без защиты',
            ),
          );
        }
      }
    }

    final mate = end.isCheckmate;
    if (mate) {
      final last = c.moves.length - 1;
      final winnerWhite = end.turn == Side.black;
      markers.add(TacticalMarker(type: 'mate', byWhite: winnerWhite, text: 'мат', ply: last));
      final k = end.board.kingOf(end.turn);
      final checkers = end.checkers;
      if (k != null) {
        // On the back rank, by a rook or queen along it.
        final backRank = end.turn == Side.white ? 0 : 7;
        if (k.rank == backRank &&
            checkers.squares.any((s) => s.rank == backRank && (end.board.rooks | end.board.queens).has(s))) {
          markers.add(
            TacticalMarker(
              type: 'back_rank_mate',
              byWhite: winnerWhite,
              text: 'мат по последней горизонтали',
              ply: last,
            ),
          );
        }
        // By a knight, the king hemmed in by its own pieces.
        if (checkers.size == 1 && end.board.knights.has(checkers.first!)) {
          final knightHits = knightAttacks(checkers.first!);
          final around = kingAttacks(k);
          final own = around & end.board.bySide(end.turn);
          if (own.size >= 2 && around.squares.every((s) => own.has(s) || knightHits.has(s))) {
            markers.add(TacticalMarker(type: 'smothered_mate', byWhite: winnerWhite, text: 'спёртый мат', ply: last));
          }
        }
      }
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

  /// `Nc3`, `Ke8`; a pawn is just its square (`d5`), as in notation.
  static String _pieceName(Role r, Square s) => r == Role.pawn ? s.name : '${r.uppercaseLetter}${s.name}';

  /// Absolute pins (to the king) and relative pins (to the queen) of
  /// [pinnedSide]'s pieces.
  static List<({String key, String text})> pins(Board b, Side pinnedSide, {Square? onlyPinner}) {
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
        // Pinned pawns are everywhere (f7 against g8, d2 against e1) and
        // say little about the position; only pieces are reported.
        if (blRole == Role.king || blRole == Role.queen || blRole == Role.pawn) continue;
        // A piece pinned to its queen: unless it is worth more than the
        // piece pinning it (then stepping aside to trade is no loss).
        if (targetRole == Role.queen && roleValue(blRole) > roleValue(p.role)) continue;
        out.add((
          key: '${s.name}${bl.name}${t.name}',
          text:
              '${_pieceName(p.role, s)} связывает ${_pieceName(blRole, bl)} '
              'с ${_pieceName(targetRole, t)}',
        ));
      }
    }
    return out;
  }

  // ----------------------------------------------------------------- pawns

  PawnProfile _pawns(_LineCtx c, {required bool endgame}) {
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

    int centerPawns(Board b) => (b.pawns & (SquareSet.fromFile(File.d) | SquareSet.fromFile(File.e))).size;
    final cs = centerPawns(start);
    final ce = centerPawns(end);

    // A pawn storm is a middlegame attacking plan; in an endgame pawns
    // advancing towards the king are just pawns running.
    String? stormBy;
    if (!endgame && (white.stormMoves >= 2 || black.stormMoves >= 2)) {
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
    final exposureEnd = _exposure(end.board, side, status, shield, open.length, attackers, checks, phaseEnd);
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
    final kingAttack =
        moverMate ||
        moverChecks >= 2 ||
        // An exposed king after the queens are gone is an endgame king,
        // not a target ("9. Qxd8+ Nxd8" is a trade, not an attack).
        (enemy.exposure >= 6 && enemy.exposure > enemy.exposureStart && !m.queensTraded) ||
        (stormByMover && enemy.status.startsWith('castled')) ||
        (enemy.zoneAttackers >= 3 && !endgame && !m.queensTraded) ||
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
    for (final m in t.markers) {
      if (m.byWhite == mw && BoardIdeas.labels.containsKey(m.type) && !tags.contains(m.type)) tags.add(m.type);
    }
    if (moverChecks >= 2) tags.add(FeatureTags.checks);
    if (t.forcedExchanges >= 2) tags.add(FeatureTags.forcedExchanges);
    if (t.promotion) tags.add(FeatureTags.promotion);
    if (moverMate || (p.score.mate != null && (p.score.mate! > 0) == mw)) {
      tags.add(FeatureTags.mate);
    }

    final st = p.strategy;
    final mine = st.of(mw), theirs = st.of(!mw);
    if (mine.outposts.isNotEmpty) tags.add(FeatureTags.outpost);
    if (theirs.newHoles.isNotEmpty) tags.add(FeatureTags.weakSquares);
    if (theirs.badBishop) tags.add(FeatureTags.enemyBadBishop);
    if (mine.badBishop) tags.add(FeatureTags.badBishop);
    if (st.oppositeBishops) tags.add(FeatureTags.oppositeBishops);
    if (mine.minorityAttack != null) tags.add(FeatureTags.minorityAttack);
    if (mine.kingWalk != null) tags.add(FeatureTags.kingWalk);
    if (st.prophylaxis != null) tags.add(FeatureTags.prophylaxis);
    if (st.perpetualBy == moverName && p.evalForMoverCp.abs() <= 60) tags.add(FeatureTags.perpetual);
    final balStartMover = mw ? m.balanceStart : -m.balanceStart;
    if (balStartMover <= -1 && balMover <= -1 && p.evalForMoverCp >= -50 && p.plies >= 8 && moverSacs.isEmpty) {
      tags.add(FeatureTags.fortress);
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
