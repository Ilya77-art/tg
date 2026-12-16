import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../engine/stockfish_service.dart' show EngineException;
import '../features/board_ideas.dart';
import '../features/pawn_structures.dart';
import '../features/feature_tags.dart';
import '../features/position_delta.dart';
import '../features/position_feature_extractor.dart';
import '../features/position_features.dart';
import '../human/practical.dart';
import '../neural/maia.dart' show HumanMoves;
import '../search/targeted_search.dart' show EngineAnalyse;
import '../search/why_not.dart' show pawnsText;

part 'plan_strategy.dart';
part 'horizon.dart';

/// How much can go wrong on the way.
enum PlanRisk {
  low,
  medium,
  high;

  // Match whole words. Dart's \b is ASCII-only, so "построить" used to
  // match "остр", and "три хода" used to suppress an explicit preference.
  static RegExp _words(String s) => RegExp('(?<![а-яa-z0-9])(?:$s)(?![а-яa-z0-9])');
  static final _all = _words(r'(?:все|три|3)(?: три| 3)? (?:уровн[а-я]*|степен[а-я]*|риск[аи]?|стил[яи])|all risks');
  static final _avoid = _words(r'без (?:лишнего |особого )?риска|не (?:хочу |будем |надо |стоит |нужно )?рисковать|не рискуя|рисковать не хочу|не рискуй|не (?:хочу |надо )?(?:агрессивн|остр|рискованн)[а-я]*|никакого риска|no risk|without risk');
  static final _low = _words(r'(?:надежн|безопасн|осторожн|спокойн|аккуратн)[а-я]*|(?:низк|минимальн|меньш)[а-я]* (?:(?:уров[а-я]*|степен[а-я]*) )?риск[а-я]*|low risk|safe|solid');
  static final _medium = _words(r'(?:умеренн|сбалансир)[а-я]*|средн[а-я]* риск[а-я]*|средн[а-я]* (?:уров[а-я]*|степен[а-я]*) риска|balanced|medium risk');
  static final _high = _words(r'(?:высок|максимальн|больш)[а-я]* риск[а-я]*|(?:высок|максимальн)[а-я]* (?:уров[а-я]*|степен[а-я]*) риска|(?:агрессивн|рискован|смел)[а-я]*|остр(?:ый|о|ая|ой|ую|ое|ее|ые|ых|ым|ыми|ого|ому|ом)|(?:готов|хочу|можно) риск(?:овать|нуть)|high risk|aggressive');

  static PlanRisk? requested(String query) {
    final q = query.toLowerCase().replaceAll('ё', 'е').replaceAll(RegExp(r'\s+'), ' ');
    if (_all.hasMatch(q)) return null;
    final preferences = <PlanRisk>{
      if (_avoid.hasMatch(q) || _low.hasMatch(q)) low,
      if (_medium.hasMatch(q)) medium,
      if (_high.hasMatch(q.replaceAll(_avoid,' '))) high,
    };
    return preferences.length == 1 ? preferences.single : null;
  }

  String get label => switch (this) {
    low => 'риск низкий',
    medium => 'риск средний',
    high => 'риск высокий',
  };
}

/// One middlegame plan: a first move of the engine, its line of 8–12
/// plies, and what that line is about, named from the line itself.
class Plan {
  const Plan({
    required this.letter,
    required this.kind,
    required this.title,
    required this.idea,
    required this.line,
    required this.profile,
    required this.keyMoves,
    required this.arrows,
    required this.keySquares,
    required this.lossCp,
    required this.risk,
    this.counterplay,
    this.also = const [],
    this.practical,
    this.continuations = const [],
  });

  /// «А», «Б», «В», «Г».
  final String letter;

  /// `mate`, `material`, `sacrifice`, `king_attack`, `minority`,
  /// `queen_trade`, `break`, `outpost`, `manoeuvre`, `file`, `prophylaxis`,
  /// `king_walk`, `development`, `flank`.
  final String kind;

  /// «Подрыв в центре: 15. d5».
  final String title;

  /// Two or three sentences: the moves, what they change, the answer.
  final String idea;
  final ValidatedLine line;
  final LineProfile profile;

  /// The side's own moves of the plan: «12. d4», «14. Re1».
  final List<String> keyMoves;

  /// The side's moves to draw (UCI), the route of the plan.
  final List<String> arrows;
  final List<KeySquare> keySquares;

  /// Against the best plan, for the side to move.
  final int lossCp;
  final PlanRisk risk;

  /// «Ответ чёрных: 12... Nf6, 13... O-O.»
  final String? counterplay;

