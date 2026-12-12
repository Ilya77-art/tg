import 'package:dartchess/dartchess.dart';

import '../engine/engine_models.dart';
import 'pawn_structures.dart';
import 'strategic_features.dart';

/// The pawns of one side, as a snapshot.
class PawnSnapshot {
  const PawnSnapshot({
    required this.isolated,
    required this.doubled,
    required this.passed,
    required this.backward,
    required this.islands,
    required this.queenside,
    required this.centre,
    required this.kingside,
  });

  /// Squares of isolated pawns.
  final List<String> isolated;

  /// Files with two or more pawns.
  final List<String> doubled;
  final List<String> passed;

  /// Pawns that no neighbour can defend any more and whose stop square an
  /// enemy pawn controls.
  final List<String> backward;
  final int islands;

  /// Pawns on files a–c, d–e and f–h.
  final int queenside;
  final int centre;
  final int kingside;

  static PawnSnapshot of(Board b, Side s) {
    final pawns = b.piecesOf(s, Role.pawn);
    final enemy = b.piecesOf(s.opposite, Role.pawn);
    final forward = s == Side.white ? 1 : -1;
    bool fileHas(SquareSet set, int f) => f >= 0 && f <= 7 && (set & SquareSet.fromFile(File(f))).isNotEmpty;

    final isolated = <String>[], passed = <String>[], backward = <String>[];
    for (final sq in pawns.squares) {
      final f = sq.file;
      if (!fileHas(pawns, f - 1) && !fileHas(pawns, f + 1)) isolated.add(sq.name);
      final blockedBy = enemy.squares.any(
        (e) => (e.file - f).abs() <= 1 && (s == Side.white ? e.rank > sq.rank : e.rank < sq.rank),
      );
      if (!blockedBy) passed.add(sq.name);
      // Backward: every own pawn on a neighbouring file is already ahead,
      // and an enemy pawn guards the square in front.
      final neighbours = pawns.squares.where((p) => (p.file - f).abs() == 1).toList();
      final stopRank = sq.rank + forward;
      if (neighbours.isNotEmpty && stopRank >= 0 && stopRank <= 7) {
        final allAhead = neighbours.every((p) => s == Side.white ? p.rank > sq.rank : p.rank < sq.rank);
        final stop = Square.fromCoords(File(f), Rank(stopRank));
        final guarded = (pawnAttacks(s, stop) & enemy).isNotEmpty;
        if (allAhead && guarded) backward.add(sq.name);
      }
    }
    var islands = 0;
    var inIsland = false;
    for (var f = 0; f < 8; f++) {
      final has = fileHas(pawns, f);
      if (has && !inIsland) islands++;
      inIsland = has;
    }
    int count(int from, int to) {
      var n = 0;
      for (var f = from; f <= to; f++) {
        n += (pawns & SquareSet.fromFile(File(f))).size;
      }
      return n;
    }

    return PawnSnapshot(
      isolated: isolated,
      doubled: [
        for (final f in File.values)
          if ((pawns & SquareSet.fromFile(f)).size >= 2) f.name,
      ],
      passed: passed,
      backward: backward,
      islands: islands,
      queenside: count(0, 2),
      centre: count(3, 4),
      kingside: count(5, 7),
    );
  }
}

/// What changed for one side between two positions.
class SideDelta {
  const SideDelta({
    required this.white,
    required this.before,
    required this.after,
    required this.outpostsGained,
    required this.outpostsLost,
    required this.holesGained,
    required this.holesFixed,
    required this.halfOpenFilesGained,
    required this.majorityBefore,
    required this.majorityAfter,
    this.kingBefore,
    this.kingAfter,
    this.shieldBefore = 0,
    this.shieldAfter = 0,
  });

  final bool white;

  /// King squares and the pawns right in front of the king (up to three).
  final String? kingBefore;
  final String? kingAfter;
  final int shieldBefore;
  final int shieldAfter;

