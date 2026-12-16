import 'dart:convert';
import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/position_feature_extractor.dart';
import '../llm/llm_provider.dart';
import '../matching/heuristic_ranker.dart';
import '../matching/query_intents.dart';
import '../search/search_plan.dart';
import '../search/targeted_search.dart';
import '../search/why_not.dart';
import 'plan_comparer.dart';

class PlanCheck {
  const PlanCheck(this.line, this.steps, this.note, this.goal);
  final ValidatedLine line;
  final List<WhyNotResult> steps;
  final String note;
  final String goal;

  WhyNotResult get critical => steps.reduce((a, b) => a.lossCp >= b.lossCp ? a : b);
  String get summary => [
    if (goal.isNotEmpty) 'Цель · $goal.',
    if (note.isNotEmpty) note,
    critical.headline,
    if (critical.reasons.isNotEmpty) critical.reasons.first.text,
    if (critical.line.san.length > 1) 'Сильный ответ · ${critical.line.san[1]}.',
    if (critical.bestSan != critical.san) 'Для сравнения · ${critical.best.formatted(maxPlies: 6)}.',
  ].join(' ');
}

class StrategyLab {
  StrategyLab({required this.analyse, required EngineConfig config, required this.cancel,
      required this.extract, this.provider})
      : config = config.copyWith(depth: math.min(config.depth ?? 16, 16), searchMoves: const []);
  final EngineAnalyse analyse;
  final EngineConfig config;
  final CancelToken cancel;
  final ProfileExtractor extract;
  final LlmProvider? provider;

  Future<PlanComparison> compare(String fen, PlanRisk? preference, void Function(String) report) =>
      PlanComparer(analyse: analyse, config: config).compare(fen, preference: preference, cancel: cancel,
          onProgress: (_, s) => report(s));

  Future<ValidatedLine> _find(String fen, String query) async {
    final search = TargetedSearch(analyse: analyse, extract: extract, config: config);
    final r = await search.run(query: query, fen: fen, provider: provider,
        context: const PositionFeatureExtractor().context(fen), cancel: cancel,
        baseline: (_) async {
          final result = await analyse(fen, config.copyWith(multiPv: 5), cancel: cancel);
          return LineValidator.validateAll(startFen: fen, lines: result.lines);
        });
    if (r.plan.intents.isEmpty) throw const FormatException('Уточните цель или укажите свои ходы.');
    final candidates = r.profiles.where((p) => r.exactIds?.contains(p.lineId) ?? true).toList();
    if (candidates.isEmpty) {
      throw FormatException('В проверенных линиях цель «${QueryIntent.describe(r.plan.intents)}» не найдена. Укажите первый ход.');
    }
    final best = HeuristicRanker.rank(r.plan.intents, candidates).first;
    return r.lines.firstWhere((l) => l.lineId == best.lineId);
  }

  /// Own moves only. Every second ply is supplied by Stockfish; if a later
  /// step fails we keep the legal prefix and show the alternative there.
  Future<PlanCheck> check(String fen, {String goal = '', List<String> moves = const []}) async {
    if (moves.length > 15) throw const FormatException('Укажите до 15 своих ходов.');
    if (moves.isEmpty && goal.isEmpty) throw const FormatException('Опишите идею или введите свои ходы.');
    final candidate = moves.isEmpty ? await _find(fen, goal) : null;
    final wanted = candidate == null ? moves : [candidate.uci.first];
    final service = WhyNotService(analyse: analyse, config: config.copyWith(multiPv: 1));
    final steps = <WhyNotResult>[];
    final prefix = <String>[];
    var current = fen;
    final notes = <String>[];
    for (final (i, token) in wanted.indexed) {
      if (cancel.isCancelled) throw StateError('Отменено');
      final move = WhyNotService.parseMove(current, token);
      if (move == null) {
        if (steps.isEmpty) throw FormatException('Ход «$token» здесь невозможен или неоднозначен.');
        final alternative = steps.last.line.san.skip(2).take(4).join(' ');
        notes.add('После ${steps.last.line.san[1]} ход «$token» не получается.'
            '${alternative.isEmpty ? '' : ' Проверьте продолжение $alternative.'}');
        break;
      }
      final step = await service.explain(current, move, cancel: cancel);
      if (step.line.isEmpty || step.line.truncated || step.line.uci.first != engineUci(current, move)) {
        throw const FormatException('Движок не подтвердил указанный ход. Повторите расчёт.');
      }
      steps.add(step);
      if (i + 1 == wanted.length) break;
      if (step.line.uci.length < 2 || Chess.fromSetup(Setup.parseFen(step.line.fens[1])).isGameOver) {
        notes.add('Дальнейшие шаги проверить нельзя. Вариант закончился.');
        break;
      }
      current = step.line.fens[1];
      prefix.addAll(step.line.uci.take(2));
    }
    final tail = steps.last.line;
    // The last PV already contains the last decision and its response.
    final full = [...prefix.take((steps.length - 1) * 2), ...tail.uci];
    final line = LineValidator.validate(startFen: fen, maxPlies: full.length,
        line: EngineLine(multipv: 1, score: tail.score, depth: tail.depth, pvUci: full));
    if (line.truncated) throw const FormatException('Не удалось воспроизвести продолжение.');
    final intents = QueryIntentParser.parse(goal);
    if (intents.isNotEmpty) {
      final profile = const PositionFeatureExtractor().extract(line);
      final plan = SearchPlan(intents: intents);
      final unmet = QueryIntent.bestOf(intents, (q) => HeuristicRanker.intentScore(q, profile))
          .where((q) {
            final score = HeuristicRanker.intentScore(q, profile);
            return q.negated ? score >= .5 : score < .6;
          }).toList();
      notes.add(unmet.isEmpty ? 'В линии есть признаки цели «${QueryIntent.describe(plan.intents)}».'
          : 'При сильной защите не подтверждено · ${QueryIntent.describe(unmet)}.');
      if (candidate != null && unmet.isNotEmpty) notes.add('Идея возникала в линии ${candidate.formatted(maxPlies: 8)}.');
    } else if (goal.isNotEmpty) {
      notes.add('Проверены ходы. Точное совпадение с формулировкой цели не установлено.');
    }
    return PlanCheck(line, steps, notes.join(' '), goal);
  }
}

