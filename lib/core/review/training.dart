import 'dart:convert';

import 'package:dartchess/dartchess.dart';

import '../chess/game_tree.dart';
import '../chess/line_validator.dart';
import '../features/board_ideas.dart';
import '../features/position_feature_extractor.dart';
import '../features/position_features.dart';
import '../settings/kv_store.dart';
import 'game_review.dart';

class Lesson {
  Lesson({required this.fen, required this.played, required this.theme, required this.reason,
    required this.answers, required this.reply, required this.drop, this.attempts = 0, this.solved = 0});

  final String fen, played, theme, reason, reply;
  final int drop;
  final List<ValidatedLine> answers;
  int attempts, solved;
  int interval = 0;
  int due = 0;

  // Local calendar days, including across daylight saving transitions.
  static int day(DateTime date) => DateTime.utc(date.year, date.month, date.day).millisecondsSinceEpoch ~/ Duration.millisecondsPerDay;

  void grade(bool unaided, DateTime now) {
    attempts++;
    if (unaided) solved++;
    interval = !unaided ? 0 : switch (interval) {0 => 1, 1 => 3, 3 => 7, _ => 14};
    due = day(now) + interval;
  }
  bool get white => fen.split(' ')[1] == 'w';
  String get id => GameReview.keyOf(fen);
  ValidatedLine? accept(NormalMove move) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    if (!pos.isLegal(move)) return null;
    final uci = GameTree.standardUci(pos, move);
    return answers.where((a) => GameTree.standardUci(pos, Move.parse(a.uci.first)!) == uci).firstOrNull;
  }

  Map<String, Object> json() => {
    'fen': fen, 'played': played, 'theme': theme, 'reason': reason, 'reply': reply,
    'interval': interval, 'due': due, 'drop': drop, 'attempts': attempts, 'solved': solved,
    'answers': [for (final a in answers) a.toStorage()],
  };

  static Lesson? restore(Map<String, dynamic> data) {
    try {
      final fen = data['fen'] as String;
      final answers = [for (final raw in data['answers'] as List) ValidatedLine.fromJson(raw)];
      if (answers.isEmpty || answers.any((a) => a.isEmpty || a.startFen != fen || a.uci.length != a.fens.length)) return null;
      return Lesson(fen: fen, played: data['played'], theme: data['theme'], reason: data['reason'],
          reply: data['reply'], drop: data['drop'], attempts: data['attempts'], solved: data['solved'], answers: answers)
          ..interval = data['interval'] ?? 0
          ..due = data['due'] ?? 0;
    } catch (_) {
      return null;
    }
  }
}

abstract final class ExerciseBuilder {
  static const _tactics = {
    'fork': 'вилка', 'pin': 'связка', 'skewer': 'линейный удар', 'discovered_check': 'вскрытый шах',
    'discovered_attack': 'вскрытое нападение', 'double_check': 'двойной шах', 'trapped': 'ловля фигуры',
    'free_capture': 'незащищённая фигура', 'promotion': 'превращение пешки',
    'deflection': 'отвлечение защитника', 'remove_guard': 'устранение защитника',
    'clearance': 'освобождение поля', 'zwischenzug': 'промежуточный ход',
  };