  /// The king left the first two ranks during the line.
  bool get kingDrawnOut {
    final a = kingBefore, b = kingAfter;
    if (a == null || b == null || a == b) return false;
    int rel(String sq) => white ? int.parse(sq[1]) : 9 - int.parse(sq[1]);
    return rel(b) >= 3 && rel(a) <= 2;
  }

  bool get shieldWeakened => kingAfter != null && shieldAfter < shieldBefore && shieldAfter <= 1;
  final PawnSnapshot before;
  final PawnSnapshot after;

  /// Squares in the enemy half defended by an own pawn that no enemy pawn
  /// can ever attack: a knight's dream.
  final List<String> outpostsGained;
  final List<String> outpostsLost;

  /// Squares in front of the own pawns that no own pawn can defend any more.
  final List<String> holesGained;
  final List<String> holesFixed;

  /// Files without own pawns but with enemy ones (for the rooks).
  final List<String> halfOpenFilesGained;

  /// «queenside 3:2», «kingside 4:3» or null: the flank where this side
  /// has more pawns than the opponent.
  final String? majorityBefore;
  final String? majorityAfter;

  List<String> _gained(List<String> a, List<String> b) => [
    for (final x in b)
      if (!a.contains(x)) x,
  ];

  List<String> get isolatedGained => _gained(before.isolated, after.isolated);
  List<String> get doubledGained => _gained(before.doubled, after.doubled);
  List<String> get passedGained => _gained(before.passed, after.passed);
  List<String> get passedLost => _gained(after.passed, before.passed);
  List<String> get backwardGained => _gained(before.backward, after.backward);
  bool get majorityChanged => majorityAfter != null && majorityAfter != majorityBefore;

  bool get isEmpty =>
      outpostsGained.isEmpty &&
      outpostsLost.isEmpty &&
      holesGained.isEmpty &&
      halfOpenFilesGained.isEmpty &&
      isolatedGained.isEmpty &&
      doubledGained.isEmpty &&
      passedGained.isEmpty &&
      backwardGained.isEmpty &&
      !majorityChanged &&
      !kingDrawnOut &&
      !shieldWeakened;

  Map<String, Object?> toJson() => _prune({
    'outposts_gained': outpostsGained,
    'outposts_lost': outpostsLost,
    'weak_squares_gained': holesGained,
    'half_open_files_gained': halfOpenFilesGained,
    'isolated_gained': isolatedGained,
    'doubled_gained': doubledGained,
    'passed_gained': passedGained,
    'passed_lost': passedLost,
    'backward_gained': backwardGained,
    if (majorityChanged) 'majority': majorityAfter,
    if (kingDrawnOut) 'king_drawn_out': kingAfter,
    if (shieldBefore != shieldAfter) 'king_shield': '$shieldBefore->$shieldAfter',
    'pawn_islands': before.islands != after.islands ? '${before.islands}->${after.islands}' : null,
  });
}

/// A diagonal that pawns stopped (or started) blocking.
class DiagonalChange {
  const DiagonalChange({required this.name, required this.squares, required this.opened, this.piece});

  /// «a1–h8», «b1–h7».
  final String name;
  final List<Square> squares;
  final bool opened;

  /// A bishop or queen that stands on it at the end: «Bd3», «qb6».
  final String? piece;

  Map<String, Object?> toJson() => _prune({'diagonal': name, 'opened': opened, 'piece': piece});
}

/// How forcing the position is for the side to move: the gap between its
/// best and second best move.
class Sharpness {
  const Sharpness({required this.white, required this.best, required this.second, this.bestSan, this.replies = 2});

  /// The side to move (the one that has to find the move).
  final bool white;
  final EngineScore best;
  final EngineScore second;
  final String? bestSan;
  final int replies;

  /// Centipawns lost by the second best move (from the mover's side).
  int get gapCp {
    final b = best.pov(white: white).sortValue.clamp(-1500, 1500);
    final s = second.pov(white: white).sortValue.clamp(-1500, 1500);
    return b - s;
  }

  /// Only one move keeps the evaluation: the rest lose a pawn and a half.
  bool get onlyMove => gapCp >= 150;

  /// «единственный ход», «острая», «спокойная».
  String get label => onlyMove ? 'единственный ход' : (gapCp >= 60 ? 'острая' : 'спокойная');