  /// Other first moves that lead to the same plan.
  final List<String> also;

  /// What the plan's first move scores against people of the chosen
  /// rating, and how deep their right reply hides.
  final Practical? practical;

  final List<PlanRoute> continuations;
  List<PlanRoute> get routes => continuations.isEmpty ? _routesFor(this, const [], 0) : continuations;

  Plan withPractical(Practical? p, {List<PlanRoute>? routes}) => Plan(
    continuations: routes ?? continuations,
    letter: letter,
    kind: kind,
    title: title,
    idea: idea,
    line: line,
    profile: profile,
    keyMoves: keyMoves,
    arrows: arrows,
    keySquares: keySquares,
    lossCp: lossCp,
    risk: risk,
    counterplay: counterplay,
    also: also,
    practical: p,
  );

  String get firstMove => keyMoves.isEmpty ? '' : keyMoves.first;

  Map<String, Object?> toJson() => {
    'plan': letter,
    'kind': kind,
    'title': title,
    'idea': idea,
    'moves': SanFormatter.format(line.startFen, line.san),
    'key_moves': keyMoves,
    'eval': line.score.format(),
    'loss_cp': lossCp,
    'risk': risk.name,
    'routes': [for (final r in routes) r.toJson()],
    if (counterplay != null) 'counterplay': counterplay,
    if (also.isNotEmpty) 'also': also,
    if (practical != null) 'vs_humans': practical!.toJson(),
  };
}

class PlanComparison {
  const PlanComparison({required this.fen, required this.plans, this.sharpness, this.preference});

  final PlanRisk? preference;

  final String fen;

  /// Best first.
  final List<Plan> plans;

  /// How many good moves the position has.
  final Sharpness? sharpness;

  bool get white => fen.split(' ')[1] == 'w';

  static String describePosition(String fen) => _diagnose(fen);
  String get diagnosis => describePosition(fen);

  /// Honour a style request only among close, non-forced choices.
  Plan get recommended {
    final wanted = preference;
    if (wanted == null || sharpness?.onlyMove == true || plans.first.line.score.isMate) return plans.first;
    final options = plans.where((p) => p.lossCp <= 35 && !p.line.score.isMate &&
        p.risk == wanted && p.routes[wanted.index].matchesStyle && (p.routes[wanted.index].cost ?? 0) <= 35);
    return options.firstOrNull ?? plans.first;
  }

  String get recommendation {
    if (plans.isEmpty) return '';
    final best = recommended;
    if (best != plans.first) {
      final cost = best.lossCp > 0 ? ' Разница с планом А — ${pawnsText(best.lossCp)}.' : '';
      return 'Под ваш стиль подходит план ${best.letter} · ${best.title}. На входе ${best.risk.label}.$cost';
    }
    final why = sharpness?.onlyMove == true
        ? 'Другие первые ходы заметно слабее. Начните с точного хода ${best.firstMove}.'
        : best.risk == PlanRisk.high
        ? 'Даже сильнейший вариант требует точной игры. Проверьте ответ соперника до начала плана.'
        : 'Этот план получил лучшую оценку Stockfish.';
    return 'План ${best.letter} · ${best.title}. $why';
  }

  /// The plan that scores most against people, when it is not the engine's
  /// first (by two points of score or more).
  Plan? get practicalBest {
    final scored = [
      for (final p in plans)
        if (p.practical != null) p,
    ];
    if (scored.length < 2 || plans.first.practical == null) return null;
    final top = scored.reduce((a, b) => b.practical!.expected > a.practical!.expected ? b : a);
    if (identical(top, plans.first)) return null;
    return top.practical!.expected - plans.first.practical!.expected >= 0.02 ? top : null;
  }

  /// «Против людей ~1500 больше очков приносит план Б: 71 % против 63 % у плана А.»
  String? get practicalNote {
    final b = practicalBest;
    if (b == null) return null;
    final a = plans.first;
    return 'Против людей ~${b.practical!.rating} больше очков приносит план ${b.letter}: '
        '${Practical.percent(b.practical!.expected)} против ${Practical.percent(a.practical!.expected)} у плана ${a.letter}.';
  }

  Map<String, Object?> toJson() => {
    'position': diagnosis,
    'recommendation': recommendation,
    'side_to_move': white ? 'white' : 'black',
    'plans': [for (final p in plans) p.toJson()],
    if (sharpness != null) 'sharpness': sharpness!.toJson(),
    if (practicalNote != null) 'vs_humans_note': practicalNote,
  };
}

