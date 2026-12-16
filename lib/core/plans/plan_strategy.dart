part of 'plan_comparer.dart';

/// Style is relative to the continuations of one plan. The risk of entering
/// the plan itself remains separate, including in forced or losing positions.
class PlanRoute {
  const PlanRoute(this.style, this.goal, this.steps, this.watch, this.line, this.arrows,
      {this.pivot, this.cost, this.reply, this.evidence});
  final PlanRisk style;
  final BranchEvidence? evidence;
  bool get matchesStyle => !conditional && evidence?.risk == style;
  String get status {
    if (conditional) return 'Общая линия · отдельный вариант не найден';
    final risk = evidence?.risk;
    if (risk == null) return 'Недостаточно данных для оценки риска';
    return matchesStyle ? 'Отдельный вариант · ${risk.label}' :
        'Ближайший вариант · ${risk.label}';
  }
  final String goal, steps, watch;
  final ValidatedLine line;
  final List<String> arrows;
  final String? reply;

  /// Number of common half-moves. Null means conditional coaching only.
  final int? pivot;
  final int? cost;
  List<String> get keyMoves => [
    for (var i = 0; i < line.san.length; i += 2) _label(line, i),
  ];
  bool get conditional => pivot == null;
  String? get branchMove => pivot == null ? null : _label(line, pivot!);
  Map<String, Object?> toJson() => {
    'style': style.name,
    if (evidence case final e?) 'evidence': e.toJson(),
    'goal': goal,
    'steps': steps,
    'watch': watch,
    if (reply != null) 'reply': reply,
    if (conditional) 'conditional': true,
    if (!conditional) 'line': line.formatted(),
    if (cost != null) 'loss_at_branch_cp': cost,
  };
}

String _label(ValidatedLine line, int ply) =>
    '${SanFormatter.moveLabel(line.startFen, ply)} ${line.san[ply]}';

String _diagnose(String fen) {
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final b = pos.board, side = pos.turn, other = side.opposite;
  final me = side == Side.white ? 'белых' : 'чёрных';
  final balance = PositionFeatureExtractor.sideMaterial(b, side) - PositionFeatureExtractor.sideMaterial(b, other);
  final king = b.kingOf(side)!;
  final structure = PawnStructureClassifier.classify(b);
  final facts = <String>[];
  if (pos.isCheck) facts.add('Король на ${king.name} под шахом. Сначала устраните шах.');
  final targets = b.bySide(side).squares.where((s) => b.roleAt(s) != Role.king &&
      PositionFeatureExtractor.staticExchange(b, s, other) >= 3).toList();
  if (targets.isNotEmpty && !pos.isCheck) {
    facts.add('Проверьте угрозу взятия на ${targets.first.name} перед началом манёвра.');
  }
  final runners = b.piecesOf(other, Role.pawn).squares.where((s) =>
      (side == Side.white ? s.rank <= 3 : s.rank >= 4) && BoardIdeas.passed(b, other, s));
  if (runners.isNotEmpty) facts.add('У соперника проходная на ${runners.first.name}. Проверьте её продвижение.');
  if (balance != 0) {
    facts.add('По материалу у $me ${balance > 0 ? '+' : ''}$balance. ${balance > 0 ? 'Проверьте, выгодно ли менять фигуры.' : 'Ищите активную контригру до разменов.'}');
  }
  if (structure != null) {
    facts.add('${structure.name}. Типичная идея для $me — ${structure.planFor(side)}.');
  } else if (facts.length < 2) {
    final back = side == Side.white ? 0 : 7;
    final home = (b.bySide(side) & (b.knights | b.bishops)).squares.where((s) => s.rank == back);
    final files = 'abcdefgh'.split('').where((f) => !b.pawns.squares.any((p) => p.file.name == f));
    if (b.queens.isEmpty && b.occupied.size - b.pawns.size <= 6) {
      facts.add('Ферзей нет, фигур мало. Сравните пути королей к пешкам с ${king.name} и ${b.kingOf(other)!.name}.');
    } else if (home.length >= 2) {
      facts.add('На исходной горизонтали стоят лёгкие фигуры ${home.map((x) => x.name).join(', ')}. Ищите развитие с темпом.');
    } else if (files.isNotEmpty && b.piecesOf(side, Role.rook).isNotEmpty) {
      facts.add('На вертикали ${files.first} нет пешек. Проверьте, где ладья может проникнуть в лагерь соперника.');
    } else {
      final center = b.pawns.squares.where((p) => const {'d4', 'e4', 'd5', 'e5'}.contains(p.name));
      facts.add(center.isEmpty ? 'В центре нет пешек на d4, e4, d5 и e5. Проверьте контроль этих полей фигурами.'
          : 'Пешки в центре на ${center.map((p) => p.name).join(', ')}. Перед игрой на фланге проверьте подрыв центра.');
    }
  }
  return facts.take(3).join(' ');
}