  /// From an analysis with MultiPV ≥ 2 of the position.
  static Sharpness? fromLines(String fen, List<EngineLine> lines, {String Function(String uci)? san}) {
    if (lines.length < 2) return null;
    final sorted = [...lines]..sort((a, b) => a.multipv.compareTo(b.multipv));
    final white = fen.split(' ')[1] == 'w';
    final first = sorted.first.pvUci.isEmpty ? null : sorted.first.pvUci.first;
    return Sharpness(
      white: white,
      best: sorted[0].score,
      second: sorted[1].score,
      bestSan: first == null ? null : (san?.call(first) ?? first),
      replies: sorted.length,
    );
  }

  Map<String, Object?> toJson() => _prune({
    'side_to_move': white ? 'white' : 'black',
    'gap_cp': gapCp,
    'only_move': onlyMove ? true : null,
    'best': bestSan,
  });
}

/// A square to show on the board, with why.
class KeySquare {
  const KeySquare(this.square, this.kind, {required this.white});
  final Square square;

  /// `outpost`, `hole`, `passed`, `isolated`, `backward`.
  final String kind;

  /// Whose asset (outpost, passed pawn) or whose weakness (hole, isolani).
  final bool white;
}

/// Before/after comparison of two positions: what a line changes on the
/// board. Everything but the evaluation and sharpness comes from the
/// pieces alone; the evaluation parts are filled when the engine has them.
///
/// This is what tells «why»: the weak square that appeared, the file that
/// opened for the rooks, the isolani, the passed pawn, the majority on a
/// flank, and how much the chances and the sharpness changed.
class PositionDelta {
  const PositionDelta({
    required this.beforeFen,
    required this.afterFen,
    required this.white,
    required this.black,
    required this.filesOpened,
    required this.filesClosed,
    required this.diagonals,
    required this.materialBefore,
    required this.materialAfter,
    this.structureBefore,
    this.structureAfter,
    this.scoreBefore,
    this.scoreAfter,
    this.wdlBefore,
    this.wdlAfter,
    this.sharpness,
  });

  final String beforeFen;
  final String afterFen;
  final SideDelta white;
  final SideDelta black;

  /// Files with no pawns at the end that had some before, and back.
  final List<String> filesOpened;
  final List<String> filesClosed;
  final List<DiagonalChange> diagonals;

  /// White minus Black, pawn units.
  final int materialBefore;
  final int materialAfter;

  /// Named pawn structures («Карлсбадская структура»).
  final String? structureBefore;
  final String? structureAfter;

  final EngineScore? scoreBefore;
  final EngineScore? scoreAfter;
  final Wdl? wdlBefore;
  final Wdl? wdlAfter;

  /// At the end, for the side to move there.
  final Sharpness? sharpness;

  SideDelta side(bool white) => white ? this.white : black;

  PositionDelta withEngine({
    EngineScore? scoreBefore,
    EngineScore? scoreAfter,
    Wdl? wdlBefore,
    Wdl? wdlAfter,
    Sharpness? sharpness,
  }) => PositionDelta(
    beforeFen: beforeFen,
    afterFen: afterFen,
    white: white,
    black: black,
    filesOpened: filesOpened,
    filesClosed: filesClosed,
    diagonals: diagonals,
    materialBefore: materialBefore,
    materialAfter: materialAfter,
    structureBefore: structureBefore,
    structureAfter: structureAfter,
    scoreBefore: scoreBefore ?? this.scoreBefore,
    scoreAfter: scoreAfter ?? this.scoreAfter,
    wdlBefore: wdlBefore ?? this.wdlBefore,
    wdlAfter: wdlAfter ?? this.wdlAfter,
    sharpness: sharpness ?? this.sharpness,
  );