/// Compares the plans of a middlegame position: Stockfish gives the 3–4
/// best first moves (MultiPV), each line is carried to 8–12 plies, the
/// extractor reads every line and the plan is named from what the line
/// does — a pawn break, a manoeuvre, an outpost, an attack on the king, a
/// queen trade… Plans with the same idea are merged, so А, Б and В differ.
class PlanComparer {
  PlanComparer({
    required this.analyse,
    required this.config,
    this.extractor = const PositionFeatureExtractor(),
    this.candidates = 4,
    this.minPlies = 8,
    this.maxPlies = 12,
    this.human,
  });

  final EngineAnalyse analyse;
  final EngineConfig config;
  final PositionFeatureExtractor extractor;
  final int candidates;
  final int minPlies;
  final int maxPlies;

  /// People's moves (Maia) after the given history of positions: with it,
  /// each plan is scored against human replies too.
  final Future<HumanMoves?> Function(List<String> fens)? human;

  static const letters = ['А', 'Б', 'В', 'Г'];

  Future<PlanComparison> compare(
    String fen, {
    List<EngineLine>? lines,
    List<String>? history,
    CancelToken? cancel,
    void Function(double fraction, String stage)? onProgress,
    PlanRisk? preference,
  }) async {
    final cfg = config.copyWith(multiPv: candidates, searchMoves: const [], depth: math.min(config.depth ?? 20, 20));
    var engine = [...?lines]..sort((a, b) => a.multipv.compareTo(b.multipv));
    if (engine.length < math.min(3, candidates)) {
      onProgress?.call(0.05, 'Stockfish ищет ${_candidatesWord(candidates)}');
      final r = await analyse(fen, cfg, cancel: cancel);
      engine = [...r.lines]..sort((a, b) => a.multipv.compareTo(b.multipv));
    }
    if (engine.isEmpty) throw StateError('Движок не дал ходов');
    engine = engine.take(candidates).toList();

    // Carry short lines on to at least minPlies.
    final full = <EngineLine>[];
    for (var i = 0; i < engine.length; i++) {
      if (cancel?.isCancelled ?? false) break;
      var l = engine[i];
      if (l.pvUci.length < minPlies) {
        onProgress?.call(0.35 + 0.4 * i / engine.length, 'Продлеваю ветку ${letters[math.min(i, 3)]}');
        l = await _extend(fen, l, cfg, cancel);
      }
      full.add(l);
    }
    onProgress?.call(0.75, 'Читаю признаки веток');
    final validated = [for (final l in full) LineValidator.validate(startFen: fen, line: l, maxPlies: maxPlies)];
    validated.removeWhere((l) => l.isEmpty);
    if (validated.isEmpty) throw StateError('Нет легальных продолжений');
    final profiles = extractor.extractAll(validated);
    onProgress?.call(0.78, 'Называю планы');
    var named = plans(fen, validated, profiles);
    for (final (i, p) in named.indexed) {
      if (cancel?.isCancelled ?? false) break;
      onProgress?.call(0.79 + 0.12 * i / named.length, 'Считаю три уровня риска · план ${p.letter}');
      final routes = await _branch(p, analyse, cfg, cancel);
      named[i] = p.withPractical(p.practical, routes: routes);
    }
    if (human != null) named = await _vsHumans(fen, named, history, cfg, cancel, onProgress);
    return PlanComparison(
      fen: fen,
      plans: named,
      preference: preference,
      sharpness: Sharpness.fromLines(fen, engine, san: (u) => _san(fen, u)),
    );
  }

  /// Compare continuations after an independently verified root choice.
  Future<Plan> withBranches(Plan p, CancelToken token,{int? deadline}) async {
    final routes = await _branch(p, analyse, config, token, diversify:true, deadline:deadline);
    return p.withPractical(p.practical, routes: routes);
  }

  /// Scores each plan's first move against the replies of people (one
  /// restricted search per plan).
  Future<List<Plan>> _vsHumans(
    String fen,
    List<Plan> named,
    List<String>? history,
    EngineConfig cfg,
    CancelToken? cancel,
    void Function(double fraction, String stage)? onProgress,
  ) async {
    final past = [...?history];
    if (past.isEmpty || past.last != fen) past.add(fen);
    final scorer = PracticalScorer(analyse: analyse);
    final out = <Plan>[];
    for (final (i, p) in named.indexed) {
      if ((cancel?.isCancelled ?? false) || p.line.fens.isEmpty) {
        out.add(p);
        continue;
      }
      onProgress?.call(0.92 + 0.07 * i / named.length, 'Считаю очки против людей: план ${p.letter}');
      final after = p.line.fens.first;
      try {
        final hm = await human!([...past, after]);
        final pr = hm == null
            ? null
            : await scorer.score(
                after,
                hm,
                cfg.copyWith(multiPv: 1, depth: cfg.depth == null ? null : math.max(12, cfg.depth! - 4)),
                bestReply: p.line.uci.length > 1 ? p.line.uci[1] : null,
                cancel: cancel,
              );
        out.add(p.withPractical(pr));
      } on Object {
        // The network or the engine failed: the plan stays as it is.
        out.add(p);
      }
    }
    return out;
  }

