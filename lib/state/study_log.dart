import 'dart:convert';

import '../core/chess/game_tree.dart';
import '../core/chess/line_validator.dart';
import '../core/engine/engine_models.dart';
import '../core/settings/kv_store.dart';

enum Detail {
  brief('Краткий', 3),
  coach('Тренер', 6),
  expert('Эксперт', 16);

  const Detail(this.label, this.plies);
  final String label;
  final int plies;
}

class StudyNote {
  StudyNote(
    this.fen,
    this.pgn,
    this.path,
    this.title, {
    this.answer = '',
    this.ply = 0,
    this.pinned = false,
    this.rejected = false,
    this.comment = '',
    this.lines = const [],
    DateTime? time,
  }) : time = time ?? DateTime.now();

  final String fen, pgn, title;
  final List<int> path;
  final DateTime time;
  String comment, answer;
  bool pinned, rejected;
  int ply;
  List<ValidatedLine> lines;

  Map<String, Object> encode(int game) => {
    'game': game,
    'fen': fen,
    'path': path,
    'title': title,
    'time': time.toIso8601String(),
    'answer': answer,
    'comment': comment,
    'pinned': pinned,
    'rejected': rejected,
    'ply': ply,
    'lines': [for (final l in lines) l.toJson()],
  };

  static StudyNote decode(Map<String, dynamic> x, List games) {
    final lines = <ValidatedLine>[];
    for (final item in x['lines'] as List) {
      final l = ValidatedLine.fromJson(item);
      final checked = LineValidator.validate(
        startFen: l.startFen,
        maxPlies: l.uci.length,
        line: EngineLine(multipv: l.lineId, depth: l.depth, score: l.score, pvUci: l.uci),
      );
      if (!checked.isEmpty && !checked.truncated) lines.add(checked);
    }
    return StudyNote(
      x['fen'],
      games[x['game']],
      List<int>.from(x['path']),
      x['title'],
      time: DateTime.parse(x['time']),
      answer: x['answer'],
      comment: x['comment'],
      pinned: x['pinned'],
      rejected: x['rejected'],
      ply: x['ply'],
      lines: lines,
    );
  }
}

/// One local journal per application. Serialize writes so that a slow save
/// cannot replace a more recent edit. Store each distinct PGN only once.
class StudyLog {
  StudyLog(this.store);
  final KvStore? store;
  static const key = 'research.v1';
  final notes = <StudyNote>[];
  Detail detail = Detail.coach;
  bool failed = false;
  bool _damaged = false;
  late final Future<void> ready = _read();
  Future<void>? _pending;

  Future<void> _read() async {
    try {
      final raw = await store?.getString(key);
      if (raw == null) return;
      final data = jsonDecode(raw);
      detail = Detail.values.byName(data['detail']);
      for (final n in data['notes'] as List) {
        try {
          notes.add(StudyNote.decode(n, data['games']));
        } catch (_) {
          _damaged = failed = true;
        }
      }
    } catch (_) {
      _damaged = failed = true;
    }
  }

  Future<void> save() => _pending = (_pending ?? ready).then((_) async {
    if (_damaged || store == null) return;
    try {
      final games = <String, int>{};
      final items = [for (final n in notes) n.encode(games.putIfAbsent(n.pgn, () => games.length))];
      await store!.setString(
        key,
        jsonEncode({'detail': detail.name, 'games': games.keys.toList(), 'notes': items}),
      );
      failed = false;
    } catch (_) {
      failed = true;
    }
  });

  StudyNote record(
    GameTree tree,
    MoveNode node,
    String title, {
    String answer = '',
    List<ValidatedLine> lines = const [],
    int ply = 0,
    bool pinned = false,
  }) {
    final item = StudyNote(
      node.fen,
      tree.toPgn(),
      [for (final m in tree.pathTo(node)) m.parent!.children.indexOf(m)],
      title,
      answer: answer,
      lines: lines,
      ply: ply,
      pinned: pinned,
    );
    notes.insert(0, item);
    save();
    return item;
  }
}