  /// Squares worth marking on the board: the outposts won, the holes and
  /// weak pawns created, the new passed pawns.
  List<KeySquare> get keySquares {
    final out = <KeySquare>[];
    for (final w in const [true, false]) {
      final d = side(w);
      for (final s in d.outpostsGained.take(2)) {
        out.add(KeySquare(Square.parse(s)!, 'outpost', white: w));
      }
      for (final s in d.passedGained) {
        out.add(KeySquare(Square.parse(s)!, 'passed', white: w));
      }
      for (final s in d.holesGained.take(2)) {
        out.add(KeySquare(Square.parse(s)!, 'hole', white: w));
      }
      for (final s in [...d.isolatedGained, ...d.backwardGained]) {
        out.add(KeySquare(Square.parse(s)!, d.isolatedGained.contains(s) ? 'isolated' : 'backward', white: w));
      }
    }
    return out;
  }

  bool get isQuiet =>
      white.isEmpty && black.isEmpty && filesOpened.isEmpty && diagonals.isEmpty && materialBefore == materialAfter;

  static PositionDelta compute(String beforeFen, String afterFen) {
    final a = Setup.parseFen(beforeFen).board;
    final b = Setup.parseFen(afterFen).board;
    SideDelta sideDelta(Side s) {
      final oa = outpostSquares(a, s), ob = outpostSquares(b, s);
      final ha = holes(a, s), hb = holes(b, s);
      final fa = halfOpenFiles(a, s), fb = halfOpenFiles(b, s);
      return SideDelta(
        white: s == Side.white,
        before: PawnSnapshot.of(a, s),
        after: PawnSnapshot.of(b, s),
        outpostsGained: [
          for (final x in ob)
            if (!oa.contains(x)) x,
        ],
        outpostsLost: [
          for (final x in oa)
            if (!ob.contains(x)) x,
        ],
        holesGained: [
          for (final x in hb)
            if (!ha.contains(x)) x,
        ],
        holesFixed: [
          for (final x in ha)
            if (!hb.contains(x)) x,
        ],
        halfOpenFilesGained: [
          for (final x in fb)
            if (!fa.contains(x)) x,
        ],
        majorityBefore: majority(a, s),
        majorityAfter: majority(b, s),
        kingBefore: a.kingOf(s)?.name,
        kingAfter: b.kingOf(s)?.name,
        shieldBefore: shield(a, s),
        shieldAfter: shield(b, s),
      );
    }

    final openA = openFiles(a), openB = openFiles(b);
    return PositionDelta(
      beforeFen: beforeFen,
      afterFen: afterFen,
      white: sideDelta(Side.white),
      black: sideDelta(Side.black),
      filesOpened: [
        for (final f in openB)
          if (!openA.contains(f)) f,
      ],
      filesClosed: [
        for (final f in openA)
          if (!openB.contains(f)) f,
      ],
      diagonals: diagonalChanges(a, b),
      materialBefore: _material(a),
      materialAfter: _material(b),
      structureBefore: PawnStructureClassifier.classify(a)?.name,
      structureAfter: PawnStructureClassifier.classify(b)?.name,
    );
  }

  // ------------------------------------------------------------- helpers

  static int _material(Board b) {
    const v = {Role.pawn: 1, Role.knight: 3, Role.bishop: 3, Role.rook: 5, Role.queen: 9};
    var t = 0;
    for (final e in v.entries) {
      t += e.value * (b.piecesOf(Side.white, e.key).size - b.piecesOf(Side.black, e.key).size);
    }
    return t;
  }

  /// Weak squares of [s]: holes in front of its pawns that are not
  /// themselves occupied by its pawns.
  static List<String> holes(Board b, Side s) => [
    for (final h in StrategicAnalyzer.holes(b, s))
      if (!(b.piecesOf(s, Role.pawn)).has(Square.parse(h)!)) h,
  ];

  static List<String> openFiles(Board b) => [
    for (final f in File.values)
      if ((b.pawns & SquareSet.fromFile(f)).isEmpty) f.name,
  ];

  static List<String> halfOpenFiles(Board b, Side s) => [
    for (final f in File.values)
      if ((b.piecesOf(s, Role.pawn) & SquareSet.fromFile(f)).isEmpty &&
          (b.piecesOf(s.opposite, Role.pawn) & SquareSet.fromFile(f)).isNotEmpty)
        f.name,
  ];