  Future<EngineLine> _extend(String fen, EngineLine l, EngineConfig cfg, CancelToken? cancel) async {
    if (l.pvUci.isEmpty) return l;
    Position pos = Chess.fromSetup(Setup.parseFen(fen));
    for (final u in l.pvUci) {
      final m = Move.parse(u);
      if (m == null || !pos.isLegal(m)) return l;
      pos = pos.play(m);
    }
    if (pos.isGameOver) return l;
    final r = await analyse(
      pos.fen,
      cfg.copyWith(multiPv: 1, depth: math.max(12, (cfg.depth ?? 18) - 4)),
      cancel: cancel,
    );
    final more = r.lines.firstOrNull?.pvUci ?? const <String>[];
    return l.copyWith(pvUci: [...l.pvUci, ...more].take(maxPlies).toList());
  }

  /// Names the plan of every line and merges lines with the same idea.
  static List<Plan> plans(String fen, List<ValidatedLine> lines, List<LineProfile> profiles, {int initialLoss = 0}) {
    if (lines.isEmpty) return const [];
    final white = fen.split(' ')[1] == 'w';
    int pov(EngineScore s) => (white ? 1 : -1) * s.sortValue.clamp(-10000, 10000);
    final bestCp = pov(lines.first.score) + initialLoss;
    final out = <_Draft>[];
    final used = <String>{};
    for (var i = 0; i < lines.length; i++) {
      final line = lines[i];
      final profile = profiles.firstWhere((p) => p.lineId == line.lineId, orElse: () => profiles[i]);
      final ideas = _ideas(fen, line, profile);
      // The first idea not taken by a better line. If the line's main idea
      // is taken and what is left says much less, it is the same plan with
      // another first move.
      var pick = ideas.where((d) => !used.contains(d.key)).firstOrNull;
      if (pick != null && used.contains(ideas.first.key) && (pick.score < 30 || pick.score < ideas.first.score - 25)) {
        pick = null;
      }
      if (pick == null) {
        final same = out.where((d) => d.idea.key == ideas.first.key).firstOrNull;
        same?.also.add('${SanFormatter.moveLabel(fen, 0)} ${line.san.first}');
        continue;
      }
      used.add(pick.key);
      out.add(_Draft(line, profile, pick, bestCp - pov(line.score)));
    }
    return [for (var i = 0; i < out.length && i < letters.length; i++) out[i].build(fen, letters[i])];
  }

