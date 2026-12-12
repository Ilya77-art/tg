import 'package:dartchess/dartchess.dart';

import '../engine/engine_models.dart';

/// A principal variation whose every move was replayed and checked by
/// dartchess. Only this validated form is ever shown to the user or sent to
/// a language model.
class ValidatedLine {
  const ValidatedLine({
    required this.lineId,
    required this.startFen,
    required this.uci,
    required this.san,
    required this.fens,
    required this.score,
    required this.depth,
    required this.truncated,
    this.wdl,
  });

  /// 1-based id, equal to the engine MultiPV index.
  final int lineId;
  final String startFen;
  final List<String> uci;
  final List<String> san;

  /// FEN after each ply (same length as [san]).
  final List<String> fens;
  final EngineScore score;
  final int depth;

  /// `true` if the engine PV contained an illegal/unparseable move and was
  /// cut at that point.
  final bool truncated;

  /// White's win/draw/loss chances at the end of the search, if known.
  final Wdl? wdl;

  String get endFen => fens.isEmpty ? startFen : fens.last;

  ValidatedLine copyWith({int? lineId, EngineScore? score, int? depth, bool? truncated, Wdl? wdl}) =>
      ValidatedLine(
        lineId: lineId ?? this.lineId,
        startFen: startFen,
        uci: uci,
        san: san,
        fens: fens,
        score: score ?? this.score,
        depth: depth ?? this.depth,
        truncated: truncated ?? this.truncated,
        wdl: wdl ?? this.wdl,
      );

  /// This line followed by [tail], which must start at [endFen].
  ValidatedLine extendedBy(ValidatedLine tail) => ValidatedLine(
        lineId: lineId,
        startFen: startFen,
        uci: List.unmodifiable([...uci, ...tail.uci]),
        san: List.unmodifiable([...san, ...tail.san]),
        fens: List.unmodifiable([...fens, ...tail.fens]),
        score: tail.score,
        depth: tail.depth,
        truncated: tail.truncated,
        wdl: tail.wdl,
      );

  bool get isEmpty => san.isEmpty;

  /// `14. Nd5 Nxd5 15. exd5` / `14... Nxd5 15. exd5`.
  String formatted({int? maxPlies}) =>
      SanFormatter.format(startFen, maxPlies == null ? san : san.take(maxPlies).toList());

  Map<String, Object?> toJson() => {
        'line_id': lineId,
        'start_fen': startFen,
        'uci': uci,
        'san': san,
        'end_fen': endFen,
        ...score.toJson(),
        'depth': depth,
        'truncated': truncated,
      };

  /// Everything needed to restore the line (for saving the session).
  Map<String, Object?> toStorage() => {
        ...toJson(),
        'fens': fens,
        if (wdl != null) 'wdl': [wdl!.win, wdl!.draw, wdl!.loss],
      };

  factory ValidatedLine.fromJson(Map<String, Object?> j) => ValidatedLine(
        lineId: j['line_id']! as int,
        startFen: j['start_fen']! as String,
        uci: (j['uci']! as List).cast<String>(),
        san: (j['san']! as List).cast<String>(),
        fens: (j['fens'] as List?)?.cast<String>() ?? const [],
        score: j['mate_in'] != null
            ? EngineScore.mate(j['mate_in']! as int)
            : EngineScore.cp(j['eval_cp']! as int),
        depth: j['depth']! as int,
        truncated: j['truncated']! as bool,
        wdl: switch (j['wdl']) {
          [final int w, final int d, final int l] => Wdl(w, d, l),
          _ => null,
        },
      );
}

abstract final class LineValidator {
  /// Replays [line] from [startFen], converting UCI to SAN and keeping only
  /// the legal prefix. [maxPlies] limits very long PVs (deep searches can
  /// return 30+ plies that add noise but no meaning).
  static ValidatedLine validate({
    required String startFen,
    required EngineLine line,
    int maxPlies = 16,
  }) {
    Position pos = Chess.fromSetup(Setup.parseFen(startFen));
    final uci = <String>[];
    final san = <String>[];
    final fens = <String>[];
    var truncated = false;

    for (final m in line.pvUci.take(maxPlies)) {
      final move = Move.parse(m);
      if (move == null || !pos.isLegal(move)) {
        truncated = true;
        break;
      }
      final (next, s) = pos.makeSan(move);
      uci.add(m);
      san.add(s);
      fens.add(next.fen);
      pos = next;
    }
    return ValidatedLine(
      lineId: line.multipv,
      startFen: startFen,
      uci: List.unmodifiable(uci),
      san: List.unmodifiable(san),
      fens: List.unmodifiable(fens),
      score: line.score,
      depth: line.depth,
      truncated: truncated,
      wdl: line.wdl,
    );
  }

  /// Validates every line, dropping the ones without a single legal move and
  /// duplicates (same first move — can happen with bound updates).
  static List<ValidatedLine> validateAll({
    required String startFen,
    required List<EngineLine> lines,
    int maxPlies = 16,
  }) {
    final seenFirst = <String>{};
    final out = <ValidatedLine>[];
    for (final l in lines) {
      final v = validate(startFen: startFen, line: l, maxPlies: maxPlies);
      if (v.isEmpty) continue;
      if (!seenFirst.add(v.uci.first)) continue;
      out.add(v);
    }
    return out;
  }
}

abstract final class SanFormatter {
  /// Formats SAN moves with move numbers taken from the FEN.
  static String format(String startFen, List<String> san) {
    if (san.isEmpty) return '';
    final setup = Setup.parseFen(startFen);
    var moveNo = setup.fullmoves;
    var whiteToMove = setup.turn == Side.white;
    final b = StringBuffer();
    for (var i = 0; i < san.length; i++) {
      if (whiteToMove) {
        if (b.isNotEmpty) b.write(' ');
        b.write('$moveNo. ${san[i]}');
      } else {
        if (i == 0) {
          b.write('$moveNo... ${san[i]}');
        } else {
          b.write(' ${san[i]}');
        }
        moveNo++;
      }
      whiteToMove = !whiteToMove;
    }
    return b.toString();
  }

  /// Move label for ply [index] of a line, e.g. `14.` or `14...`.
  static String moveLabel(String startFen, int index) {
    final setup = Setup.parseFen(startFen);
    final startPly = (setup.fullmoves - 1) * 2 + (setup.turn == Side.white ? 0 : 1);
    final ply = startPly + index;
    final no = ply ~/ 2 + 1;
    return ply.isEven ? '$no.' : '$no...';
  }
}
