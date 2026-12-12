import '../cancel_token.dart';
import '../features/position_features.dart';
import '../llm/llm_provider.dart';
import 'claim_checker.dart';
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
    this.localMaxResults = 3,
    this.minRelevance = 25,
    this.cloudLlmWeight = 0.8,
    this.localLlmWeight = 0.5,
    this.strongHeuristic = 60,
  });

  final int maxResults;

  /// How many heuristic pre-selected lines are sent to the on-device model
  /// (prompt prefill dominates latency on a phone).
  final int localCandidateLimit;

  /// How many matches the on-device model is asked to write (each costs
  /// ~150 tokens of Russian text); the list is topped up from the
  /// deterministic ranking.
  final int localMaxResults;

  /// Matches below this final score are dropped.
  final int minRelevance;

  /// Share of the LLM's relevance score in the final score; the rest comes
  /// from the deterministic ranker (grounding).
  final double cloudLlmWeight;
  final double localLlmWeight;

  /// Deterministic score from which a line the model did not pick is still
  /// shown (as a "по признакам" result).
  final int strongHeuristic;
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
    List<QueryIntent>? intents,
  }) async {
    final sw = Stopwatch()..start();
    intents ??= QueryIntentParser.parse(query);
    // Filter before all paths, including fallback, LLM preselection and top-up.
    profiles = [for (final p in profiles) if (HeuristicRanker.allowed(intents, p)) p];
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
    final llmMax = provider.isLocal ? options.localMaxResults : options.maxResults;
    final prompt = PromptBuilder.ranking(
      query: query,
      context: context,
      lines: candidates,
      maxResults: llmMax,
      compact: provider.isLocal,
    );

    List<RawMatch> raw;
    try {
      final text = await provider.generateJson(
        system: prompt.system,
        user: prompt.user,
        schema: provider.isLocal
            ? MatchSchema.schema(maxItems: llmMax, titleMax: 70, explanationMax: 300)
            : MatchSchema.schema(maxItems: llmMax + 1),
        maxTokens: provider.isLocal ? 1400 : 1600,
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
    final seenTitles = <String>{};
    final seenExplanations = <String>{};
    String norm(String t) => t.toLowerCase().replaceAll(RegExp(r'[^a-zа-яё0-9]'), '');
    final ordered = best.values.toList()..sort((a, b) => b.relevanceScore.compareTo(a.relevanceScore));
    for (final r in ordered) {
      final p = byId[r.lineId]!;
      final h = hById[r.lineId]!;
      var finalScore = (w * r.relevanceScore + (1 - w) * h.score).round().clamp(0, 100);
      // A small local model sometimes rates a line highly that plainly lacks
      // what was asked for (a quiet castling line for "жертва пешки"); when
      // the recognised intents are clearly not met, its vote is capped.
      if (intents.isNotEmpty && h.score < 40) {
        finalScore = finalScore.clamp(0, h.score + 20);
      }
      // A positive requirement cannot be satisfied by adhering to a ban
      // alone. Do not let a confident model displace a verified result.
      if (intents.any((i) => !i.negated && i.weight >= 0.7) &&
          !h.matched.any((i) => !i.negated && i.weight >= 0.7)) {
        finalScore = finalScore.clamp(0, 35);
      }
      final lineSan = p.sanList.toSet();

      // Text from the model is kept only if it says something of its own
      // (small models echo the query or emit "...") and, for the local
      // model, only mentions moves of this very line; otherwise the
      // deterministic, grounded narration is shown instead.
      final titleOk = _usableText(r.title, query, minLetters: 4) &&
          !(provider.isLocal && ClaimChecker.contradictions(r.title, p).isNotEmpty);
      var title = titleOk ? r.title : FeatureNarrator.title(p, matched: h.matched);
      // Several lines under one generic title ("Атака на короля" ×3) are
      // told apart by their first move.
      if (!seenTitles.add(norm(title))) {
        final first = p.movesSan.split(' ').take(2).join(' ');
        if (!title.contains(p.sanList.first)) title = '$title: $first';
      }
      var explanation = r.explanation;
      final lineNumbered = SanMentionVerifier.numbered(p.movesSan);
      var unverified =
          SanMentionVerifier.unknownMoves('${r.title} ${r.explanation}', lineSan, numbered: lineNumbered);
      // The same sentence pasted under different lines says nothing about
      // any of them.
      final repeated = !seenExplanations.add(norm(explanation));
      // For the local model, claims the features contradict ("жертва",
      // "атака на короля" in a quiet endgame) or garbled notation ("40e5")
      // mean the text cannot be trusted.
      final untrustworthy = provider.isLocal &&
          (unverified.isNotEmpty ||
              ClaimChecker.contradictions(explanation, p).isNotEmpty ||
              ClaimChecker.hasMalformedNotation(explanation));
      if (repeated || untrustworthy || !_usableText(explanation, query, minLetters: 12)) {
        explanation = FeatureNarrator.explanation(p, maxSentences: 3);
        unverified = SanMentionVerifier.unknownMoves(title, lineSan, numbered: lineNumbered);
      }
      matches.add(ScenarioMatch(
        lineId: r.lineId,
        relevanceScore: finalScore,
        llmScore: r.relevanceScore,
        heuristicScore: h.score,
        title: title,
        explanation: explanation,
        source: MatchSource.llm,
        unverifiedMoves: unverified,
        matchedIntents: h.matched,
      ));
    }

    // Lines that clearly match the recognised intents but were left out by
    // the model stay visible (marked as "по признакам"): the model's silence
    // is weak evidence, especially for a small local model.
    if (intents.isNotEmpty) {
      final factor = provider.isLocal ? 0.8 : 0.6;
      for (final h in heuristic) {
        if (h.score < options.strongHeuristic || best.containsKey(h.lineId)) continue;
        final p = byId[h.lineId]!;
        matches.add(ScenarioMatch(
          lineId: h.lineId,
          relevanceScore: (h.score * factor).round(),
          heuristicScore: h.score,
          title: FeatureNarrator.title(p, matched: h.matched),
          explanation: FeatureNarrator.explanation(p, maxSentences: 3),
          source: MatchSource.heuristic,
          matchedIntents: h.matched,
        ));
      }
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
        if (_usableText(text, query, minLetters: 40)) {
          return (
            text: text,
            fromLlm: true,
            unverified: SanMentionVerifier.unknownMoves(
              text,
              line.sanList.toSet(),
              numbered: SanMentionVerifier.numbered(line.movesSan),
            ),
          );
        }
      } on LlmException catch (e) {
        if (e.kind == LlmErrorKind.cancelled) rethrow;
      }
    }
    return (text: FeatureNarrator.explanation(line, maxSentences: 6), fromLlm: false, unverified: const <String>[]);
  }

  /// Whether model-written [text] carries content of its own: enough
  /// letters (not "..." or a bare move) and not just the query echoed back.
  static bool _usableText(String text, String query, {required int minLetters}) {
    String norm(String s) => s.toLowerCase().replaceAll(RegExp(r'[^a-zа-яё0-9]'), '');
    final letters = RegExp(r'[a-zA-Zа-яА-ЯёЁ]').allMatches(text).length;
    if (letters < minLetters) return false;
    // Qwen sometimes slips into Chinese; the app speaks Russian.
    if (RegExp(r'[\u3040-\u30ff\u3400-\u9fff\uac00-\ud7af]').hasMatch(text)) return false;
    final t = norm(text);
    return t.isNotEmpty && t != norm(query);
  }

  static int _byScore(ScenarioMatch a, ScenarioMatch b) {
    final c = b.relevanceScore.compareTo(a.relevanceScore);
    return c != 0 ? c : a.lineId.compareTo(b.lineId);
  }
}
