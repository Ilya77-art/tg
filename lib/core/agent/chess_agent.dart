import 'dart:convert';

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../features/position_features.dart';
import '../llm/llm_provider.dart';
import '../matching/claim_checker.dart';
import '../matching/response_parser.dart';
import '../search/why_not.dart';
import 'rule_router.dart';

/// What the analyzer can do for a request; the model picks one.
enum AgentTool {
  findLines(
    'find_lines',
    'поиск вариантов',
    'Search the Stockfish lines of the current position for an idea the user describes in words '
        '(a sacrifice, an attack on the king, a pawn break, a fork, a manoeuvre…). '
        'The default tool when the request describes an idea rather than a move.',
  ),
  whyNot(
    'why_not',
    'опровержение хода',
    'Check one concrete move the user asks about: why it is bad, or whether it works '
        '(«а почему нельзя…», «что если…», «можно ли пожертвовать слона на h7?»). '
        'Stockfish refutes it and the feature extractor says why.',
    {
      'type': 'object',
      'properties': {
        'move': {
          'type': 'string',
          'description': 'The move in SAN of the current position, English letters: Bxh7+, Nf5, O-O, exd5.',
        },
      },
      'required': ['move'],
    },
  ),
  comparePlans(
    'compare_plans',
    'сравнение планов',
    'Compare the plans of the side to move: the 3–4 best first moves carried 8–12 plies, named as plans '
        'А/Б/В with their ideas («что здесь делать», «как продолжать», «куда направить игру»).',
  ),
  huntNovelty(
    'hunt_novelty',
    'поиск новинки',
    'Look for an opening novelty: a sound but rare move (masters and lichess databases) that sets '
        'traps for people of the chosen rating (Maia). Only in the opening.',
  ),
  mastersGames(
    'masters_games',
    'партии мастеров',
    'Show master games that reached this position and how masters continued (lichess masters database).',
  ),
  gameMoments(
    'game_moments',
    'моменты партии',
    'Find the moments of the loaded game where an idea happened («где в партии была вилка», '
        '«когда белые жертвовали»). Only when a game is loaded.',
  );

  const AgentTool(this.id, this.label, this.description, [this.parameters]);

  /// The function name the model sees.
  final String id;

  /// For the user: «Инструмент: сравнение планов».
  final String label;
  final String description;
  final Map<String, Object?>? parameters;

  LlmTool get declaration => LlmTool(name: id, description: description, parameters: parameters);

  static AgentTool? byId(String id) {
    for (final t in values) {
      if (t.id == id) return t;
    }
    return null;
  }
}

/// Where a request goes.
class AgentRoute {
  const AgentRoute(this.tool, {this.move, this.byModel = false, this.attempts = 0, this.note});

  final AgentTool tool;

  /// For [AgentTool.whyNot]: the move, UCI.
  final String? move;

  /// The model chose (not the rules).
  final bool byModel;

  /// How many times the model was asked: 2 means its first call was
  /// rejected by the checks and it corrected itself.
  final int attempts;

  /// Why the model's choice was not used, when it was not.
  final String? note;

  /// «сравнение планов · выбрала модель (со второй попытки)».
  String get text {
    final who = byModel
        ? attempts > 1
              ? 'выбрала модель со второй попытки'
              : 'выбрала модель'
        : 'по правилам';
    return '${tool.label} · $who';
  }

  Map<String, Object?> toJson() => {
    'tool': tool.id,
    if (move != null) 'move': move,
    'by_model': byModel,
    if (attempts > 0) 'attempts': attempts,
    if (note != null) 'note': note,
  };
}

/// What the router may know of the app's state.
class AgentContext {
  const AgentContext({
    required this.fen,
    this.opening,
    this.mastersAvailable = false,
    this.gamePlies = 0,
    this.gameIdea = false,
  });

  final String fen;

  /// «C50 Джуоко пиано».
  final String? opening;
  final bool mastersAvailable;

  /// Plies in the main line of the loaded game.
  final int gamePlies;

  /// The request names an idea the game scan can look for.
  final bool gameIdea;

  int get moveNumber => int.tryParse(fen.split(' ').elementAtOrNull(5) ?? '') ?? 1;

