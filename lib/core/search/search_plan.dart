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
    this.meaning,
    this.anyOf = const [],
  });

  /// Rule-parsed intents merged with the language model's themes.
  final List<QueryIntent> intents;

  /// Root moves (standard UCI) the language model proposed.
  final List<String> llmMoves;
  final bool fromLlm;

  /// Why the model could not help (shown as a note), if it failed.
  final String? llmError;

  /// The model's restatement of the query in the app's terms.
  final String? meaning;

  /// Themes only the model read in the query (the rules understood nothing):
  /// its readings are often padded with extra terms, so a line needs one of
  /// them, not all.
  final List<String> anyOf;

  /// Intents a line must satisfy to count as an exact match: the clear
  /// themes of the query, not wishes about style or evaluation.
  List<QueryIntent> get hard => [
        for (final i in intents)
          if (i.weight >= 0.7 && !_soft.contains(i.id) && !(anyOf.contains(i.id) && !i.negated)) i,
      ];

  /// The model's themes of which a line must show at least one.
  List<QueryIntent> get alternatives => [
        for (final i in intents)
          if (anyOf.contains(i.id) && !i.negated && !_soft.contains(i.id)) i,
      ];

  static const _soft = {Intents.best, Intents.equal, Intents.quiet, Intents.sharp, Intents.winning};
}

/// Turns any wording of a query into a [SearchPlan]: the rule parser first,
/// then (if a model is available) the model restates the query in the app's
/// chess terms — read back by the same rule parser — and picks root moves
/// from the legal-move list, so its answer can always be checked and
/// executed. (Asked to pick themes from a long list, small models picked the
/// first items whatever the query; restating is what they do well.)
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
    Intents.skewer,
    Intents.discoveredAttack,
    Intents.doubleCheck,
    Intents.backRankMate,
    Intents.smotheredMate,
    Intents.hangingPiece,
    Intents.trappedPiece,
    Intents.initiative,
    Intents.sharp,
    Intents.quiet,
    Intents.quietMove,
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

  static const _labels = <String, String>{
    Intents.sacrifice: 'жертва',
    Intents.fork: 'вилка',
    Intents.checks: 'серия шахов',
    Intents.promotion: 'превращение пешки',
    Intents.quiet: 'спокойная игра',
    Intents.sharp: 'острая игра',
    Intents.winning: 'выигрыш',
    Intents.openFile: 'вскрытие линии e',
    Intents.materialAdvantage: 'выигрыш материала',
    Intents.kingWalk: 'поход короля',
  };

  /// The words for theme [id] that the rule parser reads back as [id].
  static String labelOf(String id) => _labels[id] ?? Intents.labels[id] ?? id;

  static final Map<String, String> _idByLabel = {
    for (final t in themes) ...{labelOf(t): t, Intents.labels[t] ?? t: t},
  };

  static Map<String, Object?> schema(List<String> legalSan) => {
        'type': 'object',
        'properties': {
          'meaning': {'type': 'string', 'maxLength': 90},
          'avoid': {'type': 'string', 'maxLength': 60},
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
        'required': ['meaning', 'avoid', 'file', 'candidate_moves'],
      };

  static String system({required bool compact}) => '''
Ты переводишь шахматный запрос пользователя в задание для движка Stockfish.
1. meaning — что пользователь хочет увидеть в варианте: 1–3 коротких стандартных шахматных термина через запятую (как в учебнике: «размен ферзей», «проходная пешка», «форпост», «жертва фигуры»). Только то, что есть в запросе; если ничего шахматного нет — пустая строка.
2. avoid — термины того, чего пользователь просит избегать, через запятую; обычно пусто.
3. file — буква вертикали, если запрос про конкретную вертикаль, иначе пустая строка.
4. candidate_moves — до 6 ходов из legal_moves, с которых может начаться такой вариант для стороны, которая ходит. Смотри на пометки ходов (жертва, шах, прорыв, штурм…). Если тема — план (атака меньшинства, поход короля, форпост, пешечный штурм), выбери первые ходы этого плана.
Примеры:
«упростить до окончания без ферзей» → meaning: "${labelOf(Intents.queensTraded)}, ${labelOf(Intents.endgame)}", avoid: ""
«только без авантюр, солидно» → meaning: "${labelOf(Intents.quiet)}", avoid: "${labelOf(Intents.sacrifice)}, ${labelOf(Intents.sharp)}"
«двойной удар конём» → meaning: "${labelOf(Intents.fork)}", avoid: ""
Ответ — строго JSON по схеме.${compact ? '' : '\nТермины: ${_glossary()}'}''';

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
    // No list of terms for small models: they copy such a list from the
    // top whatever the query.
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
      final intents = merge(rules, parsed.themes, parsed.avoid, parsed.file);
      final understood = rules.any((i) => !i.negated);
      return SearchPlan(
        intents: intents,
        llmMoves: parsed.moves,
        fromLlm: true,
        meaning: parsed.meaning,
        anyOf: understood ? const [] : [for (final i in intents) if (!i.negated) i.id],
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
  static ({List<String> themes, List<String> avoid, String? file, List<String> moves, String? meaning}) parse(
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
    final th = <String>{}, av = <String>{};
    String? fileArg;
    // The restatement, read by the same parser as the query (negations in
    // it count as things to avoid).
    final meaning = json['meaning'] is String ? (json['meaning']! as String).trim() : null;
    if (meaning != null && meaning.isNotEmpty) {
      for (final i in QueryIntentParser.parse(meaning)) {
        if (!known.contains(i.id)) continue;
        (i.negated ? av : th).add(i.id);
        if (i.id == Intents.openFile) fileArg ??= i.arg;
      }
    }
    final avoidText = json['avoid'];
    if (avoidText is String && avoidText.trim().isNotEmpty) {
      for (final i in QueryIntentParser.parse(avoidText)) {
        if (known.contains(i.id)) av.add(i.id);
      }
    }
    // Older answers (and other providers) may still list themes.
    for (final x in strings(json['themes'])) {
      if (idOf(x) case final id?) th.add(id);
    }
    if (json['avoid'] is List) {
      for (final x in strings(json['avoid'])) {
        if (idOf(x) case final id?) av.add(id);
      }
    }
    av.removeAll(th);
    final f = json['file'];
    final file = f is String && RegExp(r'^[a-h]$').hasMatch(f.trim().toLowerCase()) ? f.trim().toLowerCase() : fileArg;
    String clean(String san) => san.replaceAll(RegExp(r'^\d+\.+\s*'), '').trim();
    final moves = <String>[];
    for (final s in strings(json['candidate_moves'])) {
      final u = sanToUci[clean(s)] ?? sanToUci['${clean(s)}+'] ?? sanToUci['${clean(s)}#'];
      if (u != null && !moves.contains(u)) moves.add(u);
    }
    return (
      themes: th.toList(),
      avoid: av.toList(),
      file: file,
      moves: moves,
      meaning: meaning == null || meaning.isEmpty ? null : meaning,
    );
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
