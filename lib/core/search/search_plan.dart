import 'dart:convert';

import '../cancel_token.dart';
import '../features/position_features.dart';
import '../llm/llm_provider.dart';
import '../matching/query_intents.dart';
import 'move_facts.dart';

/// What Stockfish is asked to look for: the themes of the query and the
/// root moves to examine.
class SearchPlan {
  const SearchPlan({
    required this.intents,
    this.llmMoves = const [],
    this.fromLlm = false,
    this.llmError,
  });

  /// Rule-parsed intents merged with the language model's themes.
  final List<QueryIntent> intents;

  /// Root moves (standard UCI) the language model proposed.
  final List<String> llmMoves;
  final bool fromLlm;

  /// Why the model could not help (shown as a note), if it failed.
  final String? llmError;

  /// Intents a line must satisfy to count as an exact match: the clear
  /// themes of the query, not wishes about style or evaluation.
  List<QueryIntent> get hard => [
        for (final i in intents)
          if (i.weight >= 0.7 && !_soft.contains(i.id)) i,
      ];

  static const _soft = {Intents.best, Intents.equal, Intents.quiet, Intents.sharp, Intents.winning};
}

/// Turns any wording of a query into a [SearchPlan]: the rule parser first,
/// then (if a model is available) the model picks themes from the app's
/// vocabulary and root moves from the legal-move list, so its answer can
/// always be checked and executed.
abstract final class SearchPlanner {
  /// Themes the model may choose from (ids of [Intents]).
  static const themes = <String>[
    Intents.pawnSacrifice,
    Intents.pieceSacrifice,
    Intents.exchangeSacrifice,
    Intents.queenSacrifice,
    Intents.sacrifice,
    Intents.kingAttack,
    Intents.mate,
    Intents.checks,
    Intents.perpetual,
    Intents.fork,
    Intents.pin,
    Intents.initiative,
    Intents.sharp,
    Intents.quiet,
    Intents.centerOpened,
    Intents.fileOpened,
    Intents.openFile,
    Intents.pawnStorm,
    Intents.minorityAttack,
    Intents.passedPawn,
    Intents.promotion,
    Intents.isolatedPawn,
    Intents.doubledPawns,
    Intents.queensTraded,
    Intents.queensKept,
    Intents.simplification,
    Intents.endgame,
    Intents.extraPawn,
    Intents.materialAdvantage,
    Intents.winning,
    Intents.equal,
    Intents.castles,
    Intents.kingWalk,
    Intents.outpost,
    Intents.weakSquares,
    Intents.bishopPair,
    Intents.badBishop,
    Intents.oppositeBishops,
    Intents.prophylaxis,
    Intents.fortress,
    Intents.ownKingSafe,
  ];

  /// A harmless first choice: small models lean towards the first value of
  /// an enum, so the first value means nothing and is dropped.
  static const none = 'ничего из списка';

  static const _labels = <String, String>{
    Intents.sacrifice: 'жертва (любая)',
    Intents.fork: 'вилка — удар по двум фигурам сразу',
    Intents.checks: 'серия шахов',
    Intents.promotion: 'провести пешку в ферзи',
    Intents.quiet: 'спокойное развитие без тактики',
    Intents.sharp: 'острая тактическая игра',
    Intents.winning: 'выигранная позиция',
    Intents.equal: 'равная позиция',
    Intents.openFile: 'вскрытие конкретной вертикали',
    Intents.materialAdvantage: 'выигрыш материала',
    Intents.kingWalk: 'поход короля вперёд',
  };

  /// The words the model sees for theme [id] (the app's own Russian labels).
  static String labelOf(String id) => _labels[id] ?? Intents.labels[id] ?? id;

  static final Map<String, String> _idByLabel = {for (final t in themes) labelOf(t): t};

  /// Enum values of the schema: [none] first, then the theme labels.
  static List<String> get themeChoices => [none, for (final t in themes) labelOf(t)];

