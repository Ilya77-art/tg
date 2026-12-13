import 'dart:convert';

import '../features/motifs.dart';
import '../features/position_themes.dart';
import '../features/board_ideas.dart';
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
  static final themes = <String>[
    ...Motifs.labels.keys,
    ...BoardIdeas.labels.keys,
    ...PositionThemes.labels.keys,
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
Различай цель и запрет даже при разговорной формулировке. «Вилка или связка без жертвы» даёт обе темы в meaning и только жертву в avoid. «Выиграть пешку» не означает выиграть партию.
1. meaning — что пользователь хочет увидеть в варианте: 1–3 коротких стандартных шахматных термина через запятую (как в учебнике: «размен ферзей», «проходная пешка», «форпост», «жертва фигуры»). Только то, что сказано в запросе. Пометки ходов в списке — это не запрос: не переписывай их в meaning. Если ничего шахматного нет — пустая строка.
2. avoid — термины того, чего пользователь просит избегать, через запятую; обычно пусто.
3. file — буква вертикали, только если запрос называет вертикаль; иначе пустая строка.
4. candidate_moves — до 6 ходов из legal_moves, с которых может начаться такой вариант для стороны, которая ходит. Смотри на пометки ходов (жертва, шах, прорыв, штурм…). Если тема — план (атака меньшинства, поход короля, форпост, пешечный штурм), выбери первые ходы этого плана.
Примеры:
«упростить до окончания без ферзей» → meaning: "${labelOf(Intents.queensTraded)}, ${labelOf(Intents.endgame)}", avoid: ""
«только без авантюр, солидно» → meaning: "${labelOf(Intents.quiet)}", avoid: "${labelOf(Intents.sacrifice)}, ${labelOf(Intents.sharp)}"
«двойной удар конём» → meaning: "${labelOf(Intents.fork)}", avoid: ""
Ответ — строго JSON по схеме.${compact ? '' : '\nТермины (термин — что он значит):\n${_glossaryWithHints()}'}''';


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
    // top whatever the query. The query again at the end: what a model
    // read last weighs most, and the move notes should not.
    b.writeln('Запрос ещё раз: «${q.length > 300 ? q.substring(0, 300) : q}»');
    return b.toString();
  }

  /// The answer of the short call that only restates the query.
  static Map<String, Object?> meaningSchema() => {
        'type': 'object',
        'properties': {
          'meaning': {'type': 'string', 'maxLength': 90},
          'avoid': {'type': 'string', 'maxLength': 60},
          'file': {
            'type': 'string',
            'enum': const ['', 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'],
          },
        },
        'required': ['meaning', 'avoid', 'file'],
      };

  /// The short call for on-device models: the query alone, without the
  /// position and the move list. What a query means does not depend on the
  /// position, and a small model given annotated moves copied their notes
  /// («жертва фигуры», «штурм») into the meaning whatever was asked; the
  /// prompt is also a third as long. The moves are then chosen by the
  /// selector from the facts.
  static String meaningSystem() => '''
Ты переводишь шахматный запрос пользователя на язык учебника, чтобы найти такие варианты движком.
meaning — что пользователь хочет увидеть в варианте: 1–3 термина из словаря ниже, через запятую, ровно как они там написаны. Выбирай по смыслу запроса, а не по порядку в словаре; ничего не добавляй от себя. Если ничего шахматного нет — пустая строка.
avoid — термины из словаря, которых просят избегать, через запятую; обычно пусто.
file — буква вертикали, только если запрос называет вертикаль; иначе пустая строка.
Словарь (термин — что он значит):
${_glossaryWithHints()}
Примеры:
«упростить до окончания без ферзей» → {"meaning":"${labelOf(Intents.queensTraded)}, ${labelOf(Intents.endgame)}","avoid":"","file":""}
«только без авантюр, солидно» → {"meaning":"${labelOf(Intents.quiet)}","avoid":"${labelOf(Intents.sacrifice)}, ${labelOf(Intents.sharp)}","file":""}
«вилка или связка без жертвы» → {"meaning":"${labelOf(Intents.fork)}, ${labelOf(Intents.pin)}","avoid":"${labelOf(Intents.sacrifice)}","file":""}
«двойной удар конём» → {"meaning":"${labelOf(Intents.fork)}","avoid":"","file":""}
«отдать слона, чтобы раскрыть короля» → {"meaning":"${labelOf(Intents.pieceSacrifice)}, ${labelOf(Intents.kingAttack)}","avoid":"","file":""}
«занять ладьёй линию c» → {"meaning":"${labelOf(Intents.fileOpened)}","avoid":"","file":"c"}
Ответ — строго JSON.''';

  /// What each theme means, in a few words, for the short call: a small
  /// model told only the names mapped a description («поставить коня туда,
  /// откуда его не выгнать») to whatever term it had seen last.
  static const _hints = <String, String>{
    Intents.sacrifice: 'отдать материал ради чего-то',
    Intents.pawnSacrifice: 'отдать пешку ради развития, атаки, линии',
    Intents.pieceSacrifice: 'отдать коня или слона',
    Intents.exchangeSacrifice: 'отдать ладью за лёгкую фигуру',
    Intents.queenSacrifice: 'отдать ферзя',
    Intents.kingAttack: 'нападение на короля соперника',
    Intents.mate: 'поставить мат',
    Intents.checks: 'несколько шахов подряд',
    Intents.perpetual: 'бесконечные шахи, ничья',
    'doubled_rooks': 'обе ладьи на одной вертикали',
    'seventh': 'вторжение ладьи на предпоследний ряд',
    'pigs': 'обе ладьи в тылу',
    'rook_lift': 'вывод ладьи на третий или четвёртый ряд',
    'open_rook': 'занять ладьёй вертикаль без пешек',
    'behind_passer': 'поддержать свою или задержать чужую проходную',
    'blockade': 'занять поле перед проходной соперника',
    'protected_passer': 'проходная под защитой пешки',
    'connected_passers': 'две близкие проходные на соседних вертикалях',
    'passer_push': 'продвинуть уже существующую проходную',
    'opposition': 'оставить между королями одно поле',
    'cutoff': 'ладьёй отделить короля от проходной',
    'luft': 'открыть королю безопасное поле бегства',
    'fianchetto': 'слон выходит на большую диагональ через b или g',
    'battery': 'ферзь и слон на одной диагонали',
    'central_knight': 'конь на одном из четырёх центральных полей',
    'en_passant': 'особое взятие пешки',
    'underpromotion': 'превращение в ладью, коня или слона',
    'interpose': 'закрыться от шаха фигурой',
    'zwischenzug': 'вставить шах перед ответным взятием',
    'clearance': 'освободить поле под другую фигуру',
    'deflection': 'увести защитника и взять его подопечного',
    'remove_guard': 'взять защитника перед взятием цели',
    'outside_passer': 'крайняя проходная вдали от других пешек',
    Intents.fork: 'одна фигура нападает на две фигуры соперника',
    Intents.pin: 'фигура соперника не может отойти: за ней король или ферзь',
    Intents.skewer: 'удар по ценной фигуре, за которой стоит другая',
    Intents.discoveredAttack: 'ход одной фигурой открывает удар другой',
    Intents.doubleCheck: 'шах двумя фигурами сразу',
    Intents.backRankMate: 'мат ладьёй или ферзём на первой/восьмой горизонтали',
    Intents.smotheredMate: 'мат конём королю, зажатому своими фигурами',
    Intents.hangingPiece: 'фигура без защиты, её можно забрать',
    Intents.trappedPiece: 'фигуре соперника некуда отступить, она погибает',
    Intents.initiative: 'давление, соперник вынужден отвечать',
    Intents.sharp: 'тактика и риск',
    Intents.quiet: 'без риска и жертв',
    Intents.quietMove: 'сильный ход без взятия и шаха',
    Intents.centerOpened: 'размен центральных пешек, центр открывается',
    Intents.fileOpened: 'открыть вертикаль для ладей',
    Intents.pawnStorm: 'двинуть пешки на рокировку соперника',
    Intents.minorityAttack: 'меньше пешек на фланге наступают на большинство соперника',
    Intents.passedPawn: 'пешка, которую не задержать пешками',
    Intents.promotion: 'пешка доходит до последней горизонтали и становится ферзём',
    Intents.isolatedPawn: 'пешка без соседей на соседних вертикалях',
    Intents.doubledPawns: 'две пешки на одной вертикали',
    Intents.queensTraded: 'ферзи меняются',
    Intents.queensKept: 'ферзи остаются на доске',
    Intents.simplification: 'много разменов',
    Intents.endgame: 'окончание, мало фигур',
    Intents.extraPawn: 'на пешку больше',
    Intents.materialAdvantage: 'забрать материал',
    Intents.winning: 'играть на победу',
    Intents.equal: 'ровная позиция, ничья',
    Intents.castles: 'рокировка',
    Intents.kingWalk: 'король сам идёт вперёд',
    Intents.outpost: 'поле для фигуры, откуда её не прогнать пешкой',
    Intents.weakSquares: 'поля соперника, которые не защитить пешкой',
    Intents.bishopPair: 'оба слона против слона и коня',
    Intents.badBishop: 'слон, запертый своими пешками',
    Intents.oppositeBishops: 'у сторон слоны разного цвета',
    Intents.prophylaxis: 'помешать замыслу соперника',
    Intents.fortress: 'удержать позицию без материала',
    Intents.ownKingSafe: 'укрыть своего короля',
  };

  static String _glossaryWithHints() => [
        for (final t in themes)
          if (t != Intents.openFile && !Motifs.labels.containsKey(t)) _hints[t] == null ? labelOf(t) : '${labelOf(t)} — ${_hints[t]}',
      ].join('\n');

  static String meaningUser(String query) {
    final q = query.replaceAll(RegExp(r'[«»\u0000-\u001f]'), ' ').trim();
    return 'Запрос: «${q.length > 300 ? q.substring(0, 300) : q}»';
  }

  /// Builds the plan. Never throws (except on cancellation): a model failure
  /// leaves the rule-parsed intents. [meaningOnly] (by default for on-device
  /// models) asks the model for the meaning alone, without the moves.
  static Future<SearchPlan> plan({
    required String query,
    required PositionContext context,
    required List<MoveFacts> moves,
    LlmProvider? provider,
    CancelToken? cancel,
    bool? meaningOnly,
  }) async {
    final rules = QueryIntentParser.parse(query);
    if (provider == null || moves.isEmpty) return SearchPlan(intents: rules);
    final sanToUci = {for (final m in moves) m.san: m.uci};
    final short = meaningOnly ?? provider.isLocal;
    try {
      final text = short
          ? await provider.generateJson(
              system: meaningSystem(),
              user: meaningUser(query),
              schema: meaningSchema(),
              maxTokens: 90,
              cancel: cancel,
            )
          : await provider.generateJson(
              system: system(compact: provider.isLocal),
              user: user(query: query, context: context, moves: moves, compact: provider.isLocal),
              schema: schema([for (final m in moves) m.san]),
              maxTokens: 160,
              cancel: cancel,
            );
      final parsed = parse(text, sanToUci);
      // Small models fill the file in for no reason: it counts only when
      // the query names one.
      final file = _namesFile(query) ? parsed.file : null;
      var themes = parsed.themes;
      if (file != null && themes.contains(Intents.fileOpened)) {
        themes = [
          for (final t in themes) t == Intents.fileOpened ? Intents.openFile : t,
        ];
      }
      final intents = merge(rules, themes, parsed.avoid, file);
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

  /// Whether [query] names a file: a Latin letter a–h on its own, or a
  /// Cyrillic look-alike after «линия»/«вертикаль».
  static bool _namesFile(String query) {
    final q = query.toLowerCase();
    return RegExp(r'(?<![a-zа-яё])[a-h](?![a-zа-яё])').hasMatch(q) ||
        RegExp(r'(лини[а-яё]*|вертикал[а-яё]*)\s+[асе](?![а-яё])').hasMatch(q);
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
      if (has(t) || _conflicts(t, rules)) continue;
      if (t == Intents.fileOpened && has(Intents.openFile)) continue;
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
    // A suggested kind of sacrifice cannot override "без жертв".
    if (theme.endsWith('_sacrifice') && rules.any((r) => r.negated && r.id == Intents.sacrifice)) return true;
    return rules.any((r) => (!r.negated && opposite(theme, r.id)) || (r.id == theme && r.negated));
  }
}
