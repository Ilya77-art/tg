import 'engine_models.dart';

/// Parsed `info` line from a UCI engine.
class UciInfo {
  const UciInfo({
    this.depth,
    this.seldepth,
    this.multipv = 1,
    this.score,
    this.bound = ScoreBound.exact,
    this.pv = const [],
    this.nodes,
    this.nps,
    this.timeMs,
    this.wdl,
  });

  final int? depth;
  final int? seldepth;
  final int multipv;

  /// Already converted to White's point of view.
  final EngineScore? score;
  final ScoreBound bound;
  final List<String> pv;
  final int? nodes;
  final int? nps;
  final int? timeMs;

  /// Already converted to White's point of view.
  final Wdl? wdl;

  bool get hasLine => depth != null && score != null && pv.isNotEmpty;

  EngineLine toLine() => EngineLine(
        multipv: multipv,
        depth: depth!,
        seldepth: seldepth,
        score: score!,
        pvUci: pv,
        nodes: nodes,
        nps: nps,
        bound: bound,
        wdl: wdl,
      );
}

/// Stateless parser for the subset of UCI output the app needs.
abstract final class UciParser {
  /// Parses an `info ...` line.
  ///
  /// [whiteToMove] is required to normalize the score to White's POV, because
  /// UCI engines report scores relative to the side to move.
  /// Returns `null` for lines that are not `info` lines or are `info string`.
  static UciInfo? parseInfo(String line, {required bool whiteToMove}) {
    final tokens = line.trim().split(RegExp(r'\s+'));
    if (tokens.isEmpty || tokens.first != 'info') return null;
    if (tokens.length > 1 && tokens[1] == 'string') return null;

    int? depth, seldepth, nodes, nps, timeMs;
    var multipv = 1;
    EngineScore? score;
    var bound = ScoreBound.exact;
    var pv = const <String>[];
    Wdl? wdl;

    int? intAt(int i) => i < tokens.length ? int.tryParse(tokens[i]) : null;

    var i = 1;
    while (i < tokens.length) {
      final t = tokens[i];
      switch (t) {
        case 'depth':
          depth = intAt(++i);
        case 'seldepth':
          seldepth = intAt(++i);
        case 'multipv':
          multipv = intAt(++i) ?? 1;
        case 'nodes':
          nodes = intAt(++i);
        case 'nps':
          nps = intAt(++i);
        case 'time':
          timeMs = intAt(++i);
        case 'score':
          final kind = i + 1 < tokens.length ? tokens[i + 1] : null;
          final value = intAt(i + 2);
          if (value != null) {
            final raw = kind == 'mate' ? EngineScore.mate(value) : EngineScore.cp(value);
            score = raw.pov(white: whiteToMove);
          }
          i += 2;
          if (i + 1 < tokens.length) {
            if (tokens[i + 1] == 'lowerbound') {
              bound = ScoreBound.lowerbound;
              i++;
            } else if (tokens[i + 1] == 'upperbound') {
              bound = ScoreBound.upperbound;
              i++;
            }
          }
        case 'wdl':
          final w = intAt(i + 1), d = intAt(i + 2), l = intAt(i + 3);
          if (w != null && d != null && l != null) {
            final raw = Wdl(w, d, l);
            wdl = whiteToMove ? raw : raw.flipped;
          }
          i += 3;
        case 'pv':
          pv = tokens.sublist(i + 1).where(_looksLikeUci).toList(growable: false);
          i = tokens.length;
        case 'string':
          // info ... string <free text> — the rest is not structured
          i = tokens.length;
        default:
          // ignore: currmove, currmovenumber, hashfull, tbhits, cpuload...
          break;
      }
      i++;
    }

    return UciInfo(
      depth: depth,
      seldepth: seldepth,
      multipv: multipv,
      score: score,
      bound: bound,
      pv: pv,
      nodes: nodes,
      nps: nps,
      timeMs: timeMs,
      wdl: wdl,
    );
  }

  /// Parses `bestmove e2e4 [ponder e7e5]`. Returns `(null)` record value for
  /// `bestmove (none)`; returns `null` if the line is not a bestmove line.
  static ({String? move, String? ponder})? parseBestMove(String line) {
    final tokens = line.trim().split(RegExp(r'\s+'));
    if (tokens.isEmpty || tokens.first != 'bestmove') return null;
    final move = tokens.length > 1 && _looksLikeUci(tokens[1]) ? tokens[1] : null;
    String? ponder;
    final pi = tokens.indexOf('ponder');
    if (pi != -1 && pi + 1 < tokens.length && _looksLikeUci(tokens[pi + 1])) {
      ponder = tokens[pi + 1];
    }
    return (move: move, ponder: ponder);
  }

  static final _uciRe = RegExp(r'^[a-h][1-8][a-h][1-8][qrbn]?$');
  static bool _looksLikeUci(String s) => _uciRe.hasMatch(s);
}
