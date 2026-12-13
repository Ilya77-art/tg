part of 'plan_comparer.dart';

/// A sample continuation, never an assertion that the position is forced.
/// The root score stays at the root, even after several independent searches.
class Horizon {
  const Horizon(this.line, this.stop);
  final ValidatedLine line;
  final String stop;
  int get turns => (line.uci.length + 1) ~/ 2;

  static Future<Horizon> build(ValidatedLine seed, EngineAnalyse analyse, EngineConfig config,
      CancelToken cancel, {int turns = 15, void Function(int)? progress}) async {
    final limit = turns.clamp(10, 15) * 2;
    ValidatedLine replay(List<String> moves) => LineValidator.validate(
      startFen: seed.startFen, maxPlies: limit,
      line: EngineLine(multipv: seed.lineId, depth: seed.depth, score: seed.score, pvUci: moves));
    var l = replay(seed.uci);
    if (l.isEmpty || l.truncated) throw const FormatException('Начальная линия не прошла проверку.');
    final seen = <String, int>{};
    int checked = -1;
    while (true) {
      if (cancel.isCancelled) throw StateError('Отменено');
      for (; checked < l.fens.length; checked++) {
        final fen = checked == -1 ? l.startFen : l.fens[checked];
        final key = fen.split(' ').take(4).join(' ');
        final pos = Chess.fromSetup(Setup.parseFen(fen));
        final repeats = seen.update(key, (n) => n + 1, ifAbsent: () => 1);
        final reason = pos.isCheckmate ? 'Мат' : pos.isStalemate ? 'Пат' :
            pos.isGameOver ? 'Конец игры' : repeats >= 3 ? 'Третье появление позиции' :
            int.parse(fen.split(' ')[4]) >= 100 ? 'Правило 50 ходов' : null;
        if (reason != null) return Horizon(replay(l.uci.take(checked + 1).toList()), reason);
      }
      progress?.call((l.uci.length + 1) ~/ 2);
      if (l.uci.length >= limit) return Horizon(l, 'Горизонт расчёта');
      final r = await analyse(l.endFen, config.copyWith(multiPv: 1, searchMoves: const [],
          depth: math.min(config.depth ?? 14, 14)), cancel: cancel);
      if (cancel.isCancelled || r.cancelled || r.fen != l.endFen) throw StateError('Расчёт прерван');
      final more = r.lines.firstOrNull?.pvUci;
      if (more == null || more.isEmpty) return Horizon(l, 'Нет продолжения от движка');
      final next = replay([...l.uci, ...more]);
      if (next.truncated) return Horizon(l, 'Продолжение не прошло проверку');
      l = next;
    }
  }

  /// Each step starts with our move and includes the intervening response.
  List<({int ply, String title, String detail, String change})> get stages {
    final moves = PlanComparer._moverMoves(line.startFen, line);
    final span = ((moves.length + 2) ~/ 3) * 2;
    if (span == 0) return [];
    final result = <({int ply, String title, String detail, String change})>[];
    for (var start = 0; start < line.san.length; start += span) {
      final end = math.min(start + span, line.san.length);
      final before = start == 0 ? line.startFen : line.fens[start - 1];
      final delta = PositionDelta.compute(before, line.fens[end - 1]);
      final own = moves.where((m) => m.ply >= start && m.ply < end).toList();
      final motif = own.where((m) => m.contact || m.castles || m.label.endsWith('+') || m.label.endsWith('#'))
          .firstOrNull ?? own.first;
      final paths = PlanComparer._routes(own).where((r) => r.squares.length >= 3);
      final detail = [
        '${motif.label} · ${_action(motif)}',
        for (final p in paths.take(2)) '${PlanComparer._roleNom[p.role]} · ${p.squares.map((s) => s.name).join(' → ')}',
        ...delta.structuralSentences().take(2),
      ].join(' ');
      final reply = [for (var i = start + 1; i < end; i += 2) i];
      final critical = reply.where((i) => _replyIdea(line, i) != null).firstOrNull ?? reply.firstOrNull;
      final aim = own.last;
      final pivotBoard = critical == null ? null : Setup.parseFen(line.fens[critical]).board;
      final target = aim.to;
      final condition = pivotBoard == null ? '' :
          pivotBoard.sideAt(target) == Setup.parseFen(before).turn
            ? 'При нападении на ${target.name} сначала проверьте защиту фигуры.'
            : aim.contact ? 'Если пешечный контакт на ${target.name} исчезнет, пересмотрите подрыв.'
            : 'Если соперник перекроет путь на ${target.name}, проверьте другой маршрут.';
      final change = critical == null ? stop :
          'После ${_label(line, critical)} ${_replyIdea(line, critical) ?? 'сравните расстановку фигур.'} '
          '${critical + 1 < line.san.length ? 'Продолжение — ${_label(line, critical + 1)}. ' : ''}'
          '${critical == line.san.length - 1 && stop != 'Горизонт расчёта' ? stop : condition}';
      result.add((ply: start, title: const ['Подготовка', 'Реализация', 'Итог'][result.length],
          detail: detail, change: change));
    }
    return result;
  }
}

