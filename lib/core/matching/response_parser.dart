import 'dart:convert';

import 'match_models.dart';

/// Tolerant parser for the model's JSON answer.
///
/// Structured output makes malformed JSON rare, but the parser still copes
/// with markdown fences, leading prose, trailing commas, string-typed
/// numbers, scores in 0..1 or 0..10 scale and alternative key names.
abstract final class MatchResponseParser {
  static List<RawMatch> parse(String text) {
    final decoded = _decode(text);
    final List<Object?> items;
    if (decoded is Map<String, Object?>) {
      final m = decoded['matches'] ?? decoded['results'] ?? decoded['lines'];
      if (m is! List) throw const FormatException('Нет поля "matches"');
      items = m;
    } else if (decoded is List) {
      items = decoded;
    } else {
      throw const FormatException('Ответ не является JSON-объектом');
    }

    final out = <RawMatch>[];
    for (final it in items) {
      if (it is! Map) continue;
      final id = _toInt(it['line_id'] ?? it['lineId'] ?? it['id'] ?? it['line']);
      if (id == null) continue;
      final score = _score(it['relevance_score'] ?? it['relevance'] ?? it['score']);
      final title = _str(it['title'] ?? it['name'], 80);
      final explanation = _str(it['explanation'] ?? it['reason'] ?? it['description'], 900);
      out.add(RawMatch(lineId: id, relevanceScore: score, title: title, explanation: explanation));
    }
    return out;
  }

  static Object? _decode(String text) {
    var t = text.trim();
    final fence = RegExp(r'```(?:json)?\s*([\s\S]*?)```').firstMatch(t);
    if (fence != null) t = fence.group(1)!.trim();
    try {
      return jsonDecode(t);
    } on FormatException {
      // fall through to extraction
    }
    final start = t.indexOf(RegExp(r'[\{\[]'));
    final end = t.lastIndexOf(RegExp(r'[\}\]]'));
    if (start == -1 || end <= start) throw const FormatException('JSON не найден в ответе');
    var body = t.substring(start, end + 1);
    body = body.replaceAllMapped(RegExp(r',\s*([\}\]])'), (m) => m.group(1)!);
    try {
      return jsonDecode(body);
    } on FormatException {
      // fall through to salvage
    }
    final salvaged = _completeObjects(t);
    if (salvaged.isNotEmpty) return {'matches': salvaged};
    throw const FormatException('Некорректный JSON в ответе модели');
  }

  /// Salvages an answer cut off by the token limit
  /// (`{"matches":[{…},{…},{"line_id":5,"title":"Жер`): returns every
  /// complete object that has a line id, dropping the unfinished tail.
  static List<Object?> _completeObjects(String t) {
    final out = <Object?>[];
    var depth = 0, start = -1;
    var inString = false, escaped = false;
    for (var i = 0; i < t.length; i++) {
      final ch = t[i];
      if (inString) {
        if (escaped) {
          escaped = false;
        } else if (ch == r'\') {
          escaped = true;
        } else if (ch == '"') {
          inString = false;
        }
        continue;
      }
      if (ch == '"') {
        inString = true;
      } else if (ch == '{') {
        depth++;
        // Items of "matches" sit at depth 2: {"matches":[ {item} ]}.
        if (depth == 2) start = i;
      } else if (ch == '}') {
        if (depth == 2 && start >= 0) {
          try {
            final obj = jsonDecode(t.substring(start, i + 1));
            if (obj is Map && (obj.containsKey('line_id') || obj.containsKey('id'))) out.add(obj);
          } on FormatException {
            // skip a malformed item
          }
          start = -1;
        }
        depth--;
      }
    }
    return out;
  }

  static int? _toInt(Object? v) {
    if (v is int) return v;
    if (v is num) return v.round();
    if (v is String) return int.tryParse(RegExp(r'\d+').firstMatch(v)?.group(0) ?? '');
    return null;
  }

