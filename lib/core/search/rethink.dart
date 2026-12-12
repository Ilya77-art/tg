import '../cancel_token.dart';
import '../features/position_features.dart';
import '../llm/llm_provider.dart';
import '../matching/heuristic_ranker.dart';
import '../matching/query_intents.dart';
import 'move_facts.dart';
import 'search_plan.dart';

/// A line Stockfish has checked, as the model is told about it.
class CheckedLine {
  const CheckedLine({required this.san, required this.lossCp, required this.found, required this.missing});

  /// First move of the line.
  final String san;

  /// How much worse than the engine's best move, in centipawns.
  final int lossCp;

  /// Labels of the asked-for themes the line has, and of those it lacks.
  final List<String> found;
  final List<String> missing;

  String describe() {
    final loss = lossCp <= 15 ? 'не хуже лучшего' : 'хуже лучшего на ${(lossCp / 100).toStringAsFixed(1)}';
    final f = found.isEmpty ? 'ничего из запроса' : found.join(', ');
    final m = missing.isEmpty ? '' : '; нет: ${missing.join(', ')}';
    return '$san — $loss — нашлось: $f$m';
  }
}

/// The model's second word, after the engine's: it is shown what Stockfish
/// found when it checked the first moves (how much each loses, which of the
/// asked-for themes its line has and which it lacks) and picks more moves to
/// check from those not yet tried. The engine has the last word again: every
/// pick is searched with `searchmoves` and its line verified like any other.
abstract final class Rethink {
  static const maxMoves = 4;

  static Map<String, Object?> schema(List<String> openSan) => {
    'type': 'object',
    'properties': {
      'candidate_moves': {
        'type': 'array',
        'items': {'type': 'string', 'enum': openSan},
        'maxItems': maxMoves,
      },
    },
    'required': ['candidate_moves'],
  };

  static const system = '''
Ты помогаешь движку Stockfish найти вариант под запрос шахматиста. Stockfish уже проверил несколько ходов: для каждого сказано, насколько он хуже лучшего хода и что из запроса нашлось в его варианте.
Выбери до 4 ходов из списка непроверенных, с которых вариант вероятнее всего даст то, чего не хватило, и не проиграет много. Опирайся на проверку движка и на пометки ходов. Если подходящих нет — пустой список.
Ответ — строго JSON.''';

  /// What the model is told: the query, how it was read, the checked lines
  /// and the moves not yet tried (the interesting ones first).
  static String user({
    required String query,
    required List<QueryIntent> wanted,
    required List<CheckedLine> checked,
    required List<MoveFacts> open,
    required bool compact,
  }) {
    final q = query.replaceAll(RegExp(r'[«»\u0000-\u001f]'), ' ').trim();
    final listed = [...open]..sort((a, b) => (b.quiet ? 0 : 1).compareTo(a.quiet ? 0 : 1));
    final b = StringBuffer()
      ..writeln('Запрос: «${q.length > 300 ? q.substring(0, 300) : q}»')
      ..writeln('Ищем: ${QueryIntent.describe(wanted)}')
      ..writeln('Проверено Stockfish (ход — оценка — что нашлось):');
    for (final c in checked.take(compact ? 8 : 14)) {
      b.writeln(c.describe());
    }
    b.writeln('Не проверены (ход — что он делает):');
    for (final m in listed.take(compact ? 20 : 40)) {
      b.writeln('${m.san} — ${m.describe()}');
    }
    return b.toString();
  }

  /// The lines to tell about: one per first move, those with more of the
  /// asked-for themes and smaller losses first.
  static List<CheckedLine> summarize(List<LineProfile> profiles, List<QueryIntent> wanted) {
    final out = <String, CheckedLine>{};
    final scored =
        [
          for (final p in profiles)
            if (p.sanList.isNotEmpty)
              (
                p,
                [
                  for (final i in QueryIntent.bestOf(wanted, (i) => HeuristicRanker.intentScore(i, p)))
                    if (HeuristicRanker.intentScore(i, p) >= 0.6) i,
                ],
              ),
        ]..sort((a, b) {
          final c = b.$2.length.compareTo(a.$2.length);
          return c != 0 ? c : a.$1.evalLossCp.compareTo(b.$1.evalLossCp);
        });
    for (final (p, hit) in scored) {
      out.putIfAbsent(
        p.sanList.first,
        () => CheckedLine(
          san: p.sanList.first,
          lossCp: p.evalLossCp,
          found: [for (final i in hit) i.arg == null ? SearchPlanner.labelOf(i.id) : i.label],
          missing: [
            for (final i in wanted)
              if (!hit.contains(i) && !(i.alternative != null && hit.any((h) => h.alternative == i.alternative)))
                i.arg == null ? SearchPlanner.labelOf(i.id) : i.label,
          ],
        ),
      );
    }
    return out.values.toList();
  }

  /// Asks the model; the picks as UCI, only from [open]. Never throws
  /// except on cancellation: a failed answer just adds no moves.
  static Future<List<String>> ask({
    required LlmProvider provider,
    required String query,
    required List<QueryIntent> wanted,
    required List<LineProfile> profiles,
    required List<MoveFacts> open,
    CancelToken? cancel,
  }) async {
    if (open.isEmpty || wanted.isEmpty) return const [];
    final shown = ([
      ...open,
    ]..sort((a, b) => (b.quiet ? 0 : 1).compareTo(a.quiet ? 0 : 1))).take(provider.isLocal ? 20 : 40).toList();
    try {
      final text = await provider.generateJson(
        system: system,
        user: user(
          query: query,
          wanted: wanted,
          checked: summarize(profiles, wanted),
          open: shown,
          compact: provider.isLocal,
        ),
        schema: schema([for (final m in shown) m.san]),
        maxTokens: 70,
        cancel: cancel,
      );
      final picks = SearchPlanner.parse(text, {for (final m in shown) m.san: m.uci}).moves;
      return picks.take(maxMoves).toList();
    } on LlmException catch (e) {
      if (e.kind == LlmErrorKind.cancelled) rethrow;
      return const [];
    } on FormatException {
      return const [];
    }
  }
}