  /// Every idea the line shows, most telling first.
  static List<_Idea> _ideas(String fen, ValidatedLine line, LineProfile p) {
    final ideas = <_Idea>[];
    final white = fen.split(' ')[1] == 'w';
    final me = white ? 'белых' : 'чёрных';
    final tags = p.tags.toSet();
    final moves = _moverMoves(fen, line);
    final sign = white ? 1 : -1;

    for (final mark in p.tactics.markers) {
      final label = BoardIdeas.labels[mark.type];
      final ply = mark.ply;
      if (const {'edge_push', 'knight_rim', 'check_capture', 'tempo_queen'}.contains(mark.type)) continue;
      if (label == null || mark.byWhite != white || ply == null || ply > 6) continue;
      final move = moves.where((x) => x.ply == ply).firstOrNull;
      if (move == null) continue;
      final specific = const {'pigs', 'remove_guard', 'deflection', 'clearance', 'zwischenzug',
        'cutoff', 'underpromotion', 'connected_passers', 'protected_passer'}.contains(mark.type);
      ideas.add(_Idea(mark.type, mark.type, '${label[0].toUpperCase()}${label.substring(1)} · ${move.label}',
          mark.text, score: (specific ? 73 : 56) - 2 * ply,
          squares: [KeySquare(move.to, 'target', white: white)]));
    }

    // Mate and material.
    final m = line.score.mate;
    if (m != null && (white ? m > 0 : m < 0)) {
      ideas.add(
        _Idea('mate', 'mate', 'Матовая атака', 'Вариант ведёт к мату в ${m.abs()} ${_movesWord(m.abs())}.', score: 100),
      );
    }
    final gain = sign * (p.material.balanceEnd - p.material.balanceStart);
    final sacrificed =
        tags.contains(FeatureTags.pieceSacrifice) ||
        tags.contains(FeatureTags.exchangeSacrifice) ||
        tags.contains(FeatureTags.queenSacrifice) ||
        tags.contains(FeatureTags.pawnSacrifice);
    if (gain >= 2 && !sacrificed) {
      final blow = p.tactics.markers.where((t) => t.byWhite == white && t.type != 'exchange' &&
          (!BoardIdeas.labels.containsKey(t.type) ||
          const {'zwischenzug', 'deflection', 'remove_guard', 'clearance'}.contains(t.type))).firstOrNull;
      ideas.add(
        _Idea(
          'material',
          'material',
          'Выигрыш материала',
          blow != null ? 'Тактика: ${blow.text}; итог — +$gain.' : 'Материал в итоге: +$gain.',
          score: 90,
        ),
      );
    }
    if (sacrificed && !tags.contains(FeatureTags.opponentSacrifice)) {
      final what = tags.contains(FeatureTags.queenSacrifice)
          ? 'ферзя'
          : tags.contains(FeatureTags.pieceSacrifice)
          ? 'фигуры'
          : tags.contains(FeatureTags.exchangeSacrifice)
          ? 'качества'
          : 'пешки';
      final why = tags.contains(FeatureTags.kingAttack) ? 'атаки на короля' : 'инициативы';
      ideas.add(_Idea('sacrifice', 'sacrifice', 'Жертва $what ради $why', null, score: 80));
    }

    // The king.
    final theirKing = white ? p.kingBlack : p.kingWhite;
    if (tags.contains(FeatureTags.kingAttack) ||
        tags.contains(FeatureTags.pawnStorm) ||
        theirKing.exposure >= theirKing.exposureStart + 2) {
      final storm = p.pawns.stormBy == (white ? 'white' : 'black');
      final pawnMoves = [
        for (final x in moves)
          if (x.role == Role.pawn) x.label,
      ];
      ideas.add(
        _Idea(
          'king_attack',
          'king_attack',
          storm && pawnMoves.isNotEmpty ? 'Пешечный штурм: ${pawnMoves.take(2).join(', ')}' : 'Атака на короля',
          theirKing.exposure > theirKing.exposureStart
              ? 'Укрытие короля ${white ? 'чёрных' : 'белых'} слабеет. Подключайте фигуры, пока соперник не успел укрепиться.'
              : 'Подведите фигуры к королю соперника. Перед вскрытием линий проверьте ответные шахи.',
          score: tags.contains(FeatureTags.kingAttack) ? 70 : (storm ? 58 : 52),
        ),
      );
    }

    final strategy = white ? p.strategy.white : p.strategy.black;
    if (strategy.minorityAttack != null) {
      ideas.add(
        _Idea(
          'minority',
          'minority',
          'Атака меньшинства: ${strategy.minorityAttack}',
          'Пешки ферзевого фланга идут на большинство соперника, чтобы оставить ему слабую пешку.',
          score: 65,
        ),
      );
    }
    if (tags.contains(FeatureTags.queensTraded)) {
      final edge = p.evalForMoverCp >= 30 ? ' с перевесом' : '';
      ideas.add(_Idea('queen_trade', 'queen_trade', 'Размен ферзей$edge', 'После размена ферзей проверьте, чей король быстрее подключится к игре.', score: 60));
    }

    // The plan is what the side does in its first moves.
    final early = moves.take(4).toList();

    // Pawn breaks: a pawn move that meets an enemy pawn.
    for (final x in early.where((x) => x.role == Role.pawn && x.contact)) {
      final where = _flankName(x.to);
      ideas.add(
        _Idea(
          'break',
          'break:${x.to.name}',
          'Подрыв $where: ${x.label}',
          'Пешка ${x.from.name}–${x.to.name} вступает в контакт с пешками соперника и вскрывает игру $where.',
          score: 50 + 3 * (4 - early.indexOf(x)),
          squares: [KeySquare(x.to, 'target', white: white)],
        ),
      );
      break;
    }

    // An outpost taken by a piece.
    for (final o in strategy.outposts) {
      final sq = o.substring(o.length - 2);
      final got = early.where((x) => x.to.name == sq && x.role != Role.pawn).lastOrNull;
      if (got == null) continue;
      ideas.add(
        _Idea(
          'outpost',
          'outpost:$sq',
          '${_roleNom[got.role]} на форпост $sq',
          '${_roleNom[got.role]} встаёт на $sq, и пешкой его оттуда не прогнать.',
          score: 54,
          squares: [KeySquare(got.to, 'outpost', white: white)],
        ),
      );
      break;
    }

    // A manoeuvre: one piece moving twice or more without taking.
    for (final r in _routes(moves).where((r) => r.squares.length >= 3)) {
      final path = r.squares.map((s) => s.name).join('–');
      final inEarly = r.plies.where((ply) => early.any((x) => x.ply == ply)).length;
      if (inEarly < 2) continue;
      ideas.add(
        _Idea(
          'manoeuvre',
          'manoeuvre:${r.squares.first.name}',
          'Манёвр ${_roleIns[r.role]} $path',
          '${_roleNom[r.role]} перестраивается: $path, ${_towards(r.squares.last, white)}.',
          score: 38 + 6 * inEarly,
          squares: [KeySquare(r.squares.last, 'route', white: white)],
        ),
      );
    }

    // A centre pawn that advances into a blocked chain: the centre closes.
    for (final x in early.where((x) => x.role == Role.pawn && !x.capture && x.to.file >= 2 && x.to.file <= 5)) {
      if (!x.blocked) continue;
      ideas.add(
        _Idea(
          'closing',
          'closing:${x.to.name}',
          'Закрытие центра: ${x.label}',
          'Пешка ${x.from.name}–${x.to.name} упирается в пешку соперника: центр закрыт, игра идёт на флангах.',
          score: 47,
          squares: [KeySquare(x.to, 'route', white: white)],
        ),
      );
      break;
    }

    // Trades of pieces in the first moves.
    final trades = [
      for (final x in early)
        if (x.capturedPiece) x.label,
    ];
    if (trades.length >= 2) {
      ideas.add(
        _Idea(
          'exchanges',
          'exchanges',
          'Размены: ${trades.take(2).join(', ')}',
          'Белые разменивают фигуры и упрощают позицию.'.replaceFirst('Белые', white ? 'Белые' : 'Чёрные'),
          score: 36,
        ),
      );
    }

    // Rooks to a file that is or becomes open.
    final opened = p.pawns.filesOpened.toSet();
    final openEnd = p.pawns.openFilesEnd.toSet();
    for (final x in early.where((x) => x.role == Role.rook || x.role == Role.queen)) {
      final file = x.to.name[0];
      if (x.from.file == x.to.file || !(opened.contains(file) || openEnd.contains(file))) continue;
      ideas.add(
        _Idea(
          'file',
          'file:$file',
          'Борьба за линию $file',
          '${_roleNom[x.role]} $me занимает ${opened.contains(file) ? 'вскрывшуюся' : 'открытую'} линию $file: ${x.label}.',
          score: 46,
          squares: [KeySquare(x.to, 'target', white: white)],
        ),
      );
      break;
    }

    if (strategy.kingWalk != null && tags.contains(FeatureTags.endgame)) {
      ideas.add(_Idea('king_walk', 'king_walk', 'Активный король: ${strategy.kingWalk}', null, score: 48));
    }
    if (p.strategy.prophylaxis != null) {
      ideas.add(_Idea('prophylaxis', 'prophylaxis', 'Профилактика', '${p.strategy.prophylaxis}.', score: 30));
    }
    final developing = early.where((x) => x.developing).length;
    final castles = early.any((x) => x.castles);
    if (developing >= 3 || (castles && developing >= 1)) {
      ideas.add(
        _Idea('development', 'development', castles ? 'Развитие и рокировка' : 'Развитие фигур', 'Выведите лёгкие фигуры с начальных полей и свяжите ладьи. Прежде чем двигать пешки, проверьте безопасность короля.', score: 34),
      );
    }

    // Where the side plays, as a last resort.
    final count = <String, int>{};
    for (final x in early) {
      count.update(_flank(x.to), (v) => v + 1, ifAbsent: () => 1);
    }
    final flank = count.entries.fold<MapEntry<String, int>?>(null, (a, e) => a == null || e.value > a.value ? e : a);
    if (flank != null) {
      ideas.add(_Idea('flank', 'flank:${flank.key}', 'Игра ${_flankTitle[flank.key]}', _action(early.firstWhere((m) => _flank(m.to) == flank.key)), score: 10));
    }
    ideas.add(
      _Idea('line', 'line:${line.uci.first}', 'План с ${moves.firstOrNull?.label ?? line.san.first}', null, score: 0),
    );
    // Stable: equal scores keep the order above.
    final order = {for (var i = 0; i < ideas.length; i++) ideas[i]: i};
    return ideas..sort((a, b) => b.score != a.score ? b.score - a.score : order[a]! - order[b]!);
  }