  static (String, String) _topic(LineProfile best, LineProfile? punish, ValidatedLine line, MoveNode played) {
    final side = best.moverWhite ? Side.white : Side.black;
    final initial = Chess.fromSetup(Setup.parseFen(line.startFen));
    final actual = Chess.fromSetup(Setup.parseFen(played.fen));
    final after = Chess.fromSetup(Setup.parseFen(line.fens.first));
    final first = line.san.first;
    if (best.score.pov(white: best.moverWhite).sortValue > 90000) {
      return ('Упущенная матовая атака', 'Проверьте форсированное продолжение с $first. Движок видит мат.');
    }
    if (punish != null && punish.score.pov(white: best.moverWhite).sortValue < -90000) {
      return ('Защита от мата', 'Ход ${played.san} допускает мат. Рассмотрите $first и проверьте поля отхода короля.');
    }
    for (final p in [if (punish != null) punish, best]) {
      final mark = p.tactics.markers.where((m) => m.byWhite == p.moverWhite &&
          m.ply == 0 && _tactics.containsKey(m.type)).firstOrNull;
      if (mark != null) {
        final who = p == best ? 'Упущено' : 'Допущено';
        return ('$who · ${_tactics[mark.type]}', mark.text);
      }
    }
    final posMove = Move.parse(line.uci.first)! as NormalMove;
    final actualMove = Move.parse(played.uci)! as NormalMove;
    final improved = BoardIdeas.after(initial, posMove, after);
    final done = BoardIdeas.after(initial, actualMove, actual);
    for (final id in const ['blockade','behind_passer','protected_passer','passer_push','opposition',
        'doubled_rooks','rook_lift','seventh','central_knight','cutoff','luft','open_rook','connect_rooks',
        'semi_open','king_center','central_duo','remove_pair','fianchetto','battery']) {
      if (improved.containsKey(id) && !done.containsKey(id)) {
        return ('Упущено · ${BoardIdeas.labels[id]}', improved[id]!);
      }
    }
    if (first.startsWith('O-O') && !played.san.startsWith('O-O')) {
      return ('Безопасность короля', 'Вместо ${played.san} движок предлагает рокировку. Сравните укрытие короля в двух позициях.');
    }
    for (final s in actual.board.bySide(side).squares) {
      if (actual.board.roleAt(s) == Role.king) continue;
      if (PositionFeatureExtractor.staticExchange(actual.board, s, side.opposite) >= 3 &&
          (after.board.sideAt(s) != side || PositionFeatureExtractor.staticExchange(after.board, s, side.opposite) < 3)) {
        return ('Потеря материала', 'После ${played.san} проверьте взятие на ${s.name} и порядок ответных взятий.');
      }
    }
    // Compare the two resulting boards before assigning a strategic topic.
    // Avoid blaming the player for a weakness that was already unavoidable.
    final mine = side == Side.white;
    final actualPawns = actual.board.piecesOf(side, Role.pawn);
    final preferredPawns = after.board.piecesOf(side, Role.pawn);
    final runner = actual.board.piecesOf(side.opposite, Role.pawn).squares.where((s) =>
        BoardIdeas.passed(actual.board, side.opposite, s) &&
        (!after.board.piecesOf(side.opposite, Role.pawn).has(s) || !BoardIdeas.passed(after.board, side.opposite, s)) &&
        !BoardIdeas.passed(initial.board, side.opposite, s)).firstOrNull;
    if (runner != null) {
      return ('Создание чужой проходной', 'После ${played.san} у соперника появляется проходная ${runner.name}. Сравните с $first.');
    }
    bool isolated(Iterable<Square> ps, Square sq) => !ps.any((s) => (s.file - sq.file).abs() == 1);
    final weak = actualPawns.squares.where((s) =>
        isolated(actualPawns.squares, s) && !isolated(preferredPawns.squares, s) &&
        !isolated(initial.board.piecesOf(side, Role.pawn).squares, s)).firstOrNull;
    if (weak != null) {
      return ('Изоляция пешки', 'В партии пешка ${weak.name} осталась без соседних пешек. Проверьте, как $first сохраняет поддержку.');
    }
    final king = actual.board.kingOf(side)!;
    int shield(Board b) => (kingAttacks(king) & b.piecesOf(side, Role.pawn)).size;
    if (actual.board.queens.isNotEmpty && king == after.board.kingOf(side) &&
        king == initial.board.kingOf(side) && shield(actual.board) < shield(initial.board) &&
        shield(actual.board) < shield(after.board)) {
      return ('Безопасность короля', 'Ход ${played.san} уменьшает пешечное прикрытие короля на ${king.name}. Сравните с $first.');
    }
    final goal = best.strategy.of(mine);
    if (goal.minorityAttack != null && !played.san.startsWith('b')) {
      return ('Атака меньшинства', 'В варианте движка есть план ${goal.minorityAttack}. Проверьте, какую слабость он создаёт.');
    }
    if (goal.outposts.any((o) => o.endsWith(posMove.to.name)) && actualMove.to != posMove.to) {
      return ('Игра за форпост', 'На ${posMove.to.name} фигуру трудно вытеснить пешкой. Сравните маршруты в двух вариантах.');
    }
    final role = initial.board.roleAt(posMove.from);
    if (role == Role.pawn && (posMove.to.file == 3 || posMove.to.file == 4)) {
      return ('Игра в центре', 'Сравните, какие поля контролирует пешка после $first и что меняет ответ соперника.');
    }
    if ((role == Role.knight || role == Role.bishop) && posMove.from.rank == (best.moverWhite ? 0 : 7)) {
      return ('Развитие фигур', 'Ход $first вводит в игру фигуру с ${posMove.from.name}. Сравните темпы развития сторон.');
    }
    if (best.phaseEnd == 'endgame' && role == Role.king) {
      return ('Активность короля', 'Сравните путь короля через ${posMove.to.name} с продолжением партии.');
    }
    if (first.contains('x') || first.endsWith('+')) {
      return ('Форсирующие ходы', 'Проверьте шахи и взятия до выбора плана. Начните расчёт с $first.');
    }
    return ('Другие решения', 'Сравните $first и ${played.san}. Проследите ответ соперника в каждой линии.');
  }

