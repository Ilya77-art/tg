import 'dart:async';
import 'dart:convert';

import 'package:dartchess/dartchess.dart';
import 'package:http/http.dart' as http;

import '../engine/engine_models.dart';
import '../features/position_feature_extractor.dart';

/// Endgame tablebase verdict for the side to move.
enum TbCategory { win, cursedWin, maybeWin, draw, blessedLoss, maybeLoss, loss, unknown }

TbCategory _category(Object? s) => switch (s) {
      'win' => TbCategory.win,
      'cursed-win' => TbCategory.cursedWin,
      'maybe-win' => TbCategory.maybeWin,
      'draw' => TbCategory.draw,
      'blessed-loss' => TbCategory.blessedLoss,
      'maybe-loss' => TbCategory.maybeLoss,
      'loss' => TbCategory.loss,
      _ => TbCategory.unknown,
    };

/// A position looked up in the lichess endgame tablebases (Syzygy up to 7
/// pieces): the exact result with best play, not an engine estimate.
class TablebaseVerdict {
  const TablebaseVerdict({
    required this.fen,
    required this.category,
    this.dtm,
    this.dtz,
    this.bestSan,
    this.checkmate = false,
    this.stalemate = false,
  });

  final String fen;

  /// From the side to move's point of view.
  final TbCategory category;

  /// Distance to mate (plies, signed for the side to move), if known.
  final int? dtm;
  final int? dtz;

  /// A best move by the tablebase (fastest win / slowest loss / a drawing
  /// move).
  final String? bestSan;
  final bool checkmate;
  final bool stalemate;

  bool get whiteToMove => Setup.parseFen(fen).turn == Side.white;

  /// `true` = White wins, `false` = Black wins, `null` = draw/unknown.
  bool? get whiteWins => switch (category) {
        TbCategory.win => whiteToMove,
        TbCategory.loss => !whiteToMove,
        _ => null,
      };

  bool get isDraw =>
      category == TbCategory.draw || category == TbCategory.cursedWin || category == TbCategory.blessedLoss;

  /// Russian verdict, e.g. `Белые выигрывают, мат в 12 · лучший ход Kd6`.
  String describe() {
    if (checkmate) return 'Мат';
    if (stalemate) return 'Пат';
    final mover = whiteToMove ? 'Белые' : 'Чёрные';
    final other = whiteToMove ? 'Чёрные' : 'Белые';
    final moves = dtm == null ? null : (dtm!.abs() + 1) ~/ 2;
    final best = bestSan == null ? '' : ' · лучший ход $bestSan';
    return switch (category) {
      TbCategory.win => '$mover выигрывают${moves != null ? ', мат в $moves' : ''}$best',
      TbCategory.loss => '$other выигрывают${moves != null ? ', мат в $moves' : ''}$best',
      TbCategory.draw => 'Ничья при точной игре$best',
      TbCategory.cursedWin => 'Ничья по правилу 50 ходов (у ${whiteToMove ? 'белых' : 'чёрных'} формальный выигрыш)$best',
      TbCategory.blessedLoss => 'Ничья по правилу 50 ходов$best',
      TbCategory.maybeWin => '$mover, вероятно, выигрывают$best',
      TbCategory.maybeLoss => '$other, вероятно, выигрывают$best',
      TbCategory.unknown => 'Таблицы не знают результата',
    };
  }

  /// A fortress, verified: one side has clearly more material, yet the
  /// tablebase says the position is a draw. Unlike the engine's guess this
  /// is a proof.
  String? fortress() {
    if (!isDraw) return null;
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final bal = PositionFeatureExtractor.materialBalance(pos.board);
    if (bal.abs() < 2) return null;
    final weaker = bal > 0 ? 'Чёрные' : 'Белые';
    final short = bal.abs() >= 3 ? 'без фигуры' : 'с меньшим материалом';
    return 'Крепость: $weaker держат ничью $short (доказано таблицами)';
  }

  static TablebaseVerdict fromJson(String fen, Map<String, Object?> j) {
    String? bestSan;
    final moves = j['moves'];
    if (moves is List && moves.isNotEmpty && moves.first is Map) {
      final m = moves.first as Map;
      if (m['san'] is String) bestSan = m['san'] as String;
    }
    return TablebaseVerdict(
      fen: fen,
      category: _category(j['category']),
      dtm: (j['dtm'] as num?)?.toInt(),
      dtz: (j['dtz'] as num?)?.toInt(),
      bestSan: bestSan,
      checkmate: j['checkmate'] == true,
      stalemate: j['stalemate'] == true,
    );
  }
}