String _action(_Move m) {
  final sq = m.to.name;
  if (m.castles) return 'Уведите короля из центра и подготовьте включение ладьи.';
  if (m.label.endsWith('#')) return 'Завершите атаку матом на $sq.';
  if (m.label.endsWith('+')) return 'Дайте шах с $sq и проверьте все способы защиты.';
  if (m.capture) return 'Возьмите на $sq и пересчитайте материал после возможного ответного взятия.';
  if (m.contact) return 'Создайте пешечное напряжение на $sq. Сравните размен и сохранение напряжения.';
  if (m.blocked) return 'Зафиксируйте пешечную цепь ходом на $sq и ищите обход по флангу.';
  if (m.developing) return 'Введите в игру фигуру с ${m.from.name} через $sq и подготовьте борьбу за центр.';
  return switch (m.role) {
    Role.rook => 'Поставьте ладью на $sq и ищите вторжение по вертикали ${m.to.file.name}.',
    Role.bishop => 'Переведите слона на $sq и проверьте, какие цели доступны по диагонали.',
    Role.knight => 'Переведите коня на $sq. Проверьте, можно ли прогнать его пешкой.',
    Role.pawn => 'Продвиньте пешку на $sq и прикройте ослабленные поля рядом с ${m.from.name}.',
    Role.king => 'Переведите короля на $sq и проверьте путь к ближайшей пешке.',
    Role.queen => 'Перестройте ферзя через $sq. Убедитесь, что соперник не выиграет темп нападением на него.',
  };
}

/// Keep the identity of the plan: first execute the manoeuvre, break,
/// exchange or other defining event, then branch on our next turn.
int _pivot(Plan p) {
  final moves = PlanComparer._moverMoves(p.line.startFen, p.line);
  final event = p.profile.tactics.markers.where((m) =>
      m.byWhite == p.profile.moverWhite && m.type == p.kind).firstOrNull;
  if (event?.ply != null) {
    final combination = const {'zwischenzug', 'clearance', 'deflection', 'remove_guard'}.contains(p.kind);
    return event!.ply! + (combination ? 4 : 2);
  }
  if (p.kind == 'queen_trade') {
    for (final (i, fen) in p.line.fens.indexed) {
      if (Setup.parseFen(fen).board.queens.isEmpty) return 2 * (i ~/ 2 + 1);
    }
  }
  if (p.kind == 'minority') {
    final pushes = moves.where((m) => m.role == Role.pawn && m.to.file < 3);
    return (pushes.take(2).lastOrNull?.ply ?? 0) + 2;
  }
  if (p.keySquares.isNotEmpty && const {'manoeuvre', 'break', 'outpost', 'closing', 'file'}.contains(p.kind)) {
    final target = moves.where((m) => m.to == p.keySquares.first.square).firstOrNull;
    if (target != null) return target.ply + 2;
  }
  if (p.kind == 'material' || p.kind == 'sacrifice') {
    final start = p.profile.material.balanceStart;
    final sign = p.profile.moverWhite ? 1 : -1;
    for (final (i, fen) in p.line.fens.indexed) {
      final diff = sign * (PositionFeatureExtractor.materialBalance(Setup.parseFen(fen).board) - start);
      if (p.kind == 'material' ? diff >= 2 && i.isEven : diff < 0 && i.isOdd) return 2 * (i ~/ 2 + 1);
    }
  }
  if (p.kind == 'exchanges') return moves.where((m) => m.capturedPiece).take(2).last.ply + 2;
  if (p.kind == 'development') {
    final active = moves.take(4).where((m) => m.developing || m.castles);
    return active.last.ply + 2;
  }
  if (p.kind == 'king_walk') {
    final kings = moves.where((m) => m.role == Role.king && !m.castles);
    return (kings.take(2).lastOrNull?.ply ?? 0) + 2;
  }
  if (p.kind == 'king_attack') return 4;
  return 2;
}