  /// Tools that make sense here.
  List<AgentTool> get tools => [
    AgentTool.findLines,
    AgentTool.whyNot,
    AgentTool.comparePlans,
    if (moveNumber <= ChessAgent.openingMoves) AgentTool.huntNovelty,
    if (mastersAvailable) AgentTool.mastersGames,
    if (gamePlies >= 6) AgentTool.gameMoments,
  ];
}

/// The result of a tool, for the model that writes the answer: the JSON the
/// tool gives (`toJson`), the lines it shows, and the features of the lines
/// (to check the answer's claims).
class AgentFacts {
  AgentFacts({required this.tool, required this.json, this.lines = const [], this.profiles = const []});

  final AgentTool tool;
  final Map<String, Object?> json;

  /// Formatted lines: «4. b4 Bxb4 5. c3».
  final List<String> lines;
  final List<LineProfile> profiles;

  late final String _text = jsonEncode(json);

  /// Every formatted text with a move number: the lines and the strings of
  /// [json].
  late final List<String> _formatted = [...lines, ..._strings(json).where(_hasMoveNumber.hasMatch)];

  static final _hasMoveNumber = RegExp(r'\d+\.');

  /// Moves the answer may mention.
  late final Set<String> san = {
    for (final l in _formatted) ...l.split(RegExp(r'\s+')).where((t) => !_hasMoveNumber.hasMatch(t) && t.isNotEmpty),
    ...SanMentionVerifier.unknownMoves('$_text ${_formatted.join(' ')}', const {}),
  }.map(SanMentionVerifier.normalize).toSet();

  /// Moves with their numbers: «4.b4», «4...Bxb4».
  late final Set<String> numbered = {for (final l in _formatted) ...SanMentionVerifier.numbered(l)};

  String get text => _text;

  static Iterable<String> _strings(Object? o) sync* {
    if (o is String) {
      yield o;
    } else if (o is Map) {
      for (final v in o.values) {
        yield* _strings(v);
      }
    } else if (o is List) {
      for (final v in o) {
        yield* _strings(v);
      }
    }
  }
}

/// The model's answer over the cards.
class AgentAnswer {
  const AgentAnswer({this.text, required this.model, this.rewritten = false, this.issues = const []});

  /// `null` when the answer did not pass the checks even after a rewrite.
  final String? text;
  final String model;

  /// The first answer failed the checks and the model rewrote it.
  final bool rewritten;

  /// What the checks found in the last rejected answer.
  final List<String> issues;
}

/// Checks a model-written answer against the tool's facts.
abstract final class AnswerGuard {
  static List<String> issues(String text, AgentFacts facts) {
    final out = <String>[];
    final letters = RegExp(r'[a-zA-Zа-яА-ЯёЁ]').allMatches(text).length;
    if (letters < 30) out.add('ответ пустой или слишком короткий');
    if (text.length > 900) out.add('ответ длиннее 900 знаков, нужно 2–4 предложения');
    if (!RegExp('[а-яА-ЯёЁ]').hasMatch(text) || RegExp(r'[぀-ヿ㐀-鿿가-힯]').hasMatch(text)) {
      out.add('ответ не на русском');
    }
    if (ClaimChecker.hasMalformedNotation(text)) out.add('номер хода слит с ходом (нужно «12. Nf5», а не «12Nf5»)');
    final unknown = SanMentionVerifier.unknownMoves(text, facts.san, numbered: facts.numbered);
    if (unknown.isNotEmpty) out.add('ходов ${unknown.join(', ')} нет в данных инструмента (или у них другой номер)');
    if (facts.profiles.isNotEmpty) {
      // A claim is wrong only if no shown line bears it out.
      final wrong = ClaimChecker.contradictions(
        text,
        facts.profiles.first,
      ).where((c) => facts.profiles.every((p) => ClaimChecker.contradictions(text, p).contains(c)));
      if (wrong.isNotEmpty) out.add('признаки вариантов не подтверждают: ${wrong.join(', ')}');
    }
    return out;
  }
}

