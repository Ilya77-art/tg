import '../cancel_token.dart';
import '../features/position_features.dart';
import '../llm/llm_provider.dart';
import 'feature_narrator.dart';
import 'heuristic_ranker.dart';
import 'match_models.dart';
import 'prompt_builder.dart';
import 'query_intents.dart';
import 'response_parser.dart';

class MatcherOptions {
  const MatcherOptions({
    this.maxResults = 5,
    this.localCandidateLimit = 6,
    this.minRelevance = 25,
    this.cloudLlmWeight = 0.8,
    this.localLlmWeight = 0.65,
  });

  final int maxResults;

  /// How many heuristic pre-selected lines are sent to the on-device model
  /// (prompt prefill dominates latency on a phone).
  final int localCandidateLimit;

  /// Matches below this final score are dropped.
  final int minRelevance;

  /// Share of the LLM's relevance score in the final score; the rest comes
  /// from the deterministic ranker (grounding).
  final double cloudLlmWeight;
  final double localLlmWeight;
}

/// Turns a natural-language query + engine line profiles into ranked,
/// explained scenarios.
///
/// Pipeline: parse intents → deterministic scores → (local: pre-select
/// candidates) → prompt → provider (Qwen / Gemini) → tolerant JSON parse →
/// validation (unknown line ids dropped, score clamped, hallucinated moves
/// flagged) → blend with deterministic score → sort.
/// Any LLM failure degrades gracefully to the deterministic ranking.
class ScenarioMatcherService {
  const ScenarioMatcherService({this.options = const MatcherOptions()});

  final MatcherOptions options;

  static const heuristicProviderName = 'Детерминированный ранжировщик';

  Future<MatchOutcome> match({
    required String query,
    required PositionContext context,
    required List<LineProfile> profiles,
    LlmProvider? provider,
    CancelToken? cancel,
  }) async {
    final sw = Stopwatch()..start();
    final intents = QueryIntentParser.parse(query);
    final heuristic = HeuristicRanker.rank(intents, profiles);
    final hById = {for (final h in heuristic) h.lineId: h};
    final byId = {for (final p in profiles) p.lineId: p};

    if (profiles.isEmpty) {
      return MatchOutcome(
        query: query,
        matches: const [],
        intents: intents,
        providerName: provider?.name ?? heuristicProviderName,
        usedFallback: provider == null,
        elapsed: sw.elapsed,
      );
    }

    if (provider == null) {
      return _fallback(query, intents, heuristic, byId, sw, null);
    }

    final candidates = provider.isLocal
        ? [
            for (final h in heuristic.take(options.localCandidateLimit)) byId[h.lineId]!,
          ]
        : profiles;
    final prompt = PromptBuilder.ranking(
      query: query,
      context: context,
      lines: candidates,
      maxResults: options.maxResults,
      compact: provider.isLocal,
    );

    List<RawMatch> raw;
    try {
      final text = await provider.generateJson(
        system: prompt.system,
        user: prompt.user,
        schema: MatchSchema.schema(maxItems: options.maxResults + 1),
        maxTokens: provider.isLocal ? 900 : 1600,
        cancel: cancel,
      );
      raw = MatchResponseParser.parse(text);
    } on LlmException catch (e) {
      if (e.kind == LlmErrorKind.cancelled) rethrow;
      return _fallback(query, intents, heuristic, byId, sw, e.message);
    } on FormatException catch (e) {
      return _fallback(query, intents, heuristic, byId, sw, 'Модель вернула некорректный JSON (${e.message})');
    }

    // ---- validation & grounding
    final candidateIds = {for (final c in candidates) c.lineId};
    final knownSan = <String>{for (final p in profiles) ...p.sanList};
    final dropped = <int>[];
    final best = <int, RawMatch>{};
    for (final r in raw) {
      if (!candidateIds.contains(r.lineId)) {
        dropped.add(r.lineId);
        continue;
      }
      final prev = best[r.lineId];
      if (prev == null || r.relevanceScore > prev.relevanceScore) best[r.lineId] = r;
    }

    final w = provider.isLocal ? options.localLlmWeight : options.cloudLlmWeight;
    final matches = <ScenarioMatch>[];
    for (final r in best.values) {
      final p = byId[r.lineId]!;
      final h = hById[r.lineId]!;
      final finalScore = (w * r.relevanceScore + (1 - w) * h.score).round().clamp(0, 100);
      final explanation =
          r.explanation.isEmpty ? FeatureNarrator.explanation(p, maxSentences: 3) : r.explanation;
      matches.add(ScenarioMatch(
        lineId: r.lineId,
        relevanceScore: finalScore,
        llmScore: r.relevanceScore,
        heuristicScore: h.score,
        title: r.title.isEmpty ? FeatureNarrator.title(p, matched: h.matched) : r.title,
        explanation: explanation,
        source: MatchSource.llm,
        unverifiedMoves: SanMentionVerifier.unknownMoves('${r.title} $explanation', knownSan),
        matchedIntents: h.matched,
      ));
    }
    matches.sort(_byScore);
    final filtered = matches.where((m) => m.relevanceScore >= options.minRelevance).take(options.maxResults).toList();

    if (filtered.isEmpty) {
      return _fallback(
        query,
        intents,
        heuristic,
        byId,
        sw,
        raw.isEmpty ? 'Модель не нашла подходящих вариантов' : 'Ответ модели не прошёл проверку',
        dropped: dropped,
      );
    }

    return MatchOutcome(
      query: query,
      matches: filtered,
      intents: intents,
      providerName: provider.name,
      usedFallback: false,
      droppedLineIds: dropped,
      candidateCount: candidates.length,
      elapsed: sw.elapsed,
    );
  }