/// An absolute, explainable estimate for a continuation, independent of
/// how many other candidates happened to be returned by MultiPV.
class BranchEvidence {
  const BranchEvidence({required this.loss, required this.checks,
    required this.materialDip, required this.shield, required this.exchanges,
    required this.depth, required this.hasReply, required this.mate});
  final int loss, checks, depth;
  final bool materialDip, shield, exchanges, hasReply, mate;

  PlanRisk? get risk {
    if (!hasReply || mate) return null;
    if (loss > 55 || (materialDip && (checks > 0 || shield)) ||
        (checks >= 2 && shield)) return PlanRisk.high;
    if (loss > 20 || checks > 0 || shield || materialDip || exchanges) return PlanRisk.medium;
    return PlanRisk.low;
  }

  String get summary => [
    if (!mate) loss == 0 ? 'Лучший по оценке в развилке' : 'Потеря в развилке · ${pawnsText(loss)}',
    if (checks > 0) 'шахов соперника · $checks',
    if (materialDip) 'возможна временная потеря материала',
    if (shield) 'меняется прикрытие короля',
    if (exchanges) 'серия взятий',
    if (mate) 'матовая оценка',
    if (!hasReply && !mate) 'ответ не рассчитан',
    'глубина $depth',
  ].join(' · ');

  Map<String,Object?> toJson() => {
    'estimated_risk':risk?.name, 'checks':checks, 'material_dip':materialDip,
    'king_shield_change':shield, 'exchanges':exchanges, 'depth':depth,
    'has_reply':hasReply, 'mate':mate,
  };
}

typedef _Candidate = ({ValidatedLine line, int? cost, int risk, BranchEvidence evidence});