  static int _score(Object? v) {
    double? d;
    if (v is num) d = v.toDouble();
    if (v is String) d = double.tryParse(v.replaceAll('%', '').trim());
    if (d == null || d.isNaN) return 0;
    if (d > 0 && d < 1) d *= 100; // fractional 0..1 scale
    return d.round().clamp(0, 100);
  }

  static String _str(Object? v, int max) {
    final s = (v is String ? v : (v?.toString() ?? '')).trim().replaceAll(RegExp(r'\s+'), ' ');
    return s.length > max ? '${s.substring(0, max - 1)}…' : s;
  }
}

/// Finds chess moves mentioned in free text and checks them against the
/// set of SAN moves that really occur in the engine lines.
abstract final class SanMentionVerifier {
  // Piece moves, captures and castling are unambiguous; bare pawn moves like
  // "d5" are indistinguishable from square names, so they are only checked
  // when written with a move number ("14. f5", "14...f5").
  static final _pieceOrCapture = RegExp(
    r'(?<![A-Za-z0-9])(O-O(?:-O)?|[KQRBN][a-h]?[1-8]?x?[a-h][1-8](?:=[QRBN])?|[a-h]x[a-h][1-8](?:=[QRBN])?)[+#]?(?![A-Za-z0-9])',
  );
  static final _numberedPawn = RegExp(r'\d+\.(?:\.\.)?\s*([a-h][1-8](?:=[QRBN])?)[+#]?(?![A-Za-z0-9])');

  static String normalize(String san) => san.replaceAll(RegExp(r'[+#!?]'), '');

  /// Move-numbered SAN of a formatted line: "4. b4 Bxb4 5. c3" →
  /// {"4.b4", "4...Bxb4", "5.c3"}.
  static Set<String> numbered(String formatted) {
    final out = <String>{};
    int? n;
    var white = true;
    for (final tok in formatted.split(RegExp(r'\s+'))) {
      final num = RegExp(r'^(\d+)\.(\.\.)?$').firstMatch(tok);
      if (num != null) {
        n = int.parse(num.group(1)!);
        white = num.group(2) == null;
        continue;
      }
      if (n == null || tok.isEmpty) continue;
      out.add('$n.${white ? '' : '..'}${normalize(tok)}');
      if (!white) n++;
      white = !white;
    }
    return out;
  }

  static final _numberedAny = RegExp(
    r'(\d+)\.(\.\.)?\s*(O-O(?:-O)?|[KQRBN][a-h]?[1-8]?x?[a-h][1-8](?:=[QRBN])?|[a-h]x?[a-h]?[1-8](?:=[QRBN])?)[+#]?(?![A-Za-z0-9])',
  );

  /// Moves mentioned in [text] that are not in [knownSan]. With [numbered]
  /// (see [SanMentionVerifier.numbered]) a mention with a move number must
  /// also carry the right number and side: "11...Qxf3" is flagged when the
  /// line has "11. Qxf3".
  static List<String> unknownMoves(String text, Set<String> knownSan, {Set<String>? numbered}) {
    final known = knownSan.map(normalize).toSet();
    final out = <String>[];
    if (numbered != null) {
      for (final m in _numberedAny.allMatches(text)) {
        final label = '${m.group(1)}.${m.group(2) ?? ''}${normalize(m.group(3)!)}';
        final display = '${m.group(1)}.${m.group(2) ?? ''}${m.group(2) == null ? ' ' : ''}${normalize(m.group(3)!)}';
        if (known.contains(normalize(m.group(3)!)) && !numbered.contains(label) && !out.contains(display)) {
          out.add(display);
        }
      }
    }
    for (final m in _pieceOrCapture.allMatches(text)) {
      final s = normalize(m.group(1)!);
      if (!known.contains(s) && !out.contains(s)) out.add(s);
    }
    for (final m in _numberedPawn.allMatches(text)) {
      final s = normalize(m.group(1)!);
      if (!known.contains(s) && !out.contains(s)) out.add(s);
    }
    return out;
  }
}
