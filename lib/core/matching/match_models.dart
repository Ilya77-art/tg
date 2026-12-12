import 'query_intents.dart';

enum MatchSource { llm, heuristic }

/// One ranked scenario shown to the user.
class ScenarioMatch {
  const ScenarioMatch({
    required this.lineId,
    required this.relevanceScore,
    required this.title,
    required this.explanation,
    required this.source,
    required this.heuristicScore,
    this.llmScore,
    this.unverifiedMoves = const [],
    this.matchedIntents = const [],
  });

  final int lineId;

  /// Final 0..100 score (LLM score blended with the deterministic one).
  final int relevanceScore;
  final String title;
  final String explanation;
  final MatchSource source;
  final int? llmScore;
  final int heuristicScore;

  /// SAN moves mentioned in [explanation] that do not occur in any engine
  /// line — a sign of a hallucination. Shown as a warning in the UI.
  final List<String> unverifiedMoves;
  final List<QueryIntent> matchedIntents;

  Map<String, Object?> toJson() => {
        'line_id': lineId,
        'relevance_score': relevanceScore,
        'title': title,
        'explanation': explanation,
      };

  /// Everything needed to show the match again after a restart.
  Map<String, Object?> toStorage() => {
        ...toJson(),
        'source': source.name,
        'heuristic': heuristicScore,
        if (llmScore != null) 'llm': llmScore,
        if (unverifiedMoves.isNotEmpty) 'unverified': unverifiedMoves,
        'intents': [for (final i in matchedIntents) intentToJson(i)],
      };

  static ScenarioMatch fromStorage(Map<String, Object?> j) => ScenarioMatch(
        lineId: j['line_id']! as int,
        relevanceScore: j['relevance_score']! as int,
        title: j['title']! as String,
        explanation: j['explanation']! as String,
        source: j['source'] == 'llm' ? MatchSource.llm : MatchSource.heuristic,
        heuristicScore: j['heuristic'] as int? ?? 0,
        llmScore: j['llm'] as int?,
        unverifiedMoves: (j['unverified'] as List?)?.cast<String>() ?? const [],
        matchedIntents: [for (final i in (j['intents'] as List?) ?? const []) intentFromJson(i as Map<String, Object?>)],
      );
}

Map<String, Object?> intentToJson(QueryIntent i) => {
      'id': i.id,
      'w': i.weight,
      if (i.negated) 'neg': true,
      if (i.arg != null) 'arg': i.arg,
      if (i.alternative != null) 'or_group': i.alternative,
    };

QueryIntent intentFromJson(Map<String, Object?> j) => QueryIntent(
      j['id']! as String,
      weight: (j['w'] as num?)?.toDouble() ?? 1,
      negated: j['neg'] == true,
      arg: j['arg'] as String?,
      alternative: j['or_group'] as int?,
    );

class MatchOutcome {
  const MatchOutcome({
    required this.query,
    required this.matches,
    required this.intents,
    required this.providerName,
    required this.usedFallback,
    required this.elapsed,
    this.fallbackReason,
    this.droppedLineIds = const [],
    this.candidateCount = 0,
    this.exact,
    this.examined = const [],
    this.plannedByModel = false,
    this.planNote,
    this.planMeaning,
    this.rethought = const [],
  });

  final String query;
  final List<ScenarioMatch> matches;
  final List<QueryIntent> intents;

  /// `Gemini · gemini-2.5-flash`, `Qwen3-4B-Instruct-2507 · локально`,
  /// or `Детерминированный ранжировщик`.
  final String providerName;
  final bool usedFallback;
  final String? fallbackReason;

  /// line_ids returned by the LLM that do not exist (hallucinated) and were
  /// discarded.
  final List<int> droppedLineIds;
  final int candidateCount;
  final Duration elapsed;

  /// `true`: every shown line has all clear themes of the query;
  /// `false`: none had, the closest lines are shown; `null`: the query has
  /// no checkable theme.
  final bool? exact;

  /// Root moves (SAN) Stockfish examined because of the query.
  final List<String> examined;

