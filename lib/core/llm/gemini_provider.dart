import 'dart:async';
import 'dart:convert';
import 'dart:io' show SocketException;

import 'package:http/http.dart' as http;

import '../cancel_token.dart';
import 'llm_provider.dart';

/// Gemini API (Google AI Studio key) over plain REST.
///
/// * the key is read from secure storage on every call and sent in the
///   `x-goog-api-key` header (never in the URL, so it does not end up in
///   proxy/server logs);
/// * structured output uses `responseMimeType: application/json` +
///   `responseSchema`;
/// * 429/5xx are retried with backoff;
/// * [callTool] uses native function calling (mode ANY: the model must
///   call one of the tools).
class GeminiProvider implements ToolCallingProvider {
  GeminiProvider({
    required this.apiKey,
    this.model = defaultModel,
    this.thinking = false,
    http.Client? client,
    this.timeout = const Duration(seconds: 60),
    this.baseUrl = 'https://generativelanguage.googleapis.com/v1beta',
    this.maxRetries = 2,
    this.retryDelay = const Duration(seconds: 1),
  }) : _client = client ?? http.Client();

  /// The fast model: reads the request, picks the tool, ranks the lines.
  static const defaultModel = 'gemini-2.5-flash';

  /// The reasoning model (thinking on): writes the answer over the cards.
  /// Flash with thinking works on a free key; Pro thinks deeper.
  static const defaultReasoningModel = 'gemini-2.5-flash';
  static const knownModels = [
    'gemini-2.5-flash',
    'gemini-2.5-flash-lite',
    'gemini-2.5-pro',
  ];

  /// Reads the key from secure storage (never cached in memory here).
  final Future<String?> Function() apiKey;
  final http.Client _client;
  final String model;

  /// The reasoning model: Flash thinks before it answers (Pro always does).
  final bool thinking;
  final Duration timeout;
  final String baseUrl;
  final int maxRetries;
  final Duration retryDelay;

  @override
  String get name => 'Gemini · $model${thinking && model.contains('flash') ? ' (рассуждает)' : ''}';

  @override
  bool get isLocal => false;

  @override
  Future<LlmStatus> status() async {
    final key = await apiKey();
    if (key == null || key.trim().isEmpty) {
      return const LlmStatus(LlmReadiness.needsApiKey, 'Добавьте API-ключ Gemini в настройках');
    }
    return const LlmStatus(LlmReadiness.ready);
  }

  /// Checks a key by fetching the model metadata. Returns `null` on success
  /// or a user-facing error message.
  Future<String?> verifyKey(String key) async {
    try {
      final r = await _client
          .get(Uri.parse('$baseUrl/models/$model'), headers: {'x-goog-api-key': key.trim()})
          .timeout(const Duration(seconds: 20));
      if (r.statusCode == 200) return null;
      return _errorFor(r.statusCode, r.body).message;
    } on TimeoutException {
      return 'Сервер Gemini не ответил вовремя';
    } on SocketException {
      return 'Нет подключения к интернету';
    } on http.ClientException catch (e) {
      return 'Сетевая ошибка: ${e.message}';
    }
  }