/// The LLM orchestrator. A fast model picks the tool by function calling
/// (its arguments are checked; a rejected call goes back to the model with
/// the reason, once); the tool runs on Stockfish, the extractor, the game
/// databases and Maia; a reasoning model writes a short answer from the
/// tool's JSON, which is checked against the facts and rewritten once if
/// it fails. Without a model, or offline, rules route and the cards speak
/// for themselves.
class ChessAgent {
  ChessAgent({this.router, this.writer, this.attempts = 2});

  /// The fast model with function calling, or `null` (rules only).
  final ToolCallingProvider? router;

  /// The reasoning model for the answer, or `null` (no answer).
  final LlmProvider? writer;
  final int attempts;

  /// Novelties are looked for up to this move.
  static const openingMoves = 15;

  static const _routeSystem =
      'Ты — диспетчер шахматного анализатора ChessLens. По запросу пользователя о текущей позиции '
      'вызови ровно один инструмент. Если пользователь спрашивает о конкретном ходе, это why_not с этим '
      'ходом в SAN (английские буквы фигур: K, Q, R, B, N). Если описывает идею — find_lines. '
      'Если спрашивает, что делать или какие планы — compare_plans. Новинки и сюрпризы в дебюте — '
      'hunt_novelty. Как играли мастера — masters_games. Моменты загруженной партии — game_moments.';

  static const _answerSystem =
      'Ты — шахматный тренер в приложении-анализаторе. Тебе дан вопрос пользователя и результат '
      'инструмента в JSON (Stockfish, признаки позиции, базы партий, Maia — модель ходов людей). '
      'Ответь по-русски в 2–4 предложениях: сначала прямо на вопрос, затем главное обоснование. '
      'Упоминай только ходы из данных, в той же записи: английская нотация SAN с номерами ходов '
      '(«12. Nf5», «12... Qh4»). Оценки — в пешках с запятой: +0,30. Не придумывай вариантов и фактов, '
      'которых нет в данных. Без markdown и списков.';

  /// The route of [query]: rules first, then the model, then the default.
  Future<AgentRoute> route(String query, AgentContext ctx, {CancelToken? cancel}) async {
    final rule = byRules(query, ctx.fen);
    if (rule != null) return rule;
    final r = router;
    if (r == null) return const AgentRoute(AgentTool.findLines);
    final tools = ctx.tools;
    final turns = <LlmToolTurn>[];
    String? rejected;
    for (var attempt = 1; attempt <= attempts; attempt++) {
      final LlmToolCall call;
      try {
        call = await r.callTool(
          system: _routeSystem,
          user: _routeUser(query, ctx),
          tools: [for (final t in tools) t.declaration],
          turns: turns,
          cancel: cancel,
        );
      } on LlmException catch (e) {
        if (e.kind == LlmErrorKind.cancelled) rethrow;
        return AgentRoute(AgentTool.findLines, attempts: attempt, note: 'Модель не выбрала инструмент: ${e.message}');
      }
      final (route, error) = check(call, ctx, tools, attempt);
      if (route != null) return route;
      rejected = error;
      turns.add(LlmToolTurn(call, {'error': error}));
    }
    return AgentRoute(AgentTool.findLines, attempts: attempts, note: 'Выбор модели не прошёл проверку: $rejected');
  }

  /// The offline router.
  static AgentRoute? byRules(String query, String fen) {
    final move = RuleRouter.whyNotMove(query, fen);
    if (move != null) return AgentRoute(AgentTool.whyNot, move: move);
    if (RuleRouter.isPlans(query)) return const AgentRoute(AgentTool.comparePlans);
    if (RuleRouter.isNovelty(query)) return const AgentRoute(AgentTool.huntNovelty);
    return null;
  }