Future<List<PlanRoute>> _branch(Plan p, EngineAnalyse analyse, EngineConfig cfg, CancelToken? cancel,
    {bool diversify=false,int? deadline}) async {
  var root = p.line;
  if (p.kind == 'mate') return _routesFor(p, const [], 0);
  var at = _pivot(p);
  var probes = 0, bestAt = 0;
  var widest = <_Candidate>[];
  int coverage(List<_Candidate> lines)=>lines.map((l)=>l.evidence.risk).whereType<PlanRisk>().toSet().length;
  final visited = <String>{};
  while (at <= root.fens.length && probes < 3 && (deadline==null || at<deadline*2)) {
    final fen = root.fens[at - 1];
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    if (pos.isGameOver || (cancel?.isCancelled ?? false) ||
        !visited.add(fen.split(' ').take(4).join(' '))) break;
    if (pos.legalMoves.values.fold<int>(0, (n, set) => n + set.size) < 2 && at + 2 <= root.fens.length) {
      at += 2;
      continue;
    }
    try {
      probes++;
      final r = await analyse(fen, cfg.copyWith(multiPv: diversify?10:6, depth: math.min(cfg.depth ?? 12, 12)), cancel: cancel);
      if (r.cancelled || r.fen != fen || (cancel?.isCancelled ?? false)) break;
      final seen = <String>{};
      final tails = <ValidatedLine>[];
      for (final engine in r.lines) {
        final tail = LineValidator.validate(startFen: fen, line: engine, maxPlies: 6);
        if (!tail.isEmpty && !tail.truncated && seen.add(tail.uci.first)) tails.add(tail);
      }
      if (tails.isEmpty) break;
      final prefix = ValidatedLine(lineId: root.lineId, startFen: root.startFen,
          uci: root.uci.take(at).toList(), san: root.san.take(at).toList(),
          fens: root.fens.take(at).toList(), score: root.score, depth: root.depth, truncated: false);
      int pov(ValidatedLine t) => t.score.pov(white: p.profile.moverWhite).sortValue;
      tails.sort((a, b) => pov(b).compareTo(pov(a)));
      final options = <_Candidate>[];
      for (final tail in tails) {
        final mate = tail.score.isMate || tails.first.score.isMate;
        final loss = pov(tails.first) - pov(tail);
        // Never manufacture a high-risk plan out of a lost queen or a forced mate.
        if (loss > 85 || (mate && loss != 0) || (pov(tails.first) >= 0 && pov(tail) < -50)) continue;
        var shield = false;
        var risk = mate ? 0 : loss;
        final first = PlanComparer._moverMoves(fen, tail).first;
        final king = pos.board.kingOf(pos.turn)!;
        final checks = tail.san.indexed.where((e) => e.$1.isOdd && e.$2.endsWith('+')).length;
        if (checks > 0) {
          risk += checks * 22;
        }
        final start = PositionFeatureExtractor.materialBalance(pos.board);
        final sign = p.profile.moverWhite ? 1 : -1;
        final deficit = tail.fens.indexed.where((e) => e.$1.isOdd).any((e) =>
            sign * (PositionFeatureExtractor.materialBalance(Setup.parseFen(e.$2).board) - start) < 0);
        if (deficit) {
          risk += 35;
        }
        if (first.role == Role.pawn && (first.from.file - king.file).abs() <= 1 &&
            (first.from.rank - king.rank).abs() == 1 && pos.board.queens.isNotEmpty) {
          risk += 18;
          shield = true;
        }
        if (first.contact) {
          risk += 10;
        }
        if (first.castles) risk -= 10;
        final exchanges = tail.san.where((s) => s.contains('x')).length >= 3;
        if (exchanges) risk += 8;
        final evidence = BranchEvidence(loss:loss, checks:checks, materialDip:deficit,
            shield:shield, exchanges:exchanges, depth:tail.depth,
            hasReply:tail.san.length >= 2, mate:mate);
        options.add((line: prefix.extendedBy(tail), cost: mate ? null : loss, risk:risk, evidence:evidence));
      }
      if (diversify ? coverage(options)>coverage(widest) ||
          coverage(options)==coverage(widest) && options.length>widest.length : options.length>widest.length) {
        widest = options;
        bestAt = at;
      }
      if (options.isEmpty || tails.first.score.isMate || coverage(options)==3) break;
      if (options.length>=3) {
        // Many quiet moves are not three distinct styles. Also inspect the
        // next decision in this same principal variation, within its horizon.
        if(!diversify || at+2>=root.uci.length) break;
        at+=2;
        continue;
      }
      // A recapture or a defence can be the only sound move. Advance both
      // sides along the best verified line, keeping the earlier fallback.
      root = options.first.line;
      at += 2;
    } on EngineException {
      // The validated root line and its conditional plans remain available.
      break;
    }
  }
  return _routesFor(p, widest, bestAt);
}

String? _replyIdea(ValidatedLine line, int ply) {
  final before = Chess.fromSetup(Setup.parseFen(ply == 0 ? line.startFen : line.fens[ply - 1]));
  final after = Chess.fromSetup(Setup.parseFen(line.fens[ply]));
  final move = Move.parse(line.uci[ply])! as NormalMove;
  if (after.isCheckmate) return 'Это мат.';
  if (after.isCheck) return 'Прежде чем продолжать, нужно выйти из шаха.';
  final targets = <Square>[];
  for (final s in after.board.bySide(after.turn).squares) {
    if (after.board.roleAt(s) == Role.king || after.board.roleAt(s) == Role.pawn) continue;
    if (after.board.attacksTo(s, before.turn).has(move.to) &&
        !before.board.attacksTo(s, before.turn).has(move.from)) targets.add(s);
  }
  if (targets.isNotEmpty) return 'Под ударом ${targets.map((s) => s.name).join(' и ')}.';
  final ideas = BoardIdeas.after(before, move, after);
  if (ideas.isNotEmpty) return 'Замысел соперника — ${BoardIdeas.labels[ideas.keys.first]}.';
  if (line.san[ply].contains('x')) return 'Соперник забирает на ${move.to.name}.';
  return null;
}

