import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../features/motifs.dart';
import '../features/position_themes.dart';
import '../features/board_ideas.dart';
import '../chess/game_tree.dart';
import '../features/position_feature_extractor.dart';

/// What a single legal move does, computed without an engine.
///
/// These facts let the app turn a query ("жертва фигуры", "вскрыть линию f",
/// "атака меньшинства") into a short list of root moves that Stockfish is
/// then asked to examine with `go … searchmoves`, instead of hoping that the
/// idea shows up among the engine's few best lines.
class MoveFacts {
  const MoveFacts({
    required this.uci,
    required this.san,
    required this.role,
    required this.from,
    required this.to,
    this.captured,
    this.check = false,
    this.castle = false,
    this.promotion = false,
    this.sacrifice = 0,
    this.sacrificedRole,
    this.materialGain = 0,
    this.kingZoneHits = 0,
    this.approachesKing = false,
    this.forkTargets = 0,
    this.pinCreated = false,
    this.ideas = const {},
    this.themes = const {},
    this.start,
    this.centralBreak = false,
    this.leverFiles = const {},
    this.stormPush = false,
    this.minorityPush = false,
    this.passedPush = false,
    this.newPassed = false,
    this.queenTrade = false,
    this.tradeOffer = false,
    this.outpost = false,
    this.kingMove = false,
    this.kingToCenter = false,
    this.doublesEnemyPawns = false,
    this.takesBishopPair = false,
    this.endgame = false,
    this.discovered = false,
    this.doubleCheck = false,
    this.skewer = false,
    this.freeCapture = false,
  });

  /// The move opens a line for another piece of the same side, which now
  /// gives check or hits something worth more than itself.
  final bool discovered;
  final bool doubleCheck;

  /// A long-range piece hits a king, queen or rook with another piece
  /// behind it on the same line.
  final bool skewer;

  /// Takes a piece nothing defended.
  final bool freeCapture;

  /// Standard UCI (castling as `e1g1`), as Stockfish expects it.
  final String uci;
  final String san;
  final Role role;
  final Square from;
  final Square to;
  final Role? captured;
  final bool check;
  final bool castle;
  final bool promotion;

  /// Net material (pawn units) the opponent can win after the move.
  final int sacrifice;

  /// The most valuable piece that is offered.
  final Role? sacrificedRole;

  /// Material the move wins outright (captured minus what is lost back).
  final int materialGain;

  /// Squares around the enemy king the moved piece attacks.
  final int kingZoneHits;
  final bool approachesKing;

  /// Enemy pieces attacked by the moved piece that it can win (more
  /// valuable, undefended, or the king).
  final int forkTargets;
  final bool pinCreated;
  final Set<String> ideas;
  final Set<String> themes;
  final Position? start;
  static final _computed = Expando<Set<String>>();
  Set<String> get motifs {
    final p=start;
    if (p==null) return const {};
    return _computed[this] ??= _after(p);
  }
  Set<String> _after(Position p) {
    final m=Move.parse(uci)! as NormalMove;
    final a=p.play(m);
    return Motifs.read(a,p.turn)..addAll(Motifs.events(p,m,a));
  }

  /// A pawn move that attacks or takes a pawn in the centre (c–f files).
  final bool centralBreak;

  /// Files that the move may open (pawn captures and pawn levers).
  final Set<String> leverFiles;
  final bool stormPush;
  final bool minorityPush;
  final bool passedPush;
  final bool newPassed;
  final bool queenTrade;
  final bool tradeOffer;
  final bool outpost;
  final bool kingMove;
  final bool kingToCenter;
  final bool doublesEnemyPawns;
  final bool takesBishopPair;
  final bool endgame;

  bool get capture => captured != null;
  bool get quiet => !capture && !check && sacrifice == 0 && !promotion;

  /// Kind of the sacrifice in the app's vocabulary.
  String? get sacrificeKind {
    if (sacrifice <= 0) return null;
    final r = sacrificedRole;
    if (r == Role.queen) return 'queen';
    if (r == Role.rook) return sacrifice <= 3 ? 'exchange' : 'piece';
    if (r == Role.knight || r == Role.bishop) return sacrifice >= 2 ? 'piece' : 'pawn';
    return 'pawn';
  }