  static List<Lesson> fromReview(GameReview review, bool white, ReviewEval? Function(String) at) {
    final lessons = <Lesson>[];
    const extractor = PositionFeatureExtractor();
    for (final mistake in review.marked(white: white)) {
      final node = mistake.node;
      final fen = node.parent!.fen;
      final before = at(fen), after = at(node.fen);
      if (before == null || after == null || before.result.cancelled || after.result.cancelled ||
          mistake.bestUci == null || before.result.lines.isEmpty) continue;
      final top = before.score.pov(white: white).sortValue;
      final lines = <ValidatedLine>[];
      for (final l in before.result.lines) {
        final cp = l.score.pov(white: white).sortValue;
        if (top - cp > (before.score.isMate ? 0 : 25)) continue;
        final checked = LineValidator.validate(startFen: fen, line: l, maxPlies: 8);
        if (!checked.isEmpty && !checked.truncated && checked.uci.first != node.uci) lines.add(checked);
      }
      if (lines.isEmpty || lines.first.uci.first != mistake.bestUci) continue;
      final reply = after.result.lines.isEmpty ? null :
          LineValidator.validate(startFen: node.fen, line: after.result.lines.first, maxPlies: 6);
      final (topic, reason) = _topic(extractor.extract(lines.first),
          reply == null || reply.isEmpty ? null : extractor.extract(reply), lines.first, node);
      lessons.add(Lesson(fen: fen, played: node.san, theme: topic, reason: reason, answers: lines,
          reply: reply?.formatted() ?? (after.terminal == 'stalemate' ? 'Пат' : ''),
          drop: (mistake.winBefore - mistake.winAfter).round()));
    }
    return lessons;
  }
}

/// A snapshot of the reviewed main line only. Side lines and private comments
/// stay in the original document. The index is the ply BEFORE the error.
class CoachGame {
  CoachGame(this.root, this.moves, this.white, this.title, this.accuracy, this.topics);
  final String root, title;
  final List<String> moves;
  final bool white;
  final int? accuracy;
  final Map<int,String> topics;
  String get id => '${GameReview.keyOf(root)} ${moves.join(' ')}';

  factory CoachGame.review(GameTree tree, bool white, String? title, GameReview review, List<Lesson> tasks) {
    final main = tree.mainline();
    final scores = review.accuracy;
    return CoachGame(tree.rootFen, [for (final m in main) m.uci], white,
      title ?? main.take(6).map((m) => m.san).join(' '),
      (white ? scores.$1 : scores.$2)?.round(), {
        for (final (i,m) in main.indexed)
          if (tasks.where((t) => t.fen == m.parent!.fen && t.played == m.san).firstOrNull case final task?)
            i: task.theme,
      });
  }

