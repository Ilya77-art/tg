import 'dart:convert';

import '../masters/championship_data.dart';
import 'game_tree.dart';

/// The counters at the end of FEN don't affect which move can be played.
String positionKey(String fen) => fen.split(' ').take(4).join(' ');

class BookGame {
  BookGame(this.id, this.tree)
      : moves = tree.mainline(),
        title = _caption(tree),
        details = ['Event', 'Date', 'ECO', 'Opening', 'Round']
            .map((k) => (tree.headers[k] ?? '').replaceFirst('.??.??','')).where((s) => s.isNotEmpty && !s.startsWith('?')).join(' · ');
  final int id;
  final GameTree tree;
  final List<MoveNode> moves;
  final String title, details;
  String get result => (tree.headers['Result'] ?? '*').replaceAll('1/2-1/2', '½-½');
  String get year => tree.headers['Date']?.split('.').first ?? '';
  late final terms = '$title $details $result ${moves.map((n) => n.san).join(' ')}'.toLowerCase();

  static String _caption(GameTree tree) {
    final names = [tree.headers['White'], tree.headers['Black']];
    return names.every((s) => s == null || s == '?')
        ? tree.mainline().take(6).map((m) => m.san).join(' ')
        : names.map((s) => s ?? '?').join(' – ');
  }
}

typedef BookHit = ({BookGame game, int ply});

class DesktopBook {
  DesktopBook(this.games, {this.skipped = 0}) {
    // One vote per game for a position even after a repetition.
    for (final g in games) {
      final seen = <String>{};
      for (final node in [g.tree.root, ...g.moves]) {
        final key = positionKey(node.fen);
        if (seen.add(key)) (positions[key] ??= []).add((game:g, ply:node.ply));
      }
    }
  }

  final List<BookGame> games;
  final int skipped;
  final positions = <String, List<BookHit>>{};

  List<BookHit> find(String text, {String? fen}) {
    final words = text.toLowerCase().trim().split(RegExp(r'\s+'));
    final Iterable<BookHit> hits = fen == null
        ? games.map((g) => (game:g, ply:0))
        : positions[positionKey(fen)] ?? const <BookHit>[];
    if (text.trim().isEmpty) return hits.toList();
    return hits.where((h) => words.every(h.game.terms.contains)).toList();
  }

  static DesktopBook masters() {
    final games = <BookGame>[];
    for (final (year, round, white, black, result, moves) in championshipGames) {
      final tree = GameTree();
      tree.headers.addAll({
        'Event':'Чемпионат мира', 'Round':'$round', 'Date':'$year.??.??',
        'White':white, 'Black':black, 'Result':result.replaceAll('½-½','1/2-1/2'),
      });
      tree.addLine(tree.root, moves.split(' '));
      games.add(BookGame(games.length, tree));
    }
    return DesktopBook(games);
  }

  /// PGN tag sections follow movetext. Bracketed annotations inside a
  /// multiline comment must not start another game.
  static Iterable<String> records(String text) sync* {
    final chunk = StringBuffer();
    var comment = false, moves = false, finished = false;
    final header = RegExp(r'^\[\w+\s+"');
    final end = RegExp(r'(?:^|\s)(?:1-0|0-1|1/2-1/2|\*)\s*$');
    for (final raw in const LineSplitter().convert(text.replaceFirst('\ufeff', ''))) {
      final s = raw.trim();
      if (s.startsWith('%') && !comment) continue;
      final tag = !comment && header.hasMatch(s);
      if (moves && !comment && (tag || (finished && s.isEmpty))) {
        yield chunk.toString();
        chunk.clear();
        moves = finished = false;
      }
      chunk.writeln(raw);
      if (tag || s.isEmpty) continue;
      final line = StringBuffer();
      for (final ch in s.split('')) {
        if (comment) {
          if (ch == '}') comment = false;
        } else if (ch == '{') {
          comment = true;
        } else if (ch == ';') {
          break;
        } else {
          line.write(ch);
        }
      }
      if (line.toString().trim().isNotEmpty) {
        moves = true;
        finished = end.hasMatch(line.toString());
      }
    }
    if (chunk.toString().trim().isNotEmpty) yield chunk.toString();
  }

  static DesktopBook parse(String text) {
    final games = <BookGame>[];
    var skipped = 0;
    for (final record in records(text)) {
      try {
        final tree = GameTree.fromPgn(record, strict:true);
        games.add(BookGame(games.length, tree));
      } catch (_) {
        skipped++;
      }
    }
    if (games.isEmpty) throw const FormatException('Нет партий с легальными ходами.');
    return DesktopBook(games, skipped:skipped);
  }
}