  /// The guardrail on a tool call: a route, or why the call is rejected
  /// (in Russian, for the model to correct itself).
  static (AgentRoute?, String?) check(LlmToolCall call, AgentContext ctx, List<AgentTool> tools, int attempt) {
    final tool = AgentTool.byId(call.name);
    if (tool == null || !tools.contains(tool)) {
      return (null, 'Инструмента «${call.name}» здесь нет. Доступны: ${tools.map((t) => t.id).join(', ')}.');
    }
    switch (tool) {
      case AgentTool.whyNot:
        final asked = '${call.args['move'] ?? ''}'.trim();
        final uci = asked.isEmpty ? null : WhyNotService.parseMove(ctx.fen, asked);
        if (uci == null) {
          return (
            null,
            asked.isEmpty
                ? 'Не указан ход (аргумент move).'
                : 'Хода «$asked» в этой позиции нет. Возможные ходы: ${legalSan(ctx.fen).take(60).join(' ')}.',
          );
        }
        return (AgentRoute(tool, move: uci, byModel: true, attempts: attempt), null);
      case AgentTool.huntNovelty:
        if (ctx.moveNumber > openingMoves) {
          return (null, 'Новинки ищут в дебюте, а здесь уже ${ctx.moveNumber}-й ход.');
        }
      case AgentTool.gameMoments:
        if (!ctx.gameIdea) {
          return (null, 'В запросе нет идеи, которую можно найти в партии; для позиции подходит find_lines.');
        }
      case AgentTool.findLines || AgentTool.comparePlans || AgentTool.mastersGames:
        break;
    }
    return (AgentRoute(tool, byModel: true, attempts: attempt), null);
  }

  static List<String> legalSan(String fen) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    NormalMove move(Square from, Square to) {
      final promotes = pos.board.roleAt(from) == Role.pawn && (to.rank == Rank.first || to.rank == Rank.eighth);
      return NormalMove(from: from, to: to, promotion: promotes ? Role.queen : null);
    }

    return [
      for (final e in pos.legalMoves.entries)
        for (final to in e.value.squares)
          if (pos.isLegal(move(e.key, to))) pos.makeSan(move(e.key, to)).$2,
    ]..sort();
  }

  static String _routeUser(String query, AgentContext ctx) {
    final white = ctx.fen.split(' ')[1] == 'w';
    return [
      'Запрос: «$query»',
      'Позиция (FEN): ${ctx.fen}',
      'Ход ${white ? 'белых' : 'чёрных'}, ${ctx.moveNumber}-й ход партии.',
      if (ctx.opening != null) 'Дебют: ${ctx.opening}.',
      if (ctx.gamePlies > 0) 'Загружена партия: ${ctx.gamePlies} полуходов.',
      'Возможные ходы: ${legalSan(ctx.fen).take(60).join(' ')}',
    ].join('\n');
  }

  /// The answer to [query] from the tool's [facts], or `null` without a
  /// writer. An answer that fails [AnswerGuard] goes back to the model
  /// with the problems once; failing again, it is dropped.
  Future<AgentAnswer?> answer(String query, String fen, AgentFacts facts, {CancelToken? cancel}) async {
    final w = writer;
    if (w == null) return null;
    final base = [
      'Вопрос: «$query»',
      'Позиция (FEN): $fen',
      'Инструмент: ${facts.tool.id}',
      if (facts.tool == AgentTool.comparePlans)
        'Назови особенность исходной позиции и предложи конкретную цель. Учитывай requested_style. '
        'Объясни развилку и ответ соперника. style сравнивает риск внутри плана, risk относится к входу в него. '
        'conditional означает условный совет без отдельного расчёта. Не соединяй ходы разных веток.',
      'Данные инструмента:',
      facts.text,
    ].join('\n');
    var user = base;
    var issues = const <String>[];
    for (var attempt = 1; attempt <= attempts; attempt++) {
      final text = _clean(await w.generateText(system: _answerSystem, user: user, maxTokens: 400, cancel: cancel));
      issues = AnswerGuard.issues(text, facts);
      if (issues.isEmpty) return AgentAnswer(text: text, model: w.name, rewritten: attempt > 1);
      user =
          '$base\n\nТвой прошлый ответ:\n$text\n\nОн не прошёл проверку: ${issues.join('; ')}. '
          'Перепиши ответ, исправив это.';
    }
    return AgentAnswer(model: w.name, issues: issues);
  }

  /// Markdown emphasis and stray whitespace off.
  static String _clean(String s) => s.replaceAll(RegExp(r'\*\*|__|`'), '').replaceAll(RegExp(r'[ \t]+'), ' ').trim();
}