  /// The side to move's moves along the line.
  static List<_Move> _moverMoves(String fen, ValidatedLine line) {
    final out = <_Move>[];
    Position pos = Chess.fromSetup(Setup.parseFen(fen));
    for (var i = 0; i < line.uci.length; i++) {
      final m = Move.parse(line.uci[i]);
      if (m == null || !pos.isLegal(m)) break;
      if (i.isEven && m is NormalMove) {
        final role = pos.board.roleAt(m.from)!;
        final captured = pos.board.roleAt(m.to);
        final castles =
            role == Role.king && (m.from.file - m.to.file).abs() >= 2 ||
            role == Role.king && pos.board.pieceAt(m.to)?.color == pos.turn;
        // A lever: takes a pawn, or stands where it attacks an enemy pawn
        // (and so is attacked by it).
        final contact =
            role == Role.pawn &&
            (captured == Role.pawn ||
                pawnAttacks(pos.turn, m.to).isIntersected(pos.board.piecesOf(pos.turn.opposite, Role.pawn)));
        final homeRank = pos.turn == Side.white ? 0 : 7;
        final ahead = _ahead(m.to, pos.turn);
        out.add(
          _Move(
            ply: i,
            from: m.from,
            to: m.to,
            role: role,
            capture: !castles && line.san[i].contains('x'),
            castles: castles,
            contact: contact,
            developing: (role == Role.knight || role == Role.bishop) && m.from.rank == homeRank,
            blocked: role == Role.pawn && ahead != null && pos.board.piecesOf(pos.turn.opposite, Role.pawn).has(ahead),
            capturedPiece: !castles && captured != null && captured != Role.pawn,
            label: '${SanFormatter.moveLabel(fen, i)} ${line.san[i]}',
          ),
        );
      }
      pos = pos.play(m);
    }
    return out;
  }