/// Conversation state is private to one position and one open lab. A new
/// branch has its own cursor. Clarifications refer to the current branch.
class PlanDialogue {
  PlanDialogue(this.root);
  final String root;
  final history = <(String, String)>[];
  ValidatedLine? branch;
  String lastGoal = '';
  String? focus, warning, goalFen;
  bool goalOpponent = false;
  int cursor = 0;
  int? _lastStep;
  bool opponent = false;
  void select(ValidatedLine line, {bool theirTurn = false, String? aim, String? risk}) {
    branch = line;
    _lastStep = null;
    focus = aim;
    warning = risk;
    goalFen = line.startFen;
    goalOpponent = theirTurn;
    cursor = 0;
    opponent = theirTurn;
    lastGoal = '';
  }

  static final _move = RegExp(r'^(?:[a-h][1-8][a-h][1-8][qrbn]?|(?:[KQRBNФЛСК]|Кр)?[a-hасе]?[1-8]?x?[a-hасе][1-8](?:=[QRBN])?|[O0]-[O0](?:-[O0])?)[+#]?[?!]*$');
  static List<String> tokens(String text) => text.trim().split(RegExp(r'[\s,→;]+')).where((s) => s.isNotEmpty).toList();
  static bool looksLikeMove(String s) => _move.hasMatch(s);

