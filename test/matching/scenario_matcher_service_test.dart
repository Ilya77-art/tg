import 'dart:convert';

import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/matching/match_models.dart';
import 'package:chess_lens/core/matching/scenario_matcher_service.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_llm_provider.dart';
import 'matching_fixtures.dart';

void main() {
  final profiles = evansProfiles();
  final ctx = evansContext();
  const service = ScenarioMatcherService();

  test('valid LLM answer is validated, blended and sorted', () async {
    final llm = FakeLlmProvider(
      jsonResponse: jsonEncode({
        'matches': [
          {'line_id': 1, 'relevance_score': 30, 'title': 'Спокойно', 'explanation': 'Рокировка O-O.'},
          {
            'line_id': 2,
            'relevance_score': 95,
            'title': 'Гамбит Эванса',
            'explanation': 'После 4. b4 Bxb4 5. c3 белые отдают пешку ради центра.',
          },
        ],
      }),
    );
    final out = await service.match(
      query: 'жертва пешки за инициативу',
      context: ctx,
      profiles: profiles,
      provider: llm,
    );
    expect(out.usedFallback, isFalse);
    expect(out.providerName, 'FakeGemini');
    expect(out.matches.first.lineId, 2);
    expect(out.matches.first.source, MatchSource.llm);
    expect(out.matches.first.llmScore, 95);
    expect(out.matches.first.unverifiedMoves, isEmpty);
    // prompt contains the query and the deterministic profiles
    expect(llm.lastUser, contains('жертва пешки за инициативу'));
    expect(llm.lastUser, contains('pawn_sacrifice'));
    expect(llm.lastSchema!['required'], ['matches']);
  });

  test('hallucinated line ids are dropped and invented moves flagged', () async {
    final llm = FakeLlmProvider(
      jsonResponse: jsonEncode({
        'matches': [
          {'line_id': 9, 'relevance_score': 99, 'title': 'Нет такого', 'explanation': '...'},
          {'line_id': 3, 'relevance_score': 90, 'title': 'Атака', 'explanation': 'Bxf7+ и потом Qxh7#.'},
        ],
      }),
    );
    final out = await service.match(query: 'атака на короля', context: ctx, profiles: profiles, provider: llm);
    expect(out.droppedLineIds, [9]);
    expect(out.matches.map((m) => m.lineId), [3]);
    expect(out.matches.single.unverifiedMoves, ['Qxh7']);
  });

  test('invalid JSON falls back to the deterministic ranker', () async {
    final llm = FakeLlmProvider(jsonResponse: 'Извините, не могу.');
    final out = await service.match(query: 'жертва пешки', context: ctx, profiles: profiles, provider: llm);
    expect(out.usedFallback, isTrue);
    expect(out.fallbackReason, contains('JSON'));
    expect(out.matches.first.lineId, 2);
    expect(out.matches.first.source, MatchSource.heuristic);
  });

  test('provider errors fall back with a readable reason', () async {
    final llm = FakeLlmProvider(error: const LlmException(LlmErrorKind.noApiKey, 'API-ключ Gemini не задан'));
    final out = await service.match(query: 'жертва пешки', context: ctx, profiles: profiles, provider: llm);
    expect(out.usedFallback, isTrue);
    expect(out.fallbackReason, 'API-ключ Gemini не задан');
  });

  test('cancellation is propagated, not swallowed', () async {
    final llm = FakeLlmProvider(error: const LlmException(LlmErrorKind.cancelled, 'Запрос отменён'));
    expect(
      () => service.match(query: 'x', context: ctx, profiles: profiles, provider: llm),
      throwsA(isA<LlmException>()),
    );
  });

  test('local provider receives compact, pre-selected candidates', () async {
    final llm = FakeLlmProvider(
      isLocal: true,
      jsonResponse: '{"matches":[{"line_id":2,"relevance_score":80,"title":"t","explanation":"e"}]}',
    );
    const s = ScenarioMatcherService(options: MatcherOptions(localCandidateLimit: 2));
    final out = await s.match(query: 'жертва пешки', context: ctx, profiles: profiles, provider: llm);
    expect(out.candidateCount, 2);
    expect(llm.lastUser, isNot(contains('king_safety'))); // compact profile
    expect(out.matches.single.lineId, 2);
  });

  test('no provider -> heuristic outcome', () async {
    final out = await service.match(query: 'сухой эндшпиль', context: ctx, profiles: profiles);
    expect(out.usedFallback, isTrue);
    expect(out.providerName, ScenarioMatcherService.heuristicProviderName);
  });

  test('detailed explanation uses the provider, then falls back', () async {
    final llm = FakeLlmProvider(textResponse: 'Белые жертвуют пешку 4. b4 ради темпов.');
    final r = await service.explain(
      query: 'гамбит',
      context: ctx,
      line: profiles[1],
      knownSan: profiles[1].sanList.toSet(),
      provider: llm,
    );
    expect(r.fromLlm, isTrue);
    expect(r.unverified, isEmpty);

    llm.error = const LlmException(LlmErrorKind.network, 'нет сети');
    final r2 = await service.explain(
      query: 'гамбит',
      context: ctx,
      line: profiles[1],
      knownSan: profiles[1].sanList.toSet(),
      provider: llm,
    );
    expect(r2.fromLlm, isFalse);
    expect(r2.text, contains('4. b4'));
  });
}