  static Square? _ahead(Square s, Side side) {
    final r = s.rank + (side == Side.white ? 1 : -1);
    return r < 0 || r > 7 ? null : Square.fromCoords(s.file, Rank(r));
  }

  static List<_Route> _routes(List<_Move> moves) {
    final routes = <_Route>[];
    for (final x in moves) {
      if (x.role == Role.pawn || x.role == Role.king || x.castles) continue;
      final r = routes.where((r) => r.squares.last == x.from && r.role == x.role && r.open).firstOrNull;
      if (r != null) {
        // A capture ends the manoeuvre; it is a trade, not part of the route.
        if (x.capture) {
          r.open = false;
        } else {
          r.squares.add(x.to);
          r.plies.add(x.ply);
        }
      } else if (!x.capture) {
        routes.add(_Route(x.role, [x.from, x.to], [x.ply]));
      }
    }
    // A route that ends where it started is not a manoeuvre.
    return [
      for (final r in routes)
        if (r.squares.first != r.squares.last) r,
    ];
  }

  static String _flank(Square s) => s.file <= 2 ? 'queenside' : (s.file <= 4 ? 'centre' : 'kingside');
  static String _flankName(Square s) => switch (_flank(s)) {
    'queenside' => 'на ферзевом фланге',
    'centre' => 'в центре',
    _ => 'на королевском фланге',
  };
  static const _flankTitle = {
    'queenside': 'на ферзевом фланге',
    'centre': 'в центре',
    'kingside': 'на королевском фланге',
  };

  static String _towards(Square s, bool white) {
    final ahead = white ? s.rank >= 4 : s.rank <= 3;
    final flank = switch (_flank(s)) {
      'queenside' => 'к ферзевому флангу',
      'centre' => 'в центр',
      _ => 'к королевскому флангу',
    };
    return ahead ? '$flank, ближе к лагерю соперника' : flank;
  }

  static const _roleNom = {
    Role.pawn: 'Пешка',
    Role.knight: 'Конь',
    Role.bishop: 'Слон',
    Role.rook: 'Ладья',
    Role.queen: 'Ферзь',
    Role.king: 'Король',
  };
  static const _roleIns = {
    Role.knight: 'конём',
    Role.bishop: 'слоном',
    Role.rook: 'ладьёй',
    Role.queen: 'ферзём',
    Role.king: 'королём',
    Role.pawn: 'пешкой',
  };