/// Compare independent replies after an actual move. Evaluate the opponent's
/// ideas from their side, including their follow-up after our defence.
class CounterPlan {
  CounterPlan(this.line) : idea = PlanComparer.plans(line.startFen, [line],
      [const PositionFeatureExtractor().extract(line)]).first;
  final ValidatedLine line;
  final Plan idea;
  String get goal => '${idea.title}. ${_replyIdea(line, 0) ?? idea.idea}';
  String get defence {
    if (line.san.length < 2) return line.san.first.endsWith('#') ? 'Мат. Защиту нужно искать раньше.' : 'Нет рассчитанного ответа.';
    final response = PlanComparer._moverMoves(line.fens.first, LineValidator.validate(
        startFen: line.fens.first, line: EngineLine(multipv: 1, depth: line.depth,
          score: line.score, pvUci: line.uci.sublist(1)))).first;
    return 'Ваш ответ — ${_label(line, 1)}. ${_action(response)}'
        '${line.san.length > 2 ? ' Дальше соперник может сыграть ${_label(line, 2)}.' : ''}';
  }

  static Future<List<CounterPlan>> after(String fen, EngineAnalyse analyse,
      EngineConfig config, CancelToken token) async {
    if (Chess.fromSetup(Setup.parseFen(fen)).isGameOver) return [];
    final r = await analyse(fen, config.copyWith(multiPv: 3, searchMoves: const []), cancel: token);
    if (r.fen != fen || r.cancelled || token.isCancelled) throw StateError('Расчёт прерван');
    return [for (final l in LineValidator.validateAll(startFen: fen, lines: r.lines))
      if (!l.truncated) CounterPlan(l)];
  }
}

enum MapLayer {
  route('Маршрут'), reply('Ответы'), weak('Слабости'), breaks('Подрывы'), key('Поля');
  const MapLayer(this.label);
  final String label;
}

typedef MapMark = ({MapLayer layer, Square from, Square? to, String note});

/// A new overlay for every displayed FEN, including the opponent's turns.
/// Candidate levers are legal possibilities, not evaluations of their merit.
List<MapMark> strategyMap(ValidatedLine line, int ply) {
  final pos = Chess.fromSetup(Setup.parseFen(ply == 0 ? line.startFen : line.fens[ply - 1]));
  final b = pos.board;
  final marks = <MapMark>[];
  for (final side in Side.values) {
    final who = side == Side.white ? 'Белые' : 'Чёрные';
    final pawns = PawnSnapshot.of(b, side);
    void point(String name, MapLayer layer, String note) {
      marks.add((layer: layer, from: Square.parse(name)!, to: null, note: '$who · $name · $note'));
    }
    for (final s in pawns.isolated) { point(s, MapLayer.weak, 'изолированная пешка'); }
    for (final s in pawns.backward) { point(s, MapLayer.weak, 'отсталая пешка'); }
    for (final s in PositionDelta.holes(b, side).take(4)) { point(s, MapLayer.weak, 'слабое поле'); }
    for (final s in pawns.passed) { point(s, MapLayer.key, 'проходная'); }
    for (final s in PositionDelta.outpostSquares(b, side)) { point(s, MapLayer.key, 'форпост'); }
    for (final s in b.bySide(side).squares) {
      if (b.roleAt(s) == Role.king || b.attacksTo(s, side.opposite).isEmpty) continue;
      if (PositionFeatureExtractor.staticExchange(b, s, side.opposite) > 0) {
        point(s.name, MapLayer.weak, 'проверьте удар по материалу');
      }
    }
  }
  for (final entry in pos.legalMoves.entries) {
    if (b.roleAt(entry.key) != Role.pawn) continue;
    for (final to in entry.value.squares) {
      if ((to.rank == 0 || to.rank == 7) || entry.key.file != to.file) continue;
      final targets = pawnAttacks(pos.turn, to) & b.piecesOf(pos.turn.opposite, Role.pawn);
      if (targets.isEmpty) continue;
      marks.add((layer: MapLayer.breaks, from: entry.key, to: to,
          note: '${entry.key.name}–${to.name} · контакт с ${targets.squares.map((s) => s.name).join(', ')}'));
    }
  }
  for (var i = ply; i < math.min(ply + 6, line.uci.length); i++) {
    final m = Move.parse(line.uci[i])! as NormalMove;
    marks.add((layer: i.isEven ? MapLayer.route : MapLayer.reply,
        from: m.from, to: m.to, note: _label(line, i)));
  }
  return marks;
}
