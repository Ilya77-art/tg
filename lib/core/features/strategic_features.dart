import 'package:dartchess/dartchess.dart';

import 'position_feature_extractor.dart' show PositionFeatureExtractor;
import 'position_features.dart' show pruneJson, sideName;

/// Positional ideas of one side along a line.
class SideStrategy {
  const SideStrategy({
    this.outposts = const [],
    this.newHoles = const [],
    this.badBishop = false,
    this.badBishopStart = false,
    this.minorityAttack,
    this.kingWalk,
    this.homeStart = 0,
    this.homeEnd = 0,
    this.centralStart = 0,
    this.centralEnd = 0,
    this.advancedStart = 0,
    this.advancedEnd = 0,
  });

  /// Own knights/bishops on outposts at the end, e.g. `Nd5`.
  final List<String> outposts;

  /// Squares in this side's camp that became holes (no own pawn can ever
  /// defend them again) during the line.
  final List<String> newHoles;
  final bool badBishop;
  final bool badBishopStart;

  /// Move that starts a minority attack, e.g. `15. b4`.
  final String? minorityAttack;

  /// King march in the endgame, e.g. `31. Ke3`.
  final String? kingWalk;

  /// Knights and bishops still on their home squares, at the start and at
  /// the end: fewer is development.
  final int homeStart;
  final int homeEnd;

  /// Knights, bishops and queens (and, in an endgame, the king) on the
  /// central squares c3–f6.
  final int centralStart;
  final int centralEnd;

  /// Pawns on this side's 5th and 6th ranks: space taken.
  final int advancedStart;
  final int advancedEnd;

  /// Minor pieces brought out during the line.
  int get developed => homeStart - homeEnd;

  Map<String, Object?> toJson() => {
        'outposts': outposts,
        'new_weak_squares': newHoles,
        'bad_bishop': badBishop,
        'minority_attack': minorityAttack,
        'king_walk': kingWalk,
        if (developed > 0) 'pieces_developed': developed,
        if (centralEnd != centralStart) 'central_pieces': '$centralStart→$centralEnd',
        if (advancedEnd != advancedStart) 'advanced_pawns': '$advancedStart→$advancedEnd',
      };
}

class StrategicProfile {
  const StrategicProfile({
    this.white = const SideStrategy(),
    this.black = const SideStrategy(),
    this.oppositeBishops = false,
    this.perpetualBy,
    this.prophylaxis,
  });

  static const none = StrategicProfile();

  final SideStrategy white;
  final SideStrategy black;

  /// One bishop each, on squares of different colours, at the end.
  final bool oppositeBishops;

  /// Side giving perpetual check (`white`/`black`).
  final String? perpetualBy;

  /// First move of the side to move if it takes away a concrete threat,
  /// e.g. `21. h3 — снимает угрозу Ng4`.
  final String? prophylaxis;

  SideStrategy of(bool white) => white ? this.white : black;

  Map<String, Object?>? toJson() => pruneJson({
        'white': white.toJson(),
        'black': black.toJson(),
        'opposite_bishops': oppositeBishops,
        'perpetual_by': perpetualBy,
        'prophylaxis': prophylaxis,
      });
}

/// Deterministic detection of positional plans along a validated line.
abstract final class StrategicAnalyzer {
  static StrategicProfile analyze({
    required List<Position> positions,
    required List<NormalMove> moves,
    required String Function(int ply) label,
    required bool endgame,
  }) {
    final start = positions.first.board;
    final end = positions.last.board;
    SideStrategy side(Side s) {
      final holesStart = holes(start, s).toSet();
      return SideStrategy(
        outposts: outposts(end, s),
        newHoles: [for (final h in holes(end, s)) if (!holesStart.contains(h)) h],
        badBishop: badBishop(end, s),
        badBishopStart: badBishop(start, s),
        minorityAttack: _minorityAttack(positions, moves, s, label),
        kingWalk: endgame || end.queens.isEmpty ? _kingWalk(positions, moves, s, label) : null,
        homeStart: piecesAtHome(start, s),
        homeEnd: piecesAtHome(end, s),
        centralStart: centralPieces(start, s, king: endgame),
        centralEnd: centralPieces(end, s, king: endgame),
        advancedStart: advancedPawns(start, s),
        advancedEnd: advancedPawns(end, s),
      );
    }

    return StrategicProfile(
      white: side(Side.white),
      black: side(Side.black),
      oppositeBishops: oppositeBishops(end),
      perpetualBy: _perpetual(positions),
      prophylaxis: _prophylaxis(positions, moves, label),
    );
  }

  static int _rel(Square sq, Side s) => s == Side.white ? sq.rank : 7 - sq.rank;

  static const _homeSquares = {
    Side.white: [Square.b1, Square.c1, Square.f1, Square.g1],
    Side.black: [Square.b8, Square.c8, Square.f8, Square.g8],
  };