  /// Short Russian description for the planning prompt.
  String describe() {
    final parts = <String>[];
    if (check) parts.add('шах');
    if (capture) parts.add('взятие');
    final k = sacrificeKind;
    if (k != null) {
      parts.add(switch (k) {
        'queen' => 'жертва ферзя',
        'exchange' => 'жертва качества',
        'piece' => 'жертва фигуры',
        _ => 'жертва пешки',
      });
    }
    if (materialGain > 0) parts.add('выигрыш материала');
    if (forkTargets >= 2) parts.add('вилка');
    for (final id in ideas) {
      parts.add(BoardIdeas.labels[id]!);
    }
    if (pinCreated) parts.add('связка');
    if (doubleCheck) {
      parts.add('двойной шах');
    } else if (discovered) {
      parts.add('вскрытое нападение');
    }
    if (skewer) parts.add('линейный удар');
    if (freeCapture) parts.add('берёт незащищённую фигуру');
    if (kingZoneHits >= 2) parts.add('к королю');
    if (centralBreak) parts.add('прорыв в центре');
    if (stormPush) parts.add('штурм');
    if (minorityPush) parts.add('атака меньшинства');
    if (passedPush || newPassed) parts.add('проходная');
    if (promotion) parts.add('превращение');
    if (queenTrade) parts.add('размен ферзей');
    if (tradeOffer && !queenTrade) parts.add('размен');
    if (outpost) parts.add('форпост');
    if (castle) parts.add('рокировка');
    if (kingMove && !castle) parts.add('ход королём');
    if (parts.isEmpty) parts.add('тихий');
    return parts.join(', ');
  }

  @override
  String toString() => 'MoveFacts($san: ${describe()})';
}

/// Computes [MoveFacts] for every legal move of a position.
abstract final class MoveFactsAnalyzer {
  static int _v(Role r) => roleValue(r);

  static List<MoveFacts> all(Position pos) {
    final out = <MoveFacts>[];
    for (final move in legalMoves(pos)) {
      out.add(of(pos, move));
    }
    return out;
  }

  /// All legal promotions, including rook and bishop underpromotions.
  static List<NormalMove> legalMoves(Position pos) {
    final out = <NormalMove>[];
    final lastRank = pos.turn == Side.white ? Rank.eighth : Rank.first;
    pos.legalMoves.forEach((from, dests) {
      final isPawn = pos.board.roleAt(from) == Role.pawn;
      for (final to in dests.squares) {
        if (isPawn && to.rank == lastRank) {
          out
            ..add(NormalMove(from: from, to: to, promotion: Role.queen))
            ..add(NormalMove(from: from, to: to, promotion: Role.knight))
            ..add(NormalMove(from: from, to: to, promotion: Role.rook))
            ..add(NormalMove(from: from, to: to, promotion: Role.bishop));
        } else {
          out.add(NormalMove(from: from, to: to));
        }
      }
    });
    return out;
  }

  /// Whether the side to move is in an endgame (no queens, or little
  /// material left).
  static bool isEndgame(Board b) {
    final pieces = PositionFeatureExtractor.sideMaterial(b, Side.white) +
        PositionFeatureExtractor.sideMaterial(b, Side.black) -
        b.pawns.size;
    return b.queens.isEmpty || pieces <= 26;
  }