  static Map<String, Object?> schema(List<String> legalSan) => {
        'type': 'object',
        'properties': {
          'themes': {
            'type': 'array',
            'items': {'type': 'string', 'enum': themeChoices},
            'maxItems': 4,
          },
          'avoid': {
            'type': 'array',
            'items': {'type': 'string', 'enum': themeChoices},
            'maxItems': 3,
          },
          'file': {
            'type': 'string',
            'enum': const ['', 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'],
          },
          'candidate_moves': {
            'type': 'array',
            'items': {'type': 'string', 'enum': legalSan},
            'maxItems': 6,
          },
        },
        'required': ['themes', 'avoid', 'file', 'candidate_moves'],
      };

  static String system({required bool compact}) => '''
Ты переводишь шахматный запрос пользователя в задание для движка Stockfish.
1. themes — 1–4 темы из списка, которые точно передают смысл запроса (что пользователь хочет увидеть в варианте). Пиши темы ровно как в списке. Не добавляй тем, которых в запросе нет; если подходящей нет — «$none».
2. avoid — темы, которых пользователь просит избегать (обычно пусто).
3. file — буква вертикали, если запрос про конкретную вертикаль, иначе пустая строка.
4. candidate_moves — до 6 ходов из legal_moves, с которых может начаться такой вариант для стороны, которая ходит. Смотри на пометки ходов (жертва, шах, прорыв, штурм…). Если тема — план (атака меньшинства, поход короля, форпост, пешечный штурм), выбери первые ходы этого плана.
Примеры:
«упростить до окончания без ферзей» → themes: ["${labelOf(Intents.queensTraded)}", "${labelOf(Intents.endgame)}"], avoid: []
«только без авантюр, солидно» → themes: ["${labelOf(Intents.quiet)}"], avoid: ["${labelOf(Intents.sacrifice)}", "${labelOf(Intents.sharp)}"]
«двойной удар конём» → themes: ["${labelOf(Intents.fork)}"], avoid: []
Ответ — строго JSON по схеме.${compact ? '' : '\nТемы: ${_glossary()}'}''';

  static String _glossary() => [for (final t in themes) labelOf(t)].join('; ');

  static String user({
    required String query,
    required PositionContext context,
    required List<MoveFacts> moves,
    required bool compact,
  }) {
    final listed = [...moves]..sort((a, b) {
        // Interesting moves first: the small model reads the start.
        int w(MoveFacts f) => f.quiet ? 0 : 1;
        return w(b).compareTo(w(a));
      });
    final shown = compact ? listed.take(28).toList() : listed;
    final q = query.replaceAll(RegExp(r'[«»\u0000-\u001f]'), ' ').trim();
    final b = StringBuffer()
      ..writeln('Запрос: «${q.length > 300 ? q.substring(0, 300) : q}»')
      ..writeln('Позиция: ${jsonEncode(context.toJson())}')
      ..writeln('Ходит: ${context.whiteToMove ? 'белые' : 'чёрные'}')
      ..writeln('legal_moves (ход — что он делает):');
    for (final m in shown) {
      b.writeln('${m.san} — ${m.describe()}');
    }
    if (compact) {
      b
        ..writeln()
        ..writeln('Темы: ${_glossary()}');
    }
    return b.toString();
  }

  /// Builds the plan. Never throws (except on cancellation): a model failure
  /// leaves the rule-parsed intents.
  static Future<SearchPlan> plan({
    required String query,
    required PositionContext context,
    required List<MoveFacts> moves,
    LlmProvider? provider,
    CancelToken? cancel,
  }) async {
    final rules = QueryIntentParser.parse(query);
    if (provider == null || moves.isEmpty) return SearchPlan(intents: rules);
    final sanToUci = {for (final m in moves) m.san: m.uci};
    try {
      final text = await provider.generateJson(
        system: system(compact: provider.isLocal),
        user: user(query: query, context: context, moves: moves, compact: provider.isLocal),
        schema: schema([for (final m in moves) m.san]),
        maxTokens: 160,
        cancel: cancel,
      );
      final parsed = parse(text, sanToUci);
      return SearchPlan(
        intents: merge(rules, parsed.themes, parsed.avoid, parsed.file),
        llmMoves: parsed.moves,
        fromLlm: true,
      );
    } on LlmException catch (e) {
      if (e.kind == LlmErrorKind.cancelled) rethrow;
      return SearchPlan(intents: rules, llmError: e.message);
    } on FormatException catch (e) {
      return SearchPlan(intents: rules, llmError: 'Модель вернула некорректный план (${e.message})');
    }
  }

  /// Tolerant parse of the model's plan; unknown themes and illegal moves
  /// are dropped.
  static ({List<String> themes, List<String> avoid, String? file, List<String> moves}) parse(
    String text,
    Map<String, String> sanToUci,
  ) {
    var t = text.trim();
    final start = t.indexOf('{');
    final end = t.lastIndexOf('}');
    if (start == -1 || end <= start) throw const FormatException('нет JSON-объекта');
    t = t.substring(start, end + 1);
    final Object? json;
    try {
      json = jsonDecode(t);
    } catch (_) {
      throw const FormatException('JSON не читается');
    }
    if (json is! Map) throw const FormatException('ожидался объект');
    List<String> strings(Object? v) => v is List ? [for (final x in v) if (x is String) x.trim()] : const [];
    final known = themes.toSet();
    String? idOf(String x) => _idByLabel[x] ?? _idByLabel[x.toLowerCase()] ?? (known.contains(x) ? x : null);
    List<String> ids(Object? v) => {
          for (final x in strings(v)) ?idOf(x),
        }.toList();
    final th = ids(json['themes']);
    final av = [for (final x in ids(json['avoid'])) if (!th.contains(x)) x];
    final f = json['file'];
    final file = f is String && RegExp(r'^[a-h]$').hasMatch(f.trim().toLowerCase()) ? f.trim().toLowerCase() : null;
    String clean(String san) => san.replaceAll(RegExp(r'^\d+\.+\s*'), '').trim();
    final moves = <String>[];
    for (final s in strings(json['candidate_moves'])) {
      final u = sanToUci[clean(s)] ?? sanToUci['${clean(s)}+'] ?? sanToUci['${clean(s)}#'];
      if (u != null && !moves.contains(u)) moves.add(u);
    }
    return (themes: th, avoid: av, file: file, moves: moves);
  }

  /// Merges the rule-parsed intents with the model's themes. When the rules
  /// understood the query, the model's themes only widen the candidate
  /// search (low weight); when they did not, the model's reading is used.
  static List<QueryIntent> merge(List<QueryIntent> rules, List<String> themes, List<String> avoid, String? file) {
    final out = [...rules];
    final rulesUnderstood = rules.any((i) => !i.negated);
    final weight = rulesUnderstood ? 0.5 : 1.0;
    bool has(String id) => out.any((o) => o.id == id);
    for (final t in themes) {
      if (has(t)) continue;
      if (_conflicts(t, rules)) continue;
      final arg = t == Intents.openFile ? file : null;
      if (t == Intents.openFile && arg == null) {
        if (!has(Intents.fileOpened)) out.add(QueryIntent(Intents.fileOpened, weight: weight));
        continue;
      }
      out.add(QueryIntent(t, weight: weight, arg: arg));
    }
    for (final t in avoid) {
      if (has(t)) continue;
      out.add(QueryIntent(t, weight: rulesUnderstood ? 0.5 : 0.8, negated: true));
    }
    // A generic "sacrifice" next to a specific one adds nothing.
    if (out.any((i) => i.id.endsWith('_sacrifice') && !i.negated)) {
      out.removeWhere((i) => i.id == Intents.sacrifice && !i.negated && i.weight < 1);
    }
    return out;
  }

  static const _opposites = <(String, String)>[
    (Intents.quiet, Intents.sharp),
    (Intents.quiet, Intents.sacrifice),
    (Intents.quiet, Intents.pawnSacrifice),
    (Intents.quiet, Intents.pieceSacrifice),
    (Intents.quiet, Intents.exchangeSacrifice),
    (Intents.quiet, Intents.queenSacrifice),
    (Intents.quiet, Intents.kingAttack),
    (Intents.quiet, Intents.mate),
    (Intents.queensTraded, Intents.queensKept),
    (Intents.queensTraded, Intents.queenSacrifice),
    (Intents.simplification, Intents.sharp),
    (Intents.ownKingSafe, Intents.kingWalk),
  ];

  /// Whether [theme] contradicts what the rules read in the query (either
  /// way round), or the query asks to avoid it.
  static bool _conflicts(String theme, List<QueryIntent> rules) {
    bool opposite(String a, String b) => _opposites.any((p) => (p.$1 == a && p.$2 == b) || (p.$1 == b && p.$2 == a));
    return rules.any((r) => (!r.negated && opposite(theme, r.id)) || (r.id == theme && r.negated));
  }
}