/// A position from the lichess cloud evaluation database.
class CloudEval {
  const CloudEval({required this.fen, required this.depth, required this.knodes, required this.lines});

  final String fen;
  final int depth;
  final int knodes;

  /// Lines as engine output (White's point of view, MultiPV order).
  final List<EngineLine> lines;

  static CloudEval? fromJson(String fen, Map<String, Object?> j) {
    final pvs = j['pvs'];
    final depth = (j['depth'] as num?)?.toInt();
    if (pvs is! List || depth == null) return null;
    final lines = <EngineLine>[];
    for (final p in pvs) {
      if (p is! Map) continue;
      final moves = p['moves'];
      if (moves is! String || moves.isEmpty) continue;
      final EngineScore score;
      if (p['mate'] is num) {
        score = EngineScore.mate((p['mate'] as num).toInt());
      } else if (p['cp'] is num) {
        score = EngineScore.cp((p['cp'] as num).toInt());
      } else {
        continue;
      }
      lines.add(EngineLine(multipv: lines.length + 1, depth: depth, score: score, pvUci: moves.split(' ')));
    }
    if (lines.isEmpty) return null;
    return CloudEval(fen: fen, depth: depth, knodes: (j['knodes'] as num?)?.toInt() ?? 0, lines: lines);
  }
}

/// lichess tablebase and cloud-evaluation lookups. Both are best-effort:
/// any failure returns `null` and the app falls back to Stockfish.
class LichessServices {
  LichessServices({http.Client? client, this.token, this.timeout = const Duration(seconds: 3)})
      : _http = client ?? http.Client();

  final http.Client _http;

  /// The lichess token, if the user saved one (sent with cloud-eval
  /// requests only).
  final Future<String?> Function()? token;
  final Duration timeout;

  final Map<String, TablebaseVerdict?> _tb = {};
  final Map<String, CloudEval?> _cloud = {};

  /// Tablebases cover positions with at most this many pieces.
  static const maxPieces = 7;

  static int pieceCount(String fen) => Setup.parseFen(fen).board.occupied.size;

  /// Exact result of an endgame with ≤ 7 pieces (castling rights make a
  /// position unknown to the tablebase).
  Future<TablebaseVerdict?> tablebase(String fen) async {
    final setup = Setup.parseFen(fen);
    if (setup.board.occupied.size > maxPieces || setup.castlingRights.isNotEmpty) return null;
    if (_tb.containsKey(fen)) return _tb[fen];
    final uri = Uri.https('tablebase.lichess.ovh', '/standard', {'fen': fen});
    TablebaseVerdict? v;
    try {
      final r = await _http.get(uri, headers: {'Accept': 'application/json'}).timeout(timeout);
      if (r.statusCode != 200) return null; // 429 / 5xx: try again next time
      final j = jsonDecode(utf8.decode(r.bodyBytes));
      if (j is Map<String, Object?>) v = TablebaseVerdict.fromJson(fen, j);
    } catch (_) {
      return null; // network: try again next time
    }
    _tb[fen] = v;
    return v;
  }

  /// Cloud evaluation if lichess has the position analysed; `null` if not
  /// (404), on errors or time-outs.
  Future<CloudEval?> cloudEval(String fen, {int multiPv = 3}) async {
    final key = '$fen|$multiPv';
    if (_cloud.containsKey(key)) return _cloud[key];
    final uri = Uri.https('lichess.org', '/api/cloud-eval', {'fen': fen, 'multiPv': '$multiPv'});
    final t = await token?.call();
    CloudEval? v;
    try {
      final r = await _http.get(uri, headers: {
        'Accept': 'application/json',
        if (t != null && t.isNotEmpty) 'Authorization': 'Bearer $t',
      }).timeout(timeout);
      if (r.statusCode == 200) {
        final j = jsonDecode(utf8.decode(r.bodyBytes));
        if (j is Map<String, Object?>) v = CloudEval.fromJson(fen, j);
      } else if (r.statusCode != 404) {
        return null; // 429 / 5xx: not cached, maybe later
      }
    } catch (_) {
      return null;
    }
    _cloud[key] = v;
    return v;
  }

  void close() => _http.close();
}