  GameTree replay() {
    final tree = GameTree(root);
    var node = tree.root;
    for (final uci in moves) {
      final move = Move.parse(uci);
      if (move == null) throw const FormatException();
      node = tree.addMove(node, move) ?? (throw const FormatException());
    }
    return tree;
  }

  Map<String,Object?> json() => {
    'root':root, 'moves':moves, 'white':white, 'title':title, 'accuracy':accuracy,
    'topics':{for (final e in topics.entries) e.key.toString():e.value},
  };

  factory CoachGame.restore(Map<String,dynamic> data) => CoachGame(
    data['root'], List<String>.from(data['moves']), data['white'], data['title'], data['accuracy'],
    {for(final e in (data['topics'] as Map).entries) int.parse(e.key): e.value as String});
}

/// One card per position. Replaying a PGN or cycling through a repetition
/// cannot inflate a weakness. Nothing is sent to a remote service.
class TrainingBook {
  TrainingBook(this.store);
  final KvStore store;
  static const key = 'training_positions_v1';
  static const _historyKey = 'coach_v2';
  final games = <CoachGame>[];

  // Count each theme once per game, even if it recurred on several moves.
  Map<String,int> get recurring {
    final counts = <String,int>{};
    for (final game in games) {
      for (final topic in game.topics.values.toSet()) {
        if (topic != 'Другие решения') counts[topic] = (counts[topic] ?? 0) + 1;
      }
    }
    counts.removeWhere((_, n) => n < 2);
    return counts;
  }

  List<Lesson> today(DateTime now) {
    final day = Lesson.day(now), freq = recurring;
    final tasks = deck.where((l) => l.due <= day).toList();
    int priority(Lesson l) => (l.attempts > 0 && l.interval == 0 ? 100000 : 0)
        + (freq[l.theme] ?? 0) * 1000 + l.drop;
    tasks.sort((a,b) => priority(b).compareTo(priority(a)));
    return tasks.take(5).toList();
  }

  final Map<String, Lesson> _cards = {};
  List<Lesson> get deck {
    final frequency = counts;
    return _cards.values.toList()..sort((a, b) {
      final done = a.solved.compareTo(b.solved);
      if (done != 0) return done;
      final freq = (frequency[b.theme] ?? 0).compareTo(frequency[a.theme] ?? 0);
      return freq != 0 ? freq : b.drop.compareTo(a.drop);
    });
  }

  Map<String, int> get counts {
    final out = <String, int>{};
    for (final c in _cards.values) {
      if (c.theme != 'Другие решения') out.update(c.theme, (v) => v + 1, ifAbsent: () => 1);
    }
    return out;
  }

  Future<void> read() async {
    final raw = await store.getString(_historyKey) ?? await store.getString(key);
    if (raw == null) return;
    final decoded = jsonDecode(raw);
    final data = decoded is List ? decoded : decoded['cards'] as List;
    games.clear();
    _cards.clear();
    if (decoded is Map) {
      for (final item in decoded['games'] as List) {
        games.add(CoachGame.restore(item));
      }
    }
    for (final item in data.whereType<Map<String, dynamic>>()) {
      final c = Lesson.restore(item);
      if (c != null) _cards[c.id] = c;
    }
  }

  Future<void> add(Iterable<Lesson> tasks, {CoachGame? game}) async {
    if (game != null) {
      games.removeWhere((g) => g.id == game.id);
      games.insert(0, game);
      if (games.length > 50) games.removeLast();
    }
    for (final c in tasks) {
      final old = _cards[c.id];
      c.attempts = old?.attempts ?? 0;
      c.solved = old?.solved ?? 0;
      c.interval = old?.interval ?? 0;
      c.due = old?.due ?? 0;
      _cards[c.id] = c;
    }
    while (_cards.length > 200) {
      _cards.remove(_cards.keys.first);
    }
    await save();
  }

  Future<void> save() => store.setString(_historyKey, jsonEncode({
    'cards':[for (final c in _cards.values) c.json()],
    'games':[for (final g in games) g.json()],
  }));
  Future<void> clear() async {
    _cards.clear();
    games.clear();
    await save();
    await store.setString(key,'[]');
  }
}