  /// Squares on the 4th–6th rank of [s] (files b–g) defended by a pawn of
  /// [s] that no enemy pawn can ever attack.
  static List<String> outpostSquares(Board b, Side s) {
    final own = b.piecesOf(s, Role.pawn);
    final out = <String>[];
    for (var rel = 3; rel <= 5; rel++) {
      final rank = s == Side.white ? rel : 7 - rel;
      for (var f = 1; f <= 6; f++) {
        final sq = Square.fromCoords(File(f), Rank(rank));
        final occupant = b.pieceAt(sq);
        if (occupant != null && occupant.role == Role.pawn) continue;
        if ((pawnAttacks(s.opposite, sq) & own).isEmpty) continue;
        if (StrategicAnalyzer.canPawnAttack(b, sq, s.opposite)) continue;
        out.add(sq.name);
      }
    }
    return out;
  }

  /// Own pawns on the three squares in front of the king and the three
  /// beyond them (a pawn on g2 or g3 both cover a king on g1).
  static int shield(Board b, Side s) {
    final k = b.kingOf(s);
    if (k == null) return 0;
    final dir = s == Side.white ? 1 : -1;
    var n = 0;
    for (var df = -1; df <= 1; df++) {
      final f = k.file + df;
      if (f < 0 || f > 7) continue;
      for (final dr in [dir, 2 * dir]) {
        final r = k.rank + dr;
        if (r < 0 || r > 7) continue;
        if (b.piecesOf(s, Role.pawn).has(Square.fromCoords(File(f), Rank(r)))) {
          n++;
          break;
        }
      }
    }
    return n;
  }

  /// «queenside 3:2» when [s] has more pawns on files a–c than the
  /// opponent, «kingside 4:3» for f–h; null when level on both flanks.
  static String? majority(Board b, Side s) {
    final me = PawnSnapshot.of(b, s), them = PawnSnapshot.of(b, s.opposite);
    if (me.queenside > them.queenside) return 'queenside ${me.queenside}:${them.queenside}';
    if (me.kingside > them.kingside) return 'kingside ${me.kingside}:${them.kingside}';
    return null;
  }

  /// All diagonals of five or more squares, both directions.
  static final List<List<Square>> allDiagonals = () {
    final out = <List<Square>>[];
    void walk(int f, int r, int df, int dr) {
      final d = <Square>[];
      while (f >= 0 && f <= 7 && r >= 0 && r <= 7) {
        d.add(Square.fromCoords(File(f), Rank(r)));
        f += df;
        r += dr;
      }
      if (d.length >= 5) out.add(d);
    }

    for (var f = 0; f < 8; f++) {
      walk(f, 0, 1, 1);
      walk(f, 0, -1, 1);
    }
    for (var r = 1; r < 8; r++) {
      walk(0, r, 1, 1);
      walk(7, r, -1, 1);
    }
    return out;
  }();

  /// From the end nearer the a-file: «a1–h8», «d8–h4», «a8–h1».
  static String diagonalName(List<Square> d) =>
      d.first.file <= d.last.file ? '${d.first.name}–${d.last.name}' : '${d.last.name}–${d.first.name}';

  /// Diagonals that lost all their pawns (opened) or got one (closed),
  /// with the bishop or queen that stands on an opened one at the end.
  /// Only the long ones or those with a bishop/queen on them count.
  static List<DiagonalChange> diagonalChanges(Board a, Board b) {
    final out = <DiagonalChange>[];
    for (final d in allDiagonals) {
      final pa = d.where((s) => a.pawns.has(s)).length;
      final pb = d.where((s) => b.pawns.has(s)).length;
      if ((pa == 0) == (pb == 0)) continue;
      String? piece;
      for (final s in d) {
        final p = b.pieceAt(s);
        if (p != null && (p.role == Role.bishop || p.role == Role.queen)) {
          final letter = p.role.uppercaseLetter;
          piece = '${p.color == Side.white ? letter : letter.toLowerCase()}${s.name}';
          break;
        }
      }
      if (d.length < 8 && piece == null) continue;
      out.add(DiagonalChange(name: diagonalName(d), squares: d, opened: pb == 0, piece: piece));
    }
    return out;
  }

