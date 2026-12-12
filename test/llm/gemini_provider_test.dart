import 'dart:convert';

import 'package:chess_lens/core/llm/gemini_provider.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/matching/match_models.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

http.Response _ok(String text, {bool withThought = false}) => http.Response(
      jsonEncode({
        'candidates': [
          {
            'content': {
              'parts': [
                if (withThought) {'text': 'thinking...', 'thought': true},
                {'text': text},
              ],
            },
            'finishReason': 'STOP',
          },
        ],
      }),
      200,
      headers: {'content-type': 'application/json; charset=utf-8'},
    );

void main() {
  test('request format: header key, schema, json mime type, thinking off', () async {
    late http.Request captured;
    final client = MockClient((req) async {
      captured = req;
      return _ok('{"matches":[]}', withThought: true);
    });
    final p = GeminiProvider(apiKey: () async => 'test-key', client: client);
    final out = await p.generateJson(system: 'sys', user: 'usr', schema: MatchSchema.schema());

    expect(out, '{"matches":[]}');
    expect(captured.url.toString(),
        'https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent');
    expect(captured.url.queryParameters, isEmpty, reason: 'key must not be in the URL');
    expect(captured.headers['x-goog-api-key'], 'test-key');
    final body = jsonDecode(captured.body) as Map<String, dynamic>;
    expect(body['systemInstruction']['parts'][0]['text'], 'sys');
    expect(body['contents'][0]['parts'][0]['text'], 'usr');
    final gc = body['generationConfig'] as Map<String, dynamic>;
    expect(gc['responseMimeType'], 'application/json');
    expect(gc['thinkingConfig'], {'thinkingBudget': 0});
    final schema = gc['responseSchema'] as Map<String, dynamic>;
    expect(schema['type'], 'OBJECT');
    final item = schema['properties']['matches']['items'] as Map<String, dynamic>;
    expect(item['properties']['line_id']['type'], 'INTEGER');
    expect(item['propertyOrdering'], ['line_id', 'relevance_score', 'title', 'explanation']);
    expect(item.containsKey('additionalProperties'), isFalse);
  });

  test('missing key -> noApiKey without any request', () async {
    var calls = 0;
    final p = GeminiProvider(
      apiKey: () async => null,
      client: MockClient((_) async {
        calls++;
        return _ok('x');
      }),
    );
    expect((await p.status()).readiness, LlmReadiness.needsApiKey);
    await expectLater(
      p.generateText(system: 's', user: 'u'),
      throwsA(isA<LlmException>().having((e) => e.kind, 'kind', LlmErrorKind.noApiKey)),
    );
    expect(calls, 0);
  });

  test('invalid key is mapped to invalidApiKey', () async {
    final p = GeminiProvider(
      apiKey: () async => 'bad',
      client: MockClient((_) async => http.Response(
            jsonEncode({
              'error': {
                'code': 400,
                'message': 'API key not valid. Please pass a valid API key.',
                'details': [
                  {'reason': 'API_KEY_INVALID'},
                ],
              },
            }),
            400,
          )),
    );
    await expectLater(
      p.generateText(system: 's', user: 'u'),
      throwsA(isA<LlmException>().having((e) => e.kind, 'kind', LlmErrorKind.invalidApiKey)),
    );
    expect(await p.verifyKey('bad'), 'Неверный API-ключ Gemini');
  });

  test('429 is retried, then succeeds', () async {
    var n = 0;
    final p = GeminiProvider(
      apiKey: () async => 'k',
      retryDelay: Duration.zero,
      client: MockClient((_) async => ++n < 2 ? http.Response('{}', 429) : _ok('готово')),
    );
    expect(await p.generateText(system: 's', user: 'u'), 'готово');
    expect(n, 2);
  });

  test('persistent 429 -> rateLimited', () async {
    final p = GeminiProvider(
      apiKey: () async => 'k',
      retryDelay: Duration.zero,
      client: MockClient((_) async => http.Response('{}', 429)),
    );
    await expectLater(
      p.generateText(system: 's', user: 'u'),
      throwsA(isA<LlmException>().having((e) => e.kind, 'kind', LlmErrorKind.rateLimited)),
    );
  });

  test('safety block is reported', () async {
    final p = GeminiProvider(
      apiKey: () async => 'k',
      client: MockClient((_) async => http.Response(
            jsonEncode({
              'candidates': [
                {'content': {'parts': []}, 'finishReason': 'SAFETY'},
              ],
            }),
            200,
          )),
    );
    await expectLater(
      p.generateText(system: 's', user: 'u'),
      throwsA(isA<LlmException>().having((e) => e.kind, 'kind', LlmErrorKind.blocked)),
    );
  });

  test('pro models keep thinking enabled', () async {
    late http.Request captured;
    final p = GeminiProvider(
      apiKey: () async => 'k',
      model: 'gemini-2.5-pro',
      client: MockClient((req) async {
        captured = req;
        return _ok('ok');
      }),
    );
    await p.generateText(system: 's', user: 'u');
    final gc = (jsonDecode(captured.body) as Map<String, dynamic>)['generationConfig'] as Map<String, dynamic>;
    expect(gc.containsKey('thinkingConfig'), isFalse);
  });

  test(
    'function calling: declarations, mode ANY, the call parsed; a rejected call goes back with its signature',
    () async {
      final bodies = <Map<String, dynamic>>[];
      final client = MockClient((req) async {
        bodies.add(jsonDecode(req.body) as Map<String, dynamic>);
        expect(req.url.queryParameters, isEmpty, reason: 'key must not be in the URL');
        expect(req.headers['x-goog-api-key'], 'test-key');
        return http.Response(
          jsonEncode({
            'candidates': [
              {
                'content': {
                  'role': 'model',
                  'parts': [
                    {
                      'functionCall': {
                        'name': 'why_not',
                        'args': {'move': bodies.length == 1 ? 'Bxh7+' : 'Bxf7+'},
                      },
                      'thoughtSignature': 'sig${bodies.length}',
                    },
                  ],
                },
                'finishReason': 'STOP',
              },
            ],
          }),
          200,
          headers: {'content-type': 'application/json; charset=utf-8'},
        );
      });
      final p = GeminiProvider(apiKey: () async => 'test-key', client: client);
      const tools = [
        LlmTool(name: 'find_lines', description: 'Search lines.'),
        LlmTool(
          name: 'why_not',
          description: 'Refute a move.',
          parameters: {
            'type': 'object',
            'properties': {
              'move': {'type': 'string'},
            },
            'required': ['move'],
          },
        ),
      ];
      final first = await p.callTool(system: 'sys', user: 'usr', tools: tools);
      expect(first.name, 'why_not');
      expect(first.args, {'move': 'Bxh7+'});
      final b = bodies.single;
      final decl = b['tools'][0]['functionDeclarations'] as List;
      expect(decl[0], {'name': 'find_lines', 'description': 'Search lines.'});
      expect(decl[1]['parameters']['type'], 'OBJECT');
      expect(decl[1]['parameters']['properties']['move']['type'], 'STRING');
      expect(b['toolConfig'], {
        'functionCallingConfig': {
          'mode': 'ANY',
          'allowedFunctionNames': ['find_lines', 'why_not'],
        },
      });
      expect(b['generationConfig']['thinkingConfig'], {'thinkingBudget': 0});

      final second = await p.callTool(
        system: 'sys',
        user: 'usr',
        tools: tools,
        turns: [
          LlmToolTurn(first, {'error': 'Хода «Bxh7+» в этой позиции нет.'}),
        ],
      );
      expect(second.args, {'move': 'Bxf7+'});
      final contents = bodies[1]['contents'] as List;
      expect(contents, hasLength(3));
      expect(contents[1]['role'], 'model');
      expect(contents[1]['parts'][0]['thoughtSignature'], 'sig1', reason: 'the call goes back verbatim');
      expect(contents[2]['parts'][0]['functionResponse'], {
        'name': 'why_not',
        'response': {'error': 'Хода «Bxh7+» в этой позиции нет.'},
      });
    },
  );

  test('function calling: a text answer instead of a call is an error', () async {
    final p = GeminiProvider(apiKey: () async => 'k', client: MockClient((_) async => _ok('Я думаю, планы.')));
    await expectLater(
      p.callTool(
        system: 's',
        user: 'u',
        tools: const [LlmTool(name: 'compare_plans', description: 'Plans.')],
      ),
      throwsA(isA<LlmException>().having((e) => e.kind, 'kind', LlmErrorKind.badResponse)),
    );
  });

  test('the reasoning model thinks: no zero budget, room for the thoughts', () async {
    late http.Request captured;
    final p = GeminiProvider(
      apiKey: () async => 'k',
      thinking: true,
      client: MockClient((req) async {
        captured = req;
        return _ok('Ответ.', withThought: true);
      }),
    );
    expect(p.name, 'Gemini · gemini-2.5-flash (рассуждает)');
    expect(await p.generateText(system: 's', user: 'u', maxTokens: 400), 'Ответ.');
    final gc = (jsonDecode(captured.body) as Map<String, dynamic>)['generationConfig'] as Map<String, dynamic>;
    expect(gc.containsKey('thinkingConfig'), isFalse);
    expect(gc['maxOutputTokens'], 400 + 4096);
  });
}