  /// Whether the language model took part in planning the search.
  final bool plannedByModel;

  /// Why the model could not plan the search, if it failed.
  final String? planNote;

  /// How the language model restated the query («размен ферзей, эндшпиль»).
  final String? planMeaning;

  /// Moves (SAN) the model proposed after seeing Stockfish's check of the
  /// first ones; Stockfish checked them too.
  final List<String> rethought;

  Map<String, Object?> toStorage() => {
        'query': query,
        'matches': [for (final m in matches) m.toStorage()],
        'intents': [for (final i in intents) intentToJson(i)],
        'provider': providerName,
        'fallback': usedFallback,
        if (fallbackReason != null) 'fallback_reason': fallbackReason,
        if (exact != null) 'exact': exact,
        'examined': examined,
        'by_model': plannedByModel,
        if (planNote != null) 'plan_note': planNote,
        if (planMeaning != null) 'plan_meaning': planMeaning,
        if (rethought.isNotEmpty) 'rethought': rethought,
      };

  static MatchOutcome fromStorage(Map<String, Object?> j) => MatchOutcome(
        query: j['query']! as String,
        matches: [for (final m in j['matches']! as List) ScenarioMatch.fromStorage(m as Map<String, Object?>)],
        intents: [for (final i in (j['intents'] as List?) ?? const []) intentFromJson(i as Map<String, Object?>)],
        providerName: j['provider'] as String? ?? '',
        usedFallback: j['fallback'] == true,
        fallbackReason: j['fallback_reason'] as String?,
        elapsed: Duration.zero,
        exact: j['exact'] as bool?,
        examined: (j['examined'] as List?)?.cast<String>() ?? const [],
        plannedByModel: j['by_model'] == true,
        planNote: j['plan_note'] as String?,
        planMeaning: j['plan_meaning'] as String?,
        rethought: (j['rethought'] as List?)?.cast<String>() ?? const [],
      );

  MatchOutcome withSearch({
    bool? exact,
    List<String> examined = const [],
    bool plannedByModel = false,
    String? planNote,
    String? planMeaning,
    List<String> rethought = const [],
  }) =>
      MatchOutcome(
        query: query,
        matches: matches,
        intents: intents,
        providerName: providerName,
        usedFallback: usedFallback,
        elapsed: elapsed,
        fallbackReason: fallbackReason,
        droppedLineIds: droppedLineIds,
        candidateCount: candidateCount,
        exact: exact,
        examined: examined,
        plannedByModel: plannedByModel,
        planNote: planNote,
        planMeaning: planMeaning,
        rethought: rethought,
      );
}

/// A match exactly as returned by the model, before validation.
class RawMatch {
  const RawMatch({
    required this.lineId,
    required this.relevanceScore,
    required this.title,
    required this.explanation,
  });

  final int lineId;
  final int relevanceScore;
  final String title;
  final String explanation;
}

/// The structured-output contract (JSON Schema subset understood by both
/// llama.cpp grammar generation and Gemini `responseSchema`).
abstract final class MatchSchema {
  /// [titleMax]/[explanationMax] cap string lengths; the on-device grammar
  /// enforces them, which keeps a small model from running out of tokens
  /// mid-answer (Gemini's schema converter ignores them).
  static Map<String, Object?> schema({int maxItems = 6, int? titleMax, int? explanationMax}) => {
        'type': 'object',
        'properties': {
          'matches': {
            'type': 'array',
            'maxItems': maxItems,
            'items': {
              'type': 'object',
              'properties': {
                'line_id': {'type': 'integer', 'minimum': 1, 'maximum': 64},
                'relevance_score': {'type': 'integer', 'minimum': 0, 'maximum': 100},
                'title': {'type': 'string', 'maxLength': ?titleMax},
                'explanation': {'type': 'string', 'maxLength': ?explanationMax},
              },
              'required': ['line_id', 'relevance_score', 'title', 'explanation'],
              'additionalProperties': false,
            },
          },
        },
        'required': ['matches'],
        'additionalProperties': false,
      };
}