  /// Knights and bishops of [s] on their starting squares.
  static int piecesAtHome(Board b, Side s) {
    final minors = b.piecesOf(s, Role.knight) | b.piecesOf(s, Role.bishop);
    return _homeSquares[s]!.where(minors.has).length;
  }

  /// Knights, bishops, queens (and the king, if [king]) of [s] on c3–f6.
  static int centralPieces(Board b, Side s, {bool king = false}) {
    var pieces = b.piecesOf(s, Role.knight) | b.piecesOf(s, Role.bishop) | b.piecesOf(s, Role.queen);
    if (king) pieces = pieces | b.piecesOf(s, Role.king);
    return pieces.squares.where((q) => q.file >= 2 && q.file <= 5 && q.rank >= 2 && q.rank <= 5).length;
  }

  /// Pawns of [s] on its 5th and 6th ranks.
  static int advancedPawns(Board b, Side s) =>
      b.piecesOf(s, Role.pawn).squares.where((q) => _rel(q, s) == 4 || _rel(q, s) == 5).length;

  /// Whether a pawn of [by] can (now or after advancing) attack [sq].
  static bool canPawnAttack(Board b, Square sq, Side by) {
    for (final p in b.piecesOf(by, Role.pawn).squares) {
      if ((p.file - sq.file).abs() != 1) continue;
      if (by == Side.white ? p.rank < sq.rank : p.rank > sq.rank) return true;
    }
    return false;
  }

  /// Knights/bishops of [s] on the 4th–6th rank, defended by a pawn and
  /// out of reach of enemy pawns.
  static List<String> outposts(Board b, Side s) {
    final out = <String>[];
    for (final role in const [Role.knight, Role.bishop]) {
      for (final sq in b.piecesOf(s, role).squares) {
        final r = _rel(sq, s);
        if (r < 3 || r > 5) continue;
        if ((pawnAttacks(s.opposite, sq) & b.piecesOf(s, Role.pawn)).isEmpty) continue;
        if (canPawnAttack(b, sq, s.opposite)) continue;
        out.add('${role.uppercaseLetter}${sq.name}');
      }
    }
    return out;
  }

  /// Central squares (files c–f) on the 3rd/4th rank of [s] that no pawn
  /// of [s] can ever defend.
  static List<String> holes(Board b, Side s) {
    if (b.piecesOf(s, Role.pawn).isEmpty) return const [];
    final out = <String>[];
    for (final rel in const [2, 3]) {
      final rank = s == Side.white ? rel : 7 - rel;
      for (var f = 2; f <= 5; f++) {
        final sq = Square.fromCoords(File(f), Rank(rank));
        if (!canPawnAttack(b, sq, s)) out.add(sq.name);
      }
    }
    return out;
  }

  /// A lone bishop hemmed in by most of its own pawns on its colour, at
  /// least two of them fixed (blocked) or in the centre.
  static bool badBishop(Board b, Side s) {
    final bishops = b.piecesOf(s, Role.bishop);
    if (bishops.size != 1) return false;
    final colour = SquareSet.darkSquares.has(bishops.first!) ? SquareSet.darkSquares : SquareSet.lightSquares;
    final pawns = b.piecesOf(s, Role.pawn);
    final same = pawns & colour;
    if (same.size < 4 || same.size * 3 < pawns.size * 2) return false;
    final enemyPawns = b.piecesOf(s.opposite, Role.pawn);
    var fixed = 0;
    for (final sq in same.squares) {
      final frontRank = sq.rank + (s == Side.white ? 1 : -1);
      final blocked = frontRank >= 0 && frontRank <= 7 && enemyPawns.has(Square.fromCoords(sq.file, Rank(frontRank)));
      if (blocked || sq.file == File.d || sq.file == File.e) fixed++;
    }
    return fixed >= 2;
  }

  static bool oppositeBishops(Board b) {
    final w = b.piecesOf(Side.white, Role.bishop);
    final k = b.piecesOf(Side.black, Role.bishop);
    if (w.size != 1 || k.size != 1) return false;
    return SquareSet.darkSquares.has(w.first!) != SquareSet.darkSquares.has(k.first!);
  }

  // Files of a wing: rook file, knight file, bishop file.
  static const _queenside = [0, 1, 2];
  static const _kingside = [7, 6, 5];