/// A decision and a fallback for each family of plans, independent of how
/// many satisfactory branches the engine found in the current position.
(String, String) _advice(Plan p, PlanRisk style, _Move move) {
  final target = p.keySquares.firstOrNull?.square.name ?? move.to.name;
  final point = move.castles ? 'после рокировки' : 'после хода на ${move.to.name}';
  final choices = switch (move.label.endsWith('#') ? 'mate' : p.kind) {
    'mate' => const [
      ('Ограничить отходы', 'Проверьте все поля отхода короля перед завершающим ударом.'),
      ('Исключить защиту', 'Проверьте, может ли соперник закрыться от шаха или взять атакующую фигуру.'),
      ('Форсировать мат', 'Доведите атаку до мата без лишних подготовительных ходов.'),
    ],
    'minority' || 'break' || 'closing' || 'passer_push' || 'connected_passers' ||
    'protected_passer' || 'outside_passer' => [
      ('Удержать пешечную цепь', 'Проверьте, кто защитит пешку на $target после размена. При нехватке защиты отложите следующий толчок.'),
      ('Подключить фигуры', 'Поставьте тяжёлую фигуру за продвинутыми пешками, если соперник не успевает подорвать цепь в центре.'),
      ('Создать вторую слабость', 'При блокаде на $target ищите подрыв на соседней вертикали. Рассчитайте встречное продвижение соперника.'),
    ],
    'file' || 'seventh' || 'pigs' || 'open_rook' || 'doubled_rooks' || 'rook_lift' => [
      ('Закрепиться на линии', 'Не оставляйте ладью без поддержки. При встречном вторжении предложите размен одной пары ладей.'),
      ('Усилить давление', 'Подключите ещё одну фигуру к борьбе за линию. Если соперник закрыл её, перенесите давление на слабую пешку.'),
      ('Ворваться в тыл', 'Ищите вторжение с нападением на две цели. До входа проверьте ответный шах по первой горизонтали своего лагеря.'),
    ],
    'battery' => [
      ('Удержать диагональ','Проверьте, может ли соперник перекрыть линию между фигурами.'),
      ('Подключить фигуры','Сравните число атакующих и защитников на общей диагонали.'),
      ('Усилить угрозу','Проверьте, не теряет ли батарея связь после встречного шаха.'),
    ],
    'sacrifice' || 'king_attack' => [
      ('Сохранить компенсацию', 'Прежде чем вскрывать следующую линию, исключите шахи своему королю. Если атака затухает, проверьте возможность вернуть материал.'),
      ('Подвести резервы', 'Сравните число атакующих фигур и защитников у короля. Усильте давление, если соперник не успевает разменять ферзей.'),
      ('Вскрыть укрытие', 'Ищите шах или взятие с темпом. В случае жертвы заранее рассчитайте выход короля из-под атаки.'),
    ],
    'material' || 'exchanges' || 'queen_trade' || 'king_walk' || 'opposition' || 'cutoff' ||
    'behind_passer' || 'blockade' => [
      ('Ограничить контригру', 'Остановите самую опасную пешку соперника. Перед разменом сравните расстояния королей до пешек.'),
      ('Улучшить активность', 'Подключите короля, если нет опасных шахов. При вторжении соперника вернитесь к защите пешек.'),
      ('Открыть второй фронт', 'Создайте угрозу на противоположном фланге, если успеваете вернуться к пешкам. Проверьте гонку до превращения.'),
    ],
    _ => [
      ('Укрепить позицию', 'Проверьте защиту фигур $point. При встречной угрозе рассмотрите размен самой активной фигуры соперника.'),
      ('Улучшить координацию', 'Подключите ещё одну фигуру к борьбе за $target. При пешечном ударе по этому полю подготовьте отступление.'),
      ('Захватить инициативу', 'Ищите нападение с темпом $point. Если соперник успевает дать шах или забрать материал, остановите наступление.'),
    ],
  };
  return choices[style.index];
}