  static MoveFacts of(Position pos, NormalMove move) {
    final b = pos.board;
    final me = pos.turn;
    final opp = me.opposite;
    final role = b.roleAt(move.from)!;
    final (after, san) = pos.makeSan(move);
    final a = after.board;
    final uci = GameTree.standardUci(pos, move);
    final castle = role == Role.king && b.pieceAt(move.to)?.color == me;
    final to = castle ? Square.fromName(uci.substring(2, 4)) : move.to;
    final capturedRole = castle ? null : _capturedRole(pos, move);
    final endgame = isEndgame(b);

    // --- material: what the opponent can take back after the move.
    final capturedValue = capturedRole == null ? 0 : _v(capturedRole);
    var worstLoss = 0;
    Role? lossRole;
    for (final sq in a.bySide(me).squares) {
      final r = a.roleAt(sq)!;
      if (r == Role.king) continue;
      final see = PositionFeatureExtractor.staticExchange(a, sq, opp);
      if (see > worstLoss) {
        worstLoss = see;
        lossRole = r;
      }
    }
    // Threats that existed before the move and that it does not create are
    // still counted: ignoring one is a sacrifice too, but a piece already
    // hanging before is only "offered" if the move does not save it.
    final net = worstLoss - capturedValue;
    final sacrifice = net > 0 ? net : 0;
    final gain = net < 0 ? -net : 0;

    // --- the moved piece after the move.
    final movedRole = move.promotion ?? role;
    final piece = Piece(color: me, role: movedRole);
    final reach = attacks(piece, to, a.occupied);
    final enemyKing = a.kingOf(opp);
    var zoneHits = 0;
    var approaches = false;
    if (enemyKing != null) {
      final zone = kingAttacks(enemyKing).withSquare(enemyKing);
      zoneHits = reach.intersect(zone).size;
      approaches = _dist(to, enemyKing) < _dist(move.from, enemyKing) && _dist(to, enemyKing) <= 3;
    }

    // --- fork: two enemy pieces the moved piece can win.
    var forkTargets = 0;
    final movedValue = movedRole == Role.king ? 100 : _v(movedRole);
    for (final t in reach.intersect(a.bySide(opp)).squares) {
      final tr = a.roleAt(t)!;
      final defended = a.attacksTo(t, opp).isNotEmpty;
      if (tr == Role.king || _v(tr) > movedValue || (!defended && tr != Role.pawn)) forkTargets++;
    }
    final movedSafe = PositionFeatureExtractor.staticExchange(a, to, opp) == 0 || after.isCheck;
    if (!movedSafe) forkTargets = 0;

    // --- pins created by the moved piece.
    var pin = false;
    if (movedRole == Role.bishop || movedRole == Role.rook || movedRole == Role.queen) {
      pin = PositionFeatureExtractor.pins(a, opp, onlyPinner: to).isNotEmpty;
    }

    // --- pawn structure.
    int rel(Square s) => me == Side.white ? s.rank : 7 - s.rank;
    var centralBreak = false;
    final levers = <String>{};
    var storm = false, minority = false, passedPush = false, newPassed = false;
    if (role == Role.pawn) {
      final hits = pawnAttacks(me, to).intersect(a.piecesOf(opp, Role.pawn));
      if (capturedRole != null) levers.add(move.from.file.name);
      for (final h in hits.squares) {
        levers
          ..add(h.file.name)
          ..add(to.file.name);
      }
      bool centre(Square s) => s.file >= 2 && s.file <= 5;
      if ((hits.isNotEmpty && centre(to)) || (capturedRole == Role.pawn && centre(to))) {
        centralBreak = true;
      }
      if (enemyKing != null && rel(to) >= 3) {
        final kf = enemyKing.file;
        final kingOnWing = kf <= 2 || kf >= 5;
        if (kingOnWing && (to.file - kf).abs() <= 2 && rel(to) >= 3) storm = true;
      }
      // Minority attack: the knight-file pawn (b or g) goes forward on the
      // wing where the opponent has more pawns.
      if (to.file == 1 || to.file == 6) {
        final wing = to.file == 1 ? const [0, 1, 2] : const [5, 6, 7];
        int count(Side s) => b.piecesOf(s, Role.pawn).squares.where((p) => wing.contains(p.file)).length;
        if (count(me) < count(opp) && rel(to) >= 3) minority = true;
      }
      passedPush = _isPassed(a, to, me);
      if (!passedPush) {
        newPassed = a.piecesOf(me, Role.pawn).squares.any((p) => _isPassed(a, p, me)) &&
            !b.piecesOf(me, Role.pawn).squares.any((p) => _isPassed(b, p, me));
      }
    }

    // --- trades.
    final queenTrade = (role == Role.queen && capturedRole == Role.queen) ||
        (movedRole == Role.queen &&
            a.attacksTo(to, opp).intersect(a.piecesOf(opp, Role.queen)).isNotEmpty &&
            a.attacksTo(to, me).isNotEmpty);
    var tradeOffer = queenTrade;
    if (!tradeOffer && movedRole != Role.pawn && movedRole != Role.king) {
      for (final s in a.attacksTo(to, opp).squares) {
        final r = a.roleAt(s)!;
        if (r != Role.pawn && _v(r) == _v(movedRole) && a.attacksTo(to, me).isNotEmpty) tradeOffer = true;
      }
      if (capturedRole != null && _v(capturedRole) == _v(movedRole) && sacrifice == 0) tradeOffer = true;
    }

    // --- outpost: a knight or bishop in the enemy half that no enemy pawn
    // can chase away, supported by a pawn.
    var outpost = false;
    if ((movedRole == Role.knight || movedRole == Role.bishop) && rel(to) >= 4 && rel(to) <= 6) {
      final supported = pawnAttacks(opp, to).intersect(a.piecesOf(me, Role.pawn)).isNotEmpty;
      if (supported && !_enemyPawnCanAttack(a, to, me)) outpost = true;
    }

    // --- captures that damage the enemy structure or bishop pair.
    var doubles = false;
    if (capturedRole != null && capturedRole != Role.pawn) {
      final recapturers = a.attacksTo(to, opp).intersect(a.piecesOf(opp, Role.pawn));
      for (final r in recapturers.squares) {
        final fileAfter = to.file;
        if (a.piecesOf(opp, Role.pawn).squares.any((p) => p.file == fileAfter && p != r)) doubles = true;
      }
    }
    final takesPair = capturedRole == Role.bishop && b.piecesOf(opp, Role.bishop).size == 2;

    final kingMove = role == Role.king && !castle;
    final kingToCenter = kingMove && _centreDist(to) < _centreDist(move.from);

    // --- lines the move opens for the other pieces, and long-range hits.
    var discovered = false;
    for (final sq in (a.bySide(me) & (a.bishops | a.rooks | a.queens)).squares) {
      if (sq == to) continue;
      final slider = a.pieceAt(sq)!;
      final was = attacks(slider, sq, b.occupied);
      for (final t in (attacks(slider, sq, a.occupied) & a.bySide(opp)).squares) {
        if (was.has(t) || !between(sq, t).has(move.from)) continue;
        final tr = a.roleAt(t)!;
        final defended = a.attacksTo(t, opp).isNotEmpty;
        if (tr == Role.king || _v(tr) > _v(slider.role) || (!defended && _v(tr) >= 3)) discovered = true;
      }
    }
    var skewer = false;
    if (movedSafe && (movedRole == Role.bishop || movedRole == Role.rook || movedRole == Role.queen)) {
      for (final t in reach.intersect(a.bySide(opp)).squares) {
        final front = a.roleAt(t)!;
        if (front != Role.king && front != Role.queen && front != Role.rook) continue;
        Square? behind;
        for (final s2 in (ray(to, t) & a.occupied).squares) {
          if (s2 == t || s2 == to || !between(to, s2).has(t)) continue;
          if (behind == null || between(t, s2).size < between(t, behind).size) behind = s2;
        }
        final back = behind == null ? null : a.pieceAt(behind);
        if (back == null || back.color != opp || back.role == Role.pawn) continue;
        if (front == Role.king || _v(back.role) <= _v(front)) skewer = true;
      }
    }
    final freeCapture = capturedRole != null && b.attacksTo(move.to, opp).isEmpty;

    return MoveFacts(
      uci: uci,
      san: san,
      role: role,
      from: move.from,
      to: to,
      captured: capturedRole,
      check: after.isCheck,
      castle: castle,
      promotion: move.promotion != null,
      sacrifice: sacrifice,
      sacrificedRole: sacrifice > 0 ? lossRole : null,
      materialGain: gain,
      kingZoneHits: zoneHits,
      approachesKing: approaches,
      forkTargets: forkTargets,
      pinCreated: pin,
      ideas: BoardIdeas.after(pos, move, after).keys.toSet(),
      themes: PositionThemes.read(a),
      start: pos,
      centralBreak: centralBreak,
      leverFiles: levers,
      stormPush: storm,
      minorityPush: minority,
      passedPush: passedPush,
      newPassed: newPassed,
      queenTrade: queenTrade,
      tradeOffer: tradeOffer,
      outpost: outpost,
      kingMove: kingMove,
      kingToCenter: kingToCenter,
      doublesEnemyPawns: doubles,
      takesBishopPair: takesPair,
      endgame: endgame,
      discovered: discovered,
      doubleCheck: after.checkers.size >= 2,
      skewer: skewer,
      freeCapture: freeCapture,
    );
  }