  static String? _minorityAttack(List<Position> positions, List<NormalMove> moves, Side s, String Function(int) label) {
    final b = positions.first.board;
    final enemyKing = b.kingOf(s.opposite);
    for (final wing in const [_queenside, _kingside]) {
      int count(Side side) {
        var n = 0;
        for (final f in wing) {
          n += (b.piecesOf(side, Role.pawn) & SquareSet.fromFile(File(f))).size;
        }
        return n;
      }

      final own = count(s), enemy = count(s.opposite);
      if (own < 1 || own >= enemy) continue;
      if (enemyKing != null && wing.contains(enemyKing.file)) continue; // that is a pawn storm
      for (var i = 0; i < moves.length; i++) {
        final pos = positions[i];
        if (pos.turn != s) continue;
        final m = moves[i];
        // The b-pawn (g-pawn) leads the attack: b4-b5 or b5xc6. A lone a4
        // is space or prophylaxis, c4 a central break, and recapturing a
        // piece towards the centre is not the plan.
        if (pos.board.roleAt(m.from) != Role.pawn || m.from.file != wing[1]) continue;
        final target = pos.board.pieceAt(m.to);
        final advance = target == null && m.from.file == m.to.file && _rel(m.to, s) >= 3;
        final pawnTrade = target != null && target.role == Role.pawn && _rel(m.to, s) >= 4;
        if (advance || pawnTrade) return label(i);
      }
    }
    return null;
  }

  static String? _kingWalk(List<Position> positions, List<NormalMove> moves, Side s, String Function(int) label) {
    int? first;
    Square? from, to;
    var steps = 0;
    for (var i = 0; i < moves.length; i++) {
      final pos = positions[i];
      if (pos.turn != s) continue;
      final m = moves[i];
      if (pos.board.roleAt(m.from) != Role.king || (m.from.file - m.to.file).abs() > 1) continue;
      if (pos.isCheck) continue; // running from checks is not a plan
      steps++;
      first ??= i;
      from ??= m.from;
      to = m.to;
    }
    if (steps < 2 || from == null || to == null) return null;
    final gain = _rel(to, s) - _rel(from, s);
    final central = to.file >= 2 && to.file <= 5 && _rel(to, s) >= 2;
    if (gain >= 2 || (central && _rel(from, s) <= 1)) return label(first!);
    return null;
  }

  static String? _perpetual(List<Position> positions) {
    final seen = <String, int>{};
    for (var i = 0; i < positions.length; i++) {
      final key = positions[i].fen.split(' ').take(2).join(' ');
      final prev = seen[key];
      if (prev != null && i - prev >= 4) {
        // Every move of one side inside the cycle gives check.
        for (final side in Side.values) {
          var moves = 0;
          var checks = 0;
          for (var j = prev; j < i; j++) {
            if (positions[j].turn != side) continue;
            moves++;
            if (positions[j + 1].isCheck) checks++;
          }
          if (moves >= 2 && checks == moves) return sideName(side == Side.white);
        }
      }
      seen[key] ??= i;
    }
    return null;
  }

  /// Captures that win material (static exchange ≥ 2) or mate in one for
  /// the side to move in [pos]; value 100 for mate.
  static Map<String, int> threats(Position pos) {
    final out = <String, int>{};
    for (final e in pos.legalMoves.entries) {
      final from = e.key;
      final role = pos.board.roleAt(from);
      for (final to in e.value.squares) {
        final promo = role == Role.pawn && (to.rank == 0 || to.rank == 7) ? Role.queen : null;
        final m = NormalMove(from: from, to: to, promotion: promo);
        var value = 0;
        final target = pos.board.pieceAt(to);
        if (target != null && target.color != pos.turn) {
          value = _see(pos.board, to, pos.turn);
          if (value < 2) value = 0;
        }
        if (value == 0) {
          final after = pos.play(m);
          if (after.isCheckmate) value = 100;
        }
        if (value > 0) out[m.uci] = value;
      }
    }
    return out;
  }

  static int _see(Board b, Square sq, Side stm) => PositionFeatureExtractor.staticExchange(b, sq, stm);

  static String? _prophylaxis(List<Position> positions, List<NormalMove> moves, String Function(int) label) {
    if (moves.isEmpty) return null;
    final start = positions.first;
    if (start.isCheck) return null;
    final first = moves.first;
    final san = label(0);
    if (RegExp(r'[x+#=]').hasMatch(san)) return null;
    final Position nullPos;
    try {
      final setup = Setup.parseFen(start.fen);
      nullPos = Chess.fromSetup(Setup(
        board: setup.board,
        turn: setup.turn.opposite,
        castlingRights: setup.castlingRights,
        halfmoves: setup.halfmoves,
        fullmoves: setup.fullmoves,
      ));
    } catch (_) {
      return null;
    }
    final before = threats(nullPos);
    if (before.isEmpty) return null;
    final worst = before.entries.reduce((a, b) => a.value >= b.value ? a : b);
    final threatMove = Move.parse(worst.key)! as NormalMove;
    if (threatMove.to == first.from) return null; // the piece simply ran away
    final after = threats(positions[1]);
    final worstAfter = after.values.fold(0, (a, b) => a > b ? a : b);
    if (worstAfter >= worst.value) return null;
    final threatSan = nullPos.makeSan(threatMove).$2;
    return '$san — снимает угрозу $threatSan';
  }
}
