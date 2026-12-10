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
      throw const FormatException('Некорректный JSON в ответе модели');
    }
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

  static List<String> unknownMoves(String text, Set<String> knownSan) {
    final known = knownSan.map(normalize).toSet();
    final out = <String>[];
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
