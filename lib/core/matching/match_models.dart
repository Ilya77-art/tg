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
}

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
  });

  final String query;
  final List<ScenarioMatch> matches;
  final List<QueryIntent> intents;

  /// `Gemini · gemini-2.5-flash`, `Qwen2.5-1.5B-Instruct · локально`,
  /// or `Детерминированный ранжировщик`.
  final String providerName;
  final bool usedFallback;
  final String? fallbackReason;

  /// line_ids returned by the LLM that do not exist (hallucinated) and were
  /// discarded.
  final List<int> droppedLineIds;
  final int candidateCount;
  final Duration elapsed;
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