  static String _candidatesWord(int n) => '$n лучших ${n < 5 ? 'хода' : 'ходов'}';
  static String _movesWord(int n) => n % 10 == 1 && n % 100 != 11
      ? 'ход'
      : (n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14) ? 'хода' : 'ходов');

  static String _san(String fen, String uci) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final m = Move.parse(uci);
    return m == null || !pos.isLegal(m) ? uci : pos.makeSan(m).$2;
  }
}

class _Move {
  const _Move({
    required this.ply,
    required this.from,
    required this.to,
    required this.role,
    required this.capture,
    required this.castles,
    required this.contact,
    required this.developing,
    required this.label,
    this.blocked = false,
    this.capturedPiece = false,
  });
  final int ply;
  final Square from;
  final Square to;
  final Role role;
  final bool capture;
  final bool castles;
  final bool contact;
  final bool developing;

  /// A pawn that stands against an enemy pawn right in front of it.
  final bool blocked;

  /// Takes a knight, bishop, rook or queen.
  final bool capturedPiece;

  /// «12. d4».
  final String label;
}

class _Route {
  _Route(this.role, this.squares, this.plies);
  final Role role;
  final List<Square> squares;

  /// Plies of the line with the moves of this route.
  final List<int> plies;
  bool open = true;
}

class _Idea {
  const _Idea(this.kind, this.key, this.title, this.sentence, {required this.score, this.squares = const []});
  final String kind;

  /// How much of the line the idea explains; higher first.
  final int score;

  /// Same key — same plan.
  final String key;
  final String title;
  final String? sentence;
  final List<KeySquare> squares;
}

class _Draft {
  _Draft(this.line, this.profile, this.idea, this.lossCp);
  final ValidatedLine line;
  final LineProfile profile;
  final _Idea idea;
  final int lossCp;
  final also = <String>[];

  Plan build(String fen, String letter) {
    final white = fen.split(' ')[1] == 'w';
    final moves = PlanComparer._moverMoves(fen, line);
    final keyMoves = [for (final m in moves.take(4)) m.label];
    final their = [
      for (var i = 1; i < line.san.length && i < 5; i += 2) '${SanFormatter.moveLabel(fen, i)} ${line.san[i]}',
    ];
    final structural = profile.delta?.structuralSentences() ?? const <String>[];
    // The moves are shown apart (keyMoves); the words say what they do.
    final sentences = <String>[
      ?idea.sentence,
      ...structural
          .where((s) => idea.sentence == null || !s.contains(idea.sentence!))
          .take(idea.sentence == null ? 2 : 1),
    ];
    if (sentences.isEmpty) sentences.add(_action(moves.first));
    final tags = profile.tags.toSet();
    // A bad starting position and a forced winning sacrifice are not
    // evidence that the first move is inferior or difficult to play.
    final exposed = tags.contains(FeatureTags.ownKingExposed);
    final sacrifice = tags.contains(FeatureTags.pieceSacrifice) ||
        tags.contains(FeatureTags.exchangeSacrifice) || tags.contains(FeatureTags.queenSacrifice);
    final forcingMate = line.score.isMate && line.score.pov(white:white).sortValue > 0;
    final risk = forcingMate ? PlanRisk.low
        : lossCp > 75 || (exposed && sacrifice) ? PlanRisk.high
        : lossCp > 25 || exposed || sacrifice || tags.contains(FeatureTags.sharp) ||
            tags.contains(FeatureTags.pawnSacrifice) ? PlanRisk.medium : PlanRisk.low;
    final squares = <KeySquare>[
      ...idea.squares,
      ...?profile.delta?.keySquares.where((k) => !idea.squares.any((s) => s.square == k.square)).take(2),
    ];
    return Plan(
      letter: letter,
      kind: idea.kind,
      title: idea.title,
      idea: sentences.join(' '),
      line: line,
      profile: profile,
      keyMoves: keyMoves,
      arrows: [for (final m in moves.where((m) => !m.castles).take(4)) line.uci[m.ply]],
      keySquares: squares,
      lossCp: math.max(0, lossCp),
      risk: risk,
      counterplay: their.isEmpty ? null : 'Ответ ${white ? 'чёрных' : 'белых'}: ${their.join(', ')}.',
      also: also,
    );
  }
}

/// «потеря 0,4» for the card.
String planLossText(int cp) => cp <= 10 ? 'лучший план' : 'хуже на ${pawnsText(cp)}';