List<PlanRoute> _routesFor(Plan p, List<_Candidate> options, int at) {
  // Select three distinct lines including the strongest. The middle of
  // five equally risky lines should not displace Stockfish's top choice.
  final best = options.firstOrNull;
  options = [...options]..sort((a, b) {
    final group = (a.evidence.risk?.index ?? 1).compareTo(b.evidence.risk?.index ?? 1);
    if (group != 0) return group;
    final order = a.risk.compareTo(b.risk);
    return order != 0 ? order : a.line.uci[at].compareTo(b.line.uci[at]);
  });
  final selected = <PlanRisk, _Candidate>{};
  // Match measured risks first. A spare quiet move must never occupy
  // the medium slot while an actual medium line is still available.
  for(final option in [if(best!=null) best,...options]) {
    final style=option.evidence.risk;
    if(style!=null) selected.putIfAbsent(style,()=>option);
  }
  for(final style in PlanRisk.values) {
    if(selected.containsKey(style)) continue;
    final remaining=options.where((o)=>!selected.containsValue(o)).toList();
    if(remaining.isEmpty) break;
    int distance(_Candidate o)=>((o.evidence.risk?.index??1)-style.index).abs();
    remaining.sort((a,b){
      final d=distance(a).compareTo(distance(b));
      if(d!=0) return d;
      return style==PlanRisk.high?b.risk.compareTo(a.risk):a.risk.compareTo(b.risk);
    });
    selected[style]=remaining.first;
  }
  final tied = options.length > 1 && options.first.evidence.risk != null && options.every((o) => o.evidence.risk == options.first.evidence.risk);
  final result = <PlanRoute>[];
  for (final style in PlanRisk.values) {
    final candidate = selected[style];
    final line = candidate?.line ?? p.line;
    final moves = PlanComparer._moverMoves(line.startFen, line);
    final conditional = candidate == null;
    final start = conditional ? 0 : at;
    final move = moves.firstWhere((m) => m.ply == start);
    final next = moves.where((m) => m.ply == start + 2).firstOrNull;
    final reply = line.san.length > start + 1 ? _label(line, start + 1) : null;
    final mate = p.kind == 'mate' || move.label.endsWith('#');
    final (goal, task) = _advice(p, style, move);
    final board = Chess.fromSetup(Setup.parseFen(start == 0 ? line.startFen : line.fens[start - 1]));
    final event = BoardIdeas.after(board, Move.parse(line.uci[start])! as NormalMove,
        Chess.fromSetup(Setup.parseFen(line.fens[start]))).values.firstOrNull;
    final response = reply == null ? null : _replyIdea(line, start + 1);
    final steps = [
      '${move.label} — ${event ?? _action(move)}',
      if (reply != null) 'Возможный ответ — $reply.${response == null ? '' : ' $response'}',
      if (next != null) 'Тогда ${next.label}. ${_action(next)}',
    ].join(' ');
    final reason = [
      if (conditional) mate
          ? 'Матовая линия общая для всех уровней.'
          : 'Отдельная линия не подтверждена. Показан основной вариант.',
      if (tied && !conditional) 'По расчёту риск вариантов одинаков.',
      if (candidate != null) candidate.evidence.summary,
      task,
    ].join(' ');
    final purpose=conditional?goal:(event??_action(move)).split('. ').first;
    result.add(PlanRoute(style, purpose, steps, reason, line,
        conditional ? p.arrows : [for (final m in moves.where((m) => !m.castles)) line.uci[m.ply]],
        pivot: conditional ? null : at, cost: candidate?.cost, reply: reply, evidence:candidate?.evidence));
  }
  return result;
}
