import 'dart:async';
import 'dart:convert';

import 'package:dartchess/dartchess.dart';
import 'package:http/http.dart' as http;

import '../chess/game_tree.dart';
import '../chess/line_validator.dart';
import '../chess/openings.dart';
import '../engine/engine_models.dart';

enum MastersErrorKind { unauthorized, rateLimited, network, notFound }

class MastersException implements Exception {
  const MastersException(this.kind, this.message);
  final MastersErrorKind kind;
  final String message;

  @override
  String toString() => message;
}

class MasterGameRef {
  const MasterGameRef({
    required this.id,
    required this.white,
    required this.black,
    this.whiteRating,
    this.blackRating,
    this.year,
    this.winner,
  });

  final String id;
  final String white;
  final String black;
  final int? whiteRating;
  final int? blackRating;
  final int? year;

  /// `white`, `black` or `null` for a draw.
  final String? winner;

  String get result => switch (winner) {
        'white' => '1-0',
        'black' => '0-1',
        _ => '½-½',
      };

  static String _short(String name) => name.split(',').first.trim();

  /// `Carlsen – Anand, 2014, 1-0`.
  String get label => '${_short(white)} – ${_short(black)}${year != null ? ', $year' : ''}, $result';

  static MasterGameRef? fromJson(Object? j) {
    if (j is! Map) return null;
    final id = j['id'];
    if (id is! String) return null;
    String name(Object? p) => p is Map ? (p['name'] as String? ?? '?') : '?';
    int? rating(Object? p) => p is Map ? (p['rating'] as num?)?.toInt() : null;
    return MasterGameRef(
      id: id,
      white: name(j['white']),
      black: name(j['black']),
      whiteRating: rating(j['white']),
      blackRating: rating(j['black']),
      year: (j['year'] as num?)?.toInt(),
      winner: j['winner'] as String?,
    );
  }
}

/// A move played by masters in a position, with results.
class MasterMove {
  const MasterMove({
    required this.uci,
    required this.san,
    required this.white,
    required this.draws,
    required this.black,
    this.averageRating,
  });

  final String uci;
  final String san;
  final int white;
  final int draws;
  final int black;
  final int? averageRating;

  int get total => white + draws + black;

  /// Score for White in percent.
  int get whiteScore => total == 0 ? 0 : ((white + draws / 2) * 100 / total).round();
}

class MastersPosition {
  const MastersPosition({required this.moves, required this.topGames, this.opening, this.positionGames});

  final List<MasterMove> moves;
  final List<MasterGameRef> topGames;
  final OpeningName? opening;

  /// Games that reached the position (the explorer's own count; the moves
  /// list is cut to the most played ones).
  final int? positionGames;

  int get totalGames => positionGames ?? moves.fold(0, (a, m) => a + m.total);

  /// Games with [san] in this position (0 when nobody played it).
  int gamesWith(String san) => moves.where((m) => m.san == san).firstOrNull?.total ?? 0;

  factory MastersPosition.fromJson(Map<String, Object?> j) {
    final moves = <MasterMove>[];
    final games = <MasterGameRef>[];
    for (final m in (j['moves'] as List?) ?? const []) {
      if (m is! Map) continue;
      final uci = m['uci'], san = m['san'];
      if (uci is! String || san is! String) continue;
      moves.add(MasterMove(
        uci: uci,
        san: san,
        white: (m['white'] as num?)?.toInt() ?? 0,
        draws: (m['draws'] as num?)?.toInt() ?? 0,
        black: (m['black'] as num?)?.toInt() ?? 0,
        averageRating: (m['averageRating'] as num?)?.toInt(),
      ));
      final g = MasterGameRef.fromJson(m['game']);
      if (g != null) games.add(g);
    }
    final top = [
      for (final g in (j['topGames'] as List?) ?? const []) ?MasterGameRef.fromJson(g),
    ];
    final o = j['opening'];
    final w = j['white'], d = j['draws'], b = j['black'];
    return MastersPosition(
      positionGames: w is num && d is num && b is num ? (w + d + b).toInt() : null,
      moves: moves,
      topGames: [
        ...top,
        for (final g in games)
          if (!top.any((t) => t.id == g.id)) g,
      ],
      opening: o is Map && o['eco'] is String && o['name'] is String
          ? OpeningName(o['eco'] as String, o['name'] as String)
          : null,
    );
  }
}

/// Client of the lichess masters database (over-the-board games of
/// players rated 2200+). Since 2025 every explorer request needs a lichess
/// account token; it is read from secure storage on each call.
class LichessMastersClient {
  LichessMastersClient({http.Client? client, required this.token, this.timeout = const Duration(seconds: 15)})
      : _http = client ?? http.Client();

  final http.Client _http;
  final Future<String?> Function() token;
  final Duration timeout;

  static const host = 'explorer.lichess.ovh';

  Future<Map<String, String>> _headers({String accept = 'application/json'}) async {
    final t = await token();
    return {
      'Accept': accept,
      if (t != null && t.isNotEmpty) 'Authorization': 'Bearer $t',
    };
  }

