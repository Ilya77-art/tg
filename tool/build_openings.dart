// Builds assets/openings.tsv from the `chess-opening-info` npm package
// (ISC; data from the CC0 lichess-org/chess-openings dataset).
//
//   dart run tool/build_openings.dart <package>/data/openings.json assets/openings.tsv
//
// Every entry is replayed with dartchess, so the stored position keys are
// exactly the ones the app computes (board, side to move, castling).
import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/core/chess/openings.dart';
import 'package:dartchess/dartchess.dart' hide File;

void main(List<String> args) {
  if (args.length != 2) {
    stderr.writeln('usage: build_openings.dart <openings.json> <out.tsv>');
    exit(64);
  }
  final data = (jsonDecode(File(args[0]).readAsStringSync()) as List).cast<Map<String, dynamic>>();
  final byKey = <String, (String, String, int)>{};
  var skipped = 0;
  for (final e in data) {
    final eco = (e['eco'] as String?)?.trim() ?? '';
    final name = (e['name'] as String?)?.trim().replaceAll('\t', ' ') ?? '';
    final moves = ((e['moves'] as String?) ?? '').split(' ').where((m) => m.isNotEmpty).toList();
    if (!RegExp(r'^[A-E]\d\d$').hasMatch(eco) || name.isEmpty || moves.isEmpty) {
      skipped++;
      continue;
    }
    Position pos = Chess.initial;
    var ok = true;
    for (final u in moves) {
      final m = Move.parse(u);
      if (m == null || !pos.isLegal(m)) {
        ok = false;
        break;
      }
      pos = pos.play(m);
    }
    if (!ok) {
      skipped++;
      continue;
    }
    final key = OpeningBook.keyOf(pos.fen);
    final prev = byKey[key];
    // Transpositions: keep the name reached with the fewest moves.
    if (prev == null || moves.length < prev.$3) byKey[key] = (eco, name, moves.length);
  }
  final keys = byKey.keys.toList()..sort();
  final out = StringBuffer();
  for (final k in keys) {
    final v = byKey[k]!;
    out.writeln('$k\t${v.$1}\t${v.$2}');
  }
  File(args[1]).writeAsStringSync(out.toString());
  stdout.writeln('${keys.length} positions, $skipped skipped');
}