  Future<String> ask(String question, StrategyLab lab, {required String style, required String plan,
      required String watch, Map<String,String> facts = const {}}) async {
    final q = question.trim();
    final line = branch!;
    final lower = q.toLowerCase().replaceAll('ё', 'е');
    final response = <String, String>{
      'plan': focus ?? plan,
      'risk': warning ?? watch,
      'style': style,
      'line': line.formatted(),
      'fields': strategyMap(line, cursor).where((m) =>
          m.layer == MapLayer.key || m.layer == MapLayer.weak || m.layer == MapLayer.breaks)
          .map((m) => m.note).take(8).join('. '),
    };
    final from = cursor == 0 ? line.startFen : line.fens[cursor - 1];
    final i = cursor + ((cursor.isOdd == opponent) ? 1 : 0);
    if (i < line.san.length) {
      final before = i == 0 ? line.startFen : line.fens[i - 1];
      final other = CounterPlan(LineValidator.validate(startFen: before,
          line: EngineLine(multipv: 1, depth: line.depth, score: const EngineScore.cp(0), pvUci: line.uci.sublist(i))));
      response['enemy'] = 'После ${i == 0 ? 'выбранного хода' : line.san[i - 1]} · ${other.goal} ${other.defence}';
    } else {
      response['enemy'] = 'Дальше ответа в этой линии нет.';
    }
    // "Why?" after advancing explains the last pair that was just shown.
    final previous = _lastStep;
    final explainAt = previous != null && math.min(previous + 2, line.san.length) == cursor ? previous : cursor;
    if (explainAt < line.san.length) {
      final rest = LineValidator.validate(startFen: explainAt == 0 ? line.startFen : line.fens[explainAt - 1],
          line: EngineLine(multipv: 1, depth: line.depth, score: const EngineScore.cp(0),
              pvUci: line.uci.sublist(explainAt)));
      final why = CounterPlan(rest);
      response['why'] = '${rest.formatted(maxPlies: 4)} · ${why.idea.idea}';
    }
    response.addAll(facts);
    String answer;
    final words = tokens(q.replaceAll(RegExp(r'[?!.,]+$'), ''));
    final move = words.lastOrNull;
    final their = RegExp(r'соперник|противник|он |ответит|сыграют|opponent').hasMatch(lower);
    if (move != null && looksLikeMove(move) && (words.length == 1 ||
        RegExp(r'если|сыгра|проверь|почему не |what if|instead').hasMatch(lower))) {
      final mine = RegExp(r'(?:^| )я |мой ход|сыграю|пойду|отвечу').hasMatch(lower);
      final index = their ? i : mine && i == cursor ? cursor + 1 : cursor;
      if (index > line.san.length) throw const FormatException('До вашего хода нет рассчитанного ответа.');
      if (index >= line.san.length && their) throw const FormatException('В линии нет следующего ответа.');
      final base = index == 0 ? line.startFen : line.fens[index - 1];
      final r = await lab.check(base, moves: [move]);
      select(r.line, theirTurn: index.isOdd != opponent, aim: CounterPlan(r.line).idea.idea, risk: r.summary);
      answer = '${opponent ? 'За соперника' : 'За вас'} · ${r.summary} ${r.line.formatted(maxPlies: 6)}';
    } else if (RegExp(r'дальше|затем|потом|следующ|next').hasMatch(lower)) {
      if (cursor >= line.uci.length) {
        answer = 'Линия закончилась. Вернитесь к началу или выберите другую ветку.';
      } else {
        answer = SanFormatter.format(from, line.san.skip(cursor).take(2).toList());
        _lastStep = cursor;
        cursor = math.min(cursor + 2, line.san.length);
      }
    } else if (RegExp(r'сначала|к началу|вернись|reset').hasMatch(lower)) {
      cursor = 0;
      answer = 'Вернулись к началу варианта. ${line.formatted(maxPlies: 4)}';
    } else if (RegExp(r'угрож|угроз|защититься|контригр|соперник|его план|он хочет|что ответ|threat|opponent').hasMatch(lower)) {
      answer = response['enemy']!;
    } else if (RegExp(r'мой стиль|мои сильн|подходит мне|мо[еий] уров|my style').hasMatch(lower)) {
      answer = style;
    } else if (RegExp(r'риск|опасн|когда менять|отказаться|risk').hasMatch(lower)) {
      answer = warning ?? watch;
    } else if (RegExp(r'слабост|слабые поля|ключев|карта|мишен|weakness').hasMatch(lower)) {
      answer = response['fields']!;
    } else if (RegExp(r'почему|зачем|в чем смысл|why').hasMatch(lower)) {
      answer = response['why'] ?? focus ?? plan;
    } else if (RegExp(r'какой план|что делать|цель|идея плана|what plan').hasMatch(lower)) {
      answer = focus ?? plan;
    } else if (facts.isEmpty && QueryIntentParser.parse(q).isNotEmpty) {
      final refine = RegExp(r'^(?:а |но )?(?:без |и |также |еще |with|without)').hasMatch(lower);
      final goal = refine && lastGoal.isNotEmpty ? '$lastGoal, $q' : q;
      final r = await lab.check(refine ? goalFen ?? root : from, goal: goal);
      final asOther = refine ? goalOpponent : cursor.isOdd != opponent;
      select(r.line, theirTurn: asOther, aim: r.summary, risk: r.summary);
      lastGoal = goal;
      answer = '${r.summary} ${r.line.formatted(maxPlies: 6)}';
    } else {
      // The model can select facts, but cannot invent a move or a score.
      final llm = lab.provider;
      answer = '';
      if (llm != null) {
        try {
          final result = await llm.generateJson(
            system: 'Выбери ключи фактов для ответа на последний вопрос с учётом диалога. '
                'Верни до двух ключей через запятую в поле keys. Если ответа нет, верни пустую строку.',
            user: jsonEncode({'history': history.reversed.take(4).toList().reversed.map((e) => [e.$1,e.$2]).toList(),
              'facts': response, 'question': q}),
            schema: const {'type':'object','properties':{'keys':{'type':'string'}},'required':['keys']},
            maxTokens: 48, cancel: lab.cancel);
          final keys = (jsonDecode(result)['keys'] as String).split(',').map((s) => s.trim()).toSet();
          answer = keys.map((k) => response[k]).whereType<String>().take(2).join(' ');
        } catch (_) {
          // The local prompts below also work with the network disabled.
        }
      }
    }
    if (lab.cancel.isCancelled) throw StateError('Отменено');
    if (answer.trim().isEmpty) answer = 'Не нашёл подтверждённого ответа. Спросите про цель, угрозы, слабости или укажите ход.';
    history.add((q, answer));
    if (history.length > 30) history.removeAt(0);
    return answer;
  }
}