  Future<http.Response> _get(Uri uri, {String accept = 'application/json'}) async {
    final http.Response r;
    try {
      r = await _http.get(uri, headers: await _headers(accept: accept)).timeout(timeout);
    } on TimeoutException {
      throw const MastersException(MastersErrorKind.network, 'База мастеров не ответила вовремя');
    } catch (e) {
      throw MastersException(MastersErrorKind.network, 'Нет связи с базой мастеров: $e');
    }
    switch (r.statusCode) {
      case 200:
        return r;
      case 401 || 403:
        throw const MastersException(
          MastersErrorKind.unauthorized,
          'База мастеров lichess требует токен: добавьте его в настройках',
        );
      case 429:
        throw const MastersException(MastersErrorKind.rateLimited, 'lichess просит подождать минуту');
      case 404:
        throw const MastersException(MastersErrorKind.notFound, 'Партия не найдена');
      default:
        throw MastersException(MastersErrorKind.network, 'lichess ответил ${r.statusCode}');
    }
  }

  Future<MastersPosition> position(String fen, {int topGames = 15, int moves = 10}) async {
    final uri = Uri.https(host, '/masters', {
      'fen': fen,
      'topGames': '$topGames',
      'moves': '$moves',
    });
    final r = await _get(uri);
    final body = jsonDecode(utf8.decode(r.bodyBytes));
    if (body is! Map<String, Object?>) {
      throw const MastersException(MastersErrorKind.network, 'Неожиданный ответ базы мастеров');
    }
    return MastersPosition.fromJson(body);
  }

  /// Online games of lichess players around [ratings] (the explorer's
  /// rating groups: 1000, 1200, … 2500) in blitz, rapid and classical.
  Future<MastersPosition> lichessGames(String fen, {List<int> ratings = const [1600, 1800], int moves = 12}) async {
    final uri = Uri.https(host, '/lichess', {
      'variant': 'standard',
      'fen': fen,
      'speeds': 'blitz,rapid,classical',
      'ratings': ratings.join(','),
      'moves': '$moves',
      'topGames': '0',
      'recentGames': '0',
    });
    final r = await _get(uri);
    final body = jsonDecode(utf8.decode(r.bodyBytes));
    if (body is! Map<String, Object?>) {
      throw const MastersException(MastersErrorKind.network, 'Неожиданный ответ базы lichess');
    }
    return MastersPosition.fromJson(body);
  }

  Future<String> gamePgn(String id) async {
    final r = await _get(Uri.https(host, '/masters/pgn/$id'), accept: 'application/x-chess-pgn');
    return utf8.decode(r.bodyBytes);
  }

  /// Checks a token against the lichess account endpoint; returns the
  /// username or throws [MastersException].
  Future<String> verifyToken(String t) async {
    final http.Response r;
    try {
      r = await _http
          .get(Uri.https('lichess.org', '/api/account'), headers: {'Authorization': 'Bearer $t'})
          .timeout(timeout);
    } catch (e) {
      throw MastersException(MastersErrorKind.network, 'Нет связи с lichess: $e');
    }
    if (r.statusCode == 401 || r.statusCode == 403) {
      throw const MastersException(MastersErrorKind.unauthorized, 'lichess не принял токен');
    }
    if (r.statusCode != 200) throw MastersException(MastersErrorKind.network, 'lichess ответил ${r.statusCode}');
    final j = jsonDecode(utf8.decode(r.bodyBytes));
    return j is Map && j['username'] is String ? j['username'] as String : '?';
  }

  void close() => _http.close();
}

/// The part of a master game that follows a given position.
class MasterFragment {
  const MasterFragment({required this.line, required this.restUci, required this.headers});

  /// Up to `maxPlies` moves from the position (score to be filled in by the
  /// engine).
  final ValidatedLine line;

  /// All moves of the game from the position to the end.
  final List<String> restUci;
  final Map<String, String> headers;

  /// `Carlsen – Anand, 2014, 1-0` from the PGN headers.
  String get label {
    String short(String? n) => (n ?? '?').split(',').first.trim();
    final year = RegExp(r'^\d{4}').firstMatch(headers['Date'] ?? '')?.group(0);
    final result = switch (headers['Result']) {
      '1-0' => '1-0',
      '0-1' => '0-1',
      '1/2-1/2' => '½-½',
      _ => '',
    };
    return [
      '${short(headers['White'])} – ${short(headers['Black'])}',
      ?year,
      if (result.isNotEmpty) result,
    ].join(', ');
  }

  /// Finds [fen] (by board, side to move and castling rights) in the main
  /// line of [pgn] and returns the continuation, or `null` if the game
  /// never reaches it.
  static MasterFragment? fromPgn(String pgn, String fen, {required int lineId, int maxPlies = 16}) {
    final PgnGame<PgnNodeData> game;
    try {
      game = PgnGame.parsePgn(pgn);
    } catch (_) {
      return null;
    }
    final target = OpeningBook.keyOf(fen);
    Position pos = PgnGame.startingPosition(game.headers);
    final sans = game.moves.mainline().map((d) => d.san).toList();
    var i = 0;
    while (OpeningBook.keyOf(pos.fen) != target) {
      if (i >= sans.length) return null;
      final m = pos.parseSan(sans[i]);
      if (m == null) return null;
      pos = pos.play(m);
      i++;
    }
    final rest = <String>[];
    for (var j = i; j < sans.length; j++) {
      final m = pos.parseSan(sans[j]);
      if (m == null) break;
      rest.add(GameTree.standardUci(pos, m));
      pos = pos.play(m);
    }
    if (rest.isEmpty) return null;
    final line = LineValidator.validate(
      startFen: fen,
      line: EngineLine(multipv: lineId, depth: 0, score: const EngineScore.cp(0), pvUci: rest),
      maxPlies: maxPlies,
    );
    if (line.isEmpty) return null;
    return MasterFragment(line: line, restUci: rest, headers: {...game.headers});
  }
}