  // -------------------------------------------------------------- output

  Map<String, Object?> toJson() => _prune({
    'white': white.toJson(),
    'black': black.toJson(),
    'files_opened': filesOpened,
    'files_closed': filesClosed,
    'diagonals': [for (final d in diagonals) d.toJson()],
    'material': materialBefore != materialAfter ? '$materialBefore->$materialAfter' : null,
    'structure': structureAfter != structureBefore ? structureAfter : null,
    'eval': scoreBefore != null && scoreAfter != null ? '${scoreBefore!.format()}->${scoreAfter!.format()}' : null,
    'wdl_white': wdlBefore != null && wdlAfter != null ? '${wdlBefore!.percent.$1}%->${wdlAfter!.percent.$1}%' : null,
    'sharpness': sharpness?.toJson(),
  });

  /// Plain Russian sentences, most important first.
  List<String> describe() => DeltaNarrator.sentences(this);

  /// Only what happened on the board (no evaluation, sharpness or
  /// material): the structure, the squares, the lines, the king.
  List<String> structuralSentences() =>
      DeltaNarrator.sentences(withoutEngine()).where((x) => !x.startsWith('Материал')).toList();

  PositionDelta withoutEngine() => PositionDelta(
    beforeFen: beforeFen,
    afterFen: afterFen,
    white: white,
    black: black,
    filesOpened: filesOpened,
    filesClosed: filesClosed,
    diagonals: diagonals,
    materialBefore: materialBefore,
    materialAfter: materialAfter,
    structureBefore: structureBefore,
    structureAfter: structureAfter,
  );
}

/// Russian text for a [PositionDelta].
abstract final class DeltaNarrator {
  static String _side(bool white) => white ? 'белых' : 'чёрных';
  static String _sideNom(bool white) => white ? 'Белые' : 'Чёрные';
  static String _list(List<String> xs) =>
      xs.length <= 1 ? xs.join() : '${xs.sublist(0, xs.length - 1).join(', ')} и ${xs.last}';
  static String _pawns(List<String> xs) => xs.length == 1 ? 'пешка ${xs.first}' : 'пешки ${_list(xs)}';
  static String _ru(String s) => s.replaceAll('.', ',');
  static String _flank(String m) {
    final parts = m.split(' ');
    final where = parts.first == 'queenside' ? 'ферзевом' : 'королевском';
    return '$where фланге (${parts.last.replaceAll(':', ' против ')})';
  }