  MatchOutcome _fallback(
    String query,
    List<QueryIntent> intents,
    List<HeuristicResult> heuristic,
    Map<int, LineProfile> byId,
    Stopwatch sw,
    String? reason, {
    List<int> dropped = const [],
  }) {
    final matches = <ScenarioMatch>[
      for (final h in heuristic.take(options.maxResults))
        if (h.score >= options.minRelevance || intents.isEmpty)
          ScenarioMatch(
            lineId: h.lineId,
            relevanceScore: h.score,
            heuristicScore: h.score,
            title: FeatureNarrator.title(byId[h.lineId]!, matched: h.matched),
            explanation: FeatureNarrator.explanation(byId[h.lineId]!, maxSentences: 3),
            source: MatchSource.heuristic,
            matchedIntents: h.matched,
          ),
    ];
    return MatchOutcome(
      query: query,
      matches: matches,
      intents: intents,
      providerName: heuristicProviderName,
      usedFallback: true,
      fallbackReason: reason,
      droppedLineIds: dropped,
      candidateCount: byId.length,
      elapsed: sw.elapsed,
    );
  }

  /// Detailed 4–6 sentence explanation for one line. Falls back to the
  /// template narrator when the provider is unavailable.
  Future<({String text, bool fromLlm, List<String> unverified})> explain({
    required String query,
    required PositionContext context,
    required LineProfile line,
    required Set<String> knownSan,
    LlmProvider? provider,
    CancelToken? cancel,
  }) async {
    if (provider != null) {
      try {
        final prompt = PromptBuilder.explanation(
          query: query,
          context: context,
          line: line,
          compact: provider.isLocal,
        );
        final text = (await provider.generateText(
          system: prompt.system,
          user: prompt.user,
          maxTokens: provider.isLocal ? 450 : 800,
          cancel: cancel,
        ))
            .trim();
        if (text.isNotEmpty) {
          return (
            text: text,
            fromLlm: true,
            unverified: SanMentionVerifier.unknownMoves(text, knownSan),
          );
        }
      } on LlmException catch (e) {
        if (e.kind == LlmErrorKind.cancelled) rethrow;
      }
    }
    return (text: FeatureNarrator.explanation(line, maxSentences: 6), fromLlm: false, unverified: const <String>[]);
  }

  static int _byScore(ScenarioMatch a, ScenarioMatch b) {
    final c = b.relevanceScore.compareTo(a.relevanceScore);
    return c != 0 ? c : a.lineId.compareTo(b.lineId);
  }
}