  @override
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  }) {
    return _generate(
      system: system,
      user: user,
      cancel: cancel,
      generationConfig: {
        'temperature': 0.2,
        'maxOutputTokens': maxTokens,
        'responseMimeType': 'application/json',
        'responseSchema': toGeminiSchema(schema),
        ..._thinkingConfig(),
      },
    );
  }

  @override
  Future<String> generateText({
    required String system,
    required String user,
    int maxTokens = 700,
    CancelToken? cancel,
  }) {
    return _generate(
      system: system,
      user: user,
      cancel: cancel,
      generationConfig: {
        'temperature': 0.4,
        // Thinking tokens count towards the limit.
        'maxOutputTokens': thinking || !model.contains('flash') ? maxTokens + 4096 : maxTokens,
        ..._thinkingConfig(),
      },
    );
  }

  /// 2.5 Flash models think by default and thinking tokens count towards
  /// `maxOutputTokens`; ranking does not need it, so it is switched off for
  /// latency and cost. Pro models cannot disable thinking.
  Map<String, Object?> _thinkingConfig() => model.contains('flash') && !thinking
      ? {
          'thinkingConfig': {'thinkingBudget': 0},
        }
      : const {};

  @override
  Future<LlmToolCall> callTool({
    required String system,
    required String user,
    required List<LlmTool> tools,
    List<LlmToolTurn> turns = const [],
    CancelToken? cancel,
  }) async {
    final body = await _post({
      'systemInstruction': {
        'parts': [
          {'text': system},
        ],
      },
      'contents': [
        {
          'role': 'user',
          'parts': [
            {'text': user},
          ],
        },
        for (final t in turns) ...[
          {
            'role': 'model',
            'parts': [
              t.call.raw ??
                  {
                    'functionCall': {'name': t.call.name, 'args': t.call.args},
                  },
            ],
          },
          {
            'role': 'user',
            'parts': [
              {
                'functionResponse': {'name': t.call.name, 'response': t.response},
              },
            ],
          },
        ],
      ],
      'tools': [
        {
          'functionDeclarations': [
            for (final t in tools)
              {
                'name': t.name,
                'description': t.description,
                if (t.parameters != null) 'parameters': toGeminiSchema(t.parameters!),
              },
          ],
        },
      ],
      'toolConfig': {
        'functionCallingConfig': {
          'mode': 'ANY',
          'allowedFunctionNames': [for (final t in tools) t.name],
        },
      },
      'generationConfig': {'temperature': 0, ..._thinkingConfig()},
    }, cancel);
    return _extractCall(body);
  }

  Future<String> _generate({
    required String system,
    required String user,
    required Map<String, Object?> generationConfig,
    CancelToken? cancel,
  }) async {
    final body = await _post({
      'systemInstruction': {
        'parts': [
          {'text': system},
        ],
      },
      'contents': [
        {
          'role': 'user',
          'parts': [
            {'text': user},
          ],
        },
      ],
      'generationConfig': generationConfig,
    }, cancel);
    return _extractText(body);
  }

  /// POSTs [request] to `generateContent`; returns the body of a 200.
  Future<String> _post(Map<String, Object?> request, CancelToken? cancel) async {
    final key = await apiKey();
    if (key == null || key.trim().isEmpty) {
      throw const LlmException(LlmErrorKind.noApiKey, 'API-ключ Gemini не задан');
    }
    final body = jsonEncode(request);
    final uri = Uri.parse('$baseUrl/models/$model:generateContent');

    var attempt = 0;
    while (true) {
      if (cancel?.isCancelled ?? false) {
        throw const LlmException(LlmErrorKind.cancelled, 'Запрос отменён');
      }
      http.Response r;
      try {
        r = await _client
            .post(uri,
                headers: {
                  'content-type': 'application/json',
                  'x-goog-api-key': key.trim(),
                },
                body: body)
            .timeout(timeout);
      } on TimeoutException {
        throw const LlmException(LlmErrorKind.timeout, 'Gemini не ответил за отведённое время');
      } on SocketException {
        throw const LlmException(LlmErrorKind.network, 'Нет подключения к интернету');
      } on http.ClientException catch (e) {
        throw LlmException(LlmErrorKind.network, 'Сетевая ошибка: ${e.message}');
      }
      if (cancel?.isCancelled ?? false) {
        throw const LlmException(LlmErrorKind.cancelled, 'Запрос отменён');
      }

      if (r.statusCode == 200) return r.body;

      final retryable = r.statusCode == 429 || r.statusCode >= 500;
      if (retryable && attempt < maxRetries) {
        attempt++;
        await Future<void>.delayed(retryDelay * (attempt * attempt));
        continue;
      }
      throw _errorFor(r.statusCode, r.body);
    }
  }

  static LlmToolCall _extractCall(String body) {
    final Map<String, Object?> json;
    try {
      json = jsonDecode(body) as Map<String, Object?>;
    } catch (_) {
      throw const LlmException(LlmErrorKind.badResponse, 'Некорректный ответ Gemini');
    }
    final feedback = json['promptFeedback'] as Map<String, Object?>?;
    if (feedback?['blockReason'] != null) {
      throw LlmException(LlmErrorKind.blocked, 'Запрос заблокирован Gemini: ${feedback!['blockReason']}');
    }
    final c = (json['candidates'] as List?)?.whereType<Map<String, Object?>>().firstOrNull;
    final parts = ((c?['content'] as Map<String, Object?>?)?['parts'] as List?) ?? const [];
    for (final p in parts.whereType<Map<String, Object?>>()) {
      final call = p['functionCall'];
      if (call is Map<String, Object?> && call['name'] is String) {
        final args = call['args'];
        return LlmToolCall(
          call['name']! as String,
          args is Map<String, Object?> ? args : const {},
          raw: p,
        );
      }
    }
    throw const LlmException(LlmErrorKind.badResponse, 'Gemini не выбрал инструмент');
  }

  static String _extractText(String body) {
    final Map<String, Object?> json;
    try {
      json = jsonDecode(body) as Map<String, Object?>;
    } catch (_) {
      throw const LlmException(LlmErrorKind.badResponse, 'Некорректный ответ Gemini');
    }
    final feedback = json['promptFeedback'] as Map<String, Object?>?;
    if (feedback?['blockReason'] != null) {
      throw LlmException(LlmErrorKind.blocked, 'Запрос заблокирован Gemini: ${feedback!['blockReason']}');
    }
    final candidates = json['candidates'] as List?;
    if (candidates == null || candidates.isEmpty) {
      throw const LlmException(LlmErrorKind.badResponse, 'Gemini вернул пустой ответ');
    }
    final c = candidates.first as Map<String, Object?>;
    final finish = c['finishReason'] as String?;
    final parts = ((c['content'] as Map<String, Object?>?)?['parts'] as List?) ?? const [];
    final text = parts
        .whereType<Map<String, Object?>>()
        .where((p) => p['thought'] != true)
        .map((p) => p['text'])
        .whereType<String>()
        .join();
    if (text.trim().isEmpty) {
      if (finish == 'SAFETY' || finish == 'RECITATION' || finish == 'PROHIBITED_CONTENT') {
        throw LlmException(LlmErrorKind.blocked, 'Ответ отфильтрован Gemini ($finish)');
      }
      if (finish == 'MAX_TOKENS') {
        throw const LlmException(LlmErrorKind.badResponse, 'Ответ Gemini обрезан по лимиту токенов');
      }
      throw const LlmException(LlmErrorKind.badResponse, 'Gemini вернул пустой ответ');
    }
    return text;
  }

  static LlmException _errorFor(int status, String body) {
    String? apiMessage;
    String? reason;
    try {
      final err = (jsonDecode(body) as Map<String, Object?>)['error'] as Map<String, Object?>?;
      apiMessage = err?['message'] as String?;
      final details = err?['details'] as List?;
      reason = details
          ?.whereType<Map<String, Object?>>()
          .map((d) => d['reason'])
          .whereType<String>()
          .firstOrNull;
    } catch (_) {}
    if (reason == 'API_KEY_INVALID' || status == 401 || (status == 400 && (apiMessage ?? '').contains('API key'))) {
      return const LlmException(LlmErrorKind.invalidApiKey, 'Неверный API-ключ Gemini');
    }
    if (status == 403) {
      return LlmException(LlmErrorKind.invalidApiKey, 'Доступ запрещён: ${apiMessage ?? 'проверьте ключ и регион'}');
    }
    if (status == 429) {
      return const LlmException(LlmErrorKind.rateLimited, 'Превышен лимит запросов Gemini, попробуйте позже');
    }
    if (status == 404) {
      return LlmException(LlmErrorKind.badResponse, 'Модель не найдена: ${apiMessage ?? ''}'.trim());
    }
    if (status >= 500) {
      return LlmException(LlmErrorKind.network, 'Сервис Gemini временно недоступен ($status)');
    }
    return LlmException(LlmErrorKind.unknown, 'Ошибка Gemini ($status): ${apiMessage ?? body}');
  }

  /// Converts a JSON Schema subset to Gemini's OpenAPI-style `responseSchema`.
  static Map<String, Object?> toGeminiSchema(Map<String, Object?> s) {
    final out = <String, Object?>{};
    final type = s['type'];
    if (type is String) out['type'] = type.toUpperCase();
    for (final k in const ['description', 'enum', 'minimum', 'maximum', 'minItems', 'maxItems', 'required', 'format']) {
      if (s.containsKey(k)) out[k] = s[k];
    }
    final props = s['properties'];
    if (props is Map<String, Object?>) {
      out['properties'] = {
        for (final e in props.entries) e.key: toGeminiSchema(e.value! as Map<String, Object?>),
      };
      out['propertyOrdering'] = props.keys.toList();
    }
    final items = s['items'];
    if (items is Map<String, Object?>) out['items'] = toGeminiSchema(items);
    return out;
  }

  @override
  Future<void> dispose() async => _client.close();
}