  static List<String> sentences(PositionDelta d) {
    final s = <String>[];

    // Evaluation and chances first: they say whether the rest matters.
    final sb = d.scoreBefore, sa = d.scoreAfter;
    if (sb != null && sa != null) {
      final wb = d.wdlBefore, wa = d.wdlAfter;
      final chances = wb != null && wa != null
          ? ' (шансы белых ${wb.percent.$1} % → ${wa.percent.$1} %, ничья ${wb.percent.$2} % → ${wa.percent.$2} %)'
          : '';
      s.add('Оценка ${_ru(sb.format())} → ${_ru(sa.format())}$chances.');
    }
    final sh = d.sharpness;
    if (sh != null) {
      final who = sh.white ? 'белых' : 'чёрных';
      final best = sh.bestSan == null ? '' : ' ${sh.bestSan}';
      if (sh.onlyMove) {
        s.add('У $who единственный ход$best: остальные хуже на ${_ru((sh.gapCp / 100).toStringAsFixed(1))}.');
      } else if (sh.gapCp >= 60) {
        s.add('Позиция острая: у $who второй ход хуже лучшего на ${_ru((sh.gapCp / 100).toStringAsFixed(1))}.');
      } else {
        s.add('Позиция спокойная: у $who несколько равноценных ходов.');
      }
    }

    if (d.materialAfter != d.materialBefore) {
      String m(int x) => x == 0 ? 'поровну' : '+${x.abs()} у ${x > 0 ? 'белых' : 'чёрных'}';
      s.add('Материал: было ${m(d.materialBefore)}, стало ${m(d.materialAfter)}.');
    }
    for (final w in const [true, false]) {
      final sd = d.side(w);
      if (sd.kingDrawnOut) {
        s.add('Король ${_side(w)} вытянут на ${sd.kingAfter}.');
      } else if (sd.shieldWeakened) {
        s.add('Пешечное прикрытие короля ${_side(w)} ослабло: ${sd.shieldBefore} → ${sd.shieldAfter}.');
      }
    }

    if (d.filesOpened.isNotEmpty) {
      s.add(
        d.filesOpened.length == 1
            ? 'Вскрылась вертикаль ${d.filesOpened.first}.'
            : 'Вскрылись вертикали ${_list(d.filesOpened)}.',
      );
    }
    for (final w in const [true, false]) {
      final half = d.side(w).halfOpenFilesGained.where((f) => !d.filesOpened.contains(f)).toList();
      if (half.isNotEmpty) {
        s.add(
          half.length == 1
              ? 'У ${_side(w)} полуоткрытая вертикаль ${half.first} для ладей.'
              : 'У ${_side(w)} полуоткрытые вертикали ${_list(half)}.',
        );
      }
    }
    for (final g in d.diagonals.where((g) => g.opened)) {
      final piece = g.piece == null ? '' : ' для ${_pieceName(g.piece!)}';
      s.add('Открылась диагональ ${g.name}$piece.');
    }
    for (final g in d.diagonals.where((g) => !g.opened && g.piece != null)) {
      s.add('Диагональ ${g.name} перекрыта пешкой: ${_pieceName(g.piece!, nominative: true)} ограничен.');
    }

    for (final w in const [true, false]) {
      final sd = d.side(w);
      if (sd.outpostsGained.isNotEmpty) {
        final xs = sd.outpostsGained.take(3).toList();
        s.add(
          xs.length == 1
              ? 'У ${_side(w)} появился форпост ${xs.first}: его не прогнать пешкой.'
              : 'У ${_side(w)} появились форпосты ${_list(xs)}.',
        );
      }
      if (sd.holesGained.isNotEmpty) {
        final xs = sd.holesGained.take(3).toList();
        s.add(
          xs.length == 1
              ? 'В лагере ${_side(w)} ослабло поле ${xs.first}: пешкой его уже не защитить.'
              : 'В лагере ${_side(w)} ослабли поля ${_list(xs)}.',
        );
      }
      if (sd.isolatedGained.isNotEmpty) s.add('У ${_side(w)} изолированная ${_pawns(sd.isolatedGained)}.');
      if (sd.doubledGained.isNotEmpty) {
        s.add('У ${_side(w)} сдвоенные пешки на вертикали ${_list(sd.doubledGained)}.');
      }
      if (sd.backwardGained.isNotEmpty) s.add('У ${_side(w)} отсталая ${_pawns(sd.backwardGained)}.');
      if (sd.passedGained.isNotEmpty) s.add('${_sideNom(w)} получили проходную: ${_pawns(sd.passedGained)}.');
      if (sd.majorityChanged) s.add('У ${_side(w)} пешечное большинство на ${_flank(sd.majorityAfter!)}.');
    }
    if (d.structureAfter != null && d.structureAfter != d.structureBefore) {
      s.add('Структура: ${d.structureAfter}.');
    }
    return s;
  }

  static String _pieceName(String p, {bool nominative = false}) {
    final white = p[0] == p[0].toUpperCase();
    final sq = p.substring(1);
    final bishop = p[0].toUpperCase() == 'B';
    final name = nominative ? (bishop ? 'слон' : 'ферзь') : (bishop ? 'слона' : 'ферзя');
    return '$name $sq ${white ? '(белые)' : '(чёрные)'}';
  }
}

Map<String, Object?> _prune(Map<String, Object?> m) => {
  for (final e in m.entries)
    if (e.value != null &&
        !(e.value is List && (e.value as List).isEmpty) &&
        !(e.value is Map && (e.value as Map).isEmpty))
      e.key: e.value,
};