  static Role? _capturedRole(Position pos, NormalMove move) {
    final target = pos.board.pieceAt(move.to);
    if (target != null && target.color != pos.turn) return target.role;
    // En passant.
    if (pos.board.roleAt(move.from) == Role.pawn && move.from.file != move.to.file && target == null) {
      return Role.pawn;
    }
    return null;
  }

  static int _dist(Square a, Square b) => math.max((a.file - b.file).abs(), (a.rank - b.rank).abs());

  static int _centreDist(Square s) {
    final f = s.file <= 3 ? 3 - s.file : s.file - 4;
    final r = s.rank <= 3 ? 3 - s.rank : s.rank - 4;
    return math.max(f, r);
  }

  static bool _isPassed(Board b, Square pawn, Side side) {
    if (b.roleAt(pawn) != Role.pawn || b.sideAt(pawn) != side) return false;
    for (final e in b.piecesOf(side.opposite, Role.pawn).squares) {
      if ((e.file - pawn.file).abs() > 1) continue;
      final ahead = side == Side.white ? e.rank > pawn.rank : e.rank < pawn.rank;
      if (ahead) return false;
    }
    return true;
  }

  /// Whether an enemy pawn can ever attack [sq] (a pawn on an adjacent file
  /// that has not passed it yet).
  static bool _enemyPawnCanAttack(Board b, Square sq, Side me) {
    for (final e in b.piecesOf(me.opposite, Role.pawn).squares) {
      if ((e.file - sq.file).abs() != 1) continue;
      final notPassed = me == Side.white ? e.rank > sq.rank : e.rank < sq.rank;
      if (notPassed) return true;
    }
    return false;
  }
}
