// Where a search used to wait for nothing, measured with the REAL Stockfish:
//
// * the engine's own best lines are computed while the model reads the
//   query (they do not depend on each other), and then the root moves the
//   rules ask for;
// * a search started while the position is being analysed takes that
//   analysis over instead of starting Stockfish again;
// * the on-device model loads what it has read of a long system prompt
//   from a file instead of reading it again after another task.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e/search_speed_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:async';
import 'dart:io';

import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/engine_presets.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/local_qwen_provider.dart';
import 'package:chess_lens/core/llm/qwen_model_catalog.dart';
import 'package:chess_lens/core/matching/prompt_builder.dart';
import 'package:chess_lens/core/search/search_plan.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/search/targeted_search.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter_test/flutter_test.dart';

import '../matching/fake_llm_provider.dart';
import '../matching/matching_fixtures.dart';
import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];
final _gguf = Platform.environment['QWEN_GGUF'];
final _spec = QwenModelSpec.byName(Platform.environment['QWEN_SPEC']) ?? QwenModelSpec.qwen3_4b;

// ignore: avoid_print
void _log(Object o) => print(o);

/// A cloud model that takes [delay] to read the query.
class _SlowCloud extends FakeLlmProvider {
  _SlowCloud(this.delay) : super(jsonResponse: '{"meaning":"","avoid":"","file":"","candidate_moves":[]}');

  final Duration delay;

  @override
  Future<String> generateJson({
    required String system,
    required String user,
    required Map<String, Object?> schema,
    int maxTokens = 1200,
    CancelToken? cancel,
  }) async {
    await Future<void>.delayed(delay);
    return super.generateJson(system: system, user: user, schema: schema, maxTokens: maxTokens, cancel: cancel);
  }
}

Future<int> _targeted({required bool overlap, LlmProvider? provider, bool speculate = true, bool cached = false}) async {
  final engine = StockfishService(ProcessUciTransport(_stockfish!));
  const cfg = EngineConfig(threads: 1, hashMb: 64, multiPv: 4, depth: 18);
  const x = PositionFeatureExtractor();
  final search = TargetedSearch(
    analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
    extract: (lines, best) async => [
      for (var i = 0; i < lines.length; i++) x.extract(lines[i], bestScore: best, rank: i + 1),
    ],
    config: cfg,
    rethink: false,
    overlapBaseline: overlap,
    speculate: speculate,
  );
  // The position analysed before the query, as usual in the app.
  final before = cached ? await engine.analyse(evansFen, cfg) : null;
  final sw = Stopwatch()..start();
  final stages = <String>[];
  TargetedStage? last;
  final r = await search.run(
    onProgress: (f, stage) {
      if (stage == last) return;
      last = stage;
      stages.add('${stage.name} ${sw.elapsedMilliseconds}');
    },
    query: 'жертва фигуры',
    fen: evansFen,
    context: x.context(evansFen),
    provider: provider ?? _SlowCloud(const Duration(seconds: 3)),
    baseline: (onFraction) async {
      final a = before ?? await engine.analyse(
        evansFen,
        cfg,
        onProgress: (p) {
          final d = p.targetDepth;
          if (d != null && d > 0) onFraction(p.depth / d);
        },
      );
      return LineValidator.validateAll(startFen: evansFen, lines: a.lines);
    },
  );
  final ms = sw.elapsedMilliseconds;
  _log('  overlap=$overlap speculate=$speculate cached=$cached: ${stages.join(', ')}, done $ms');
  expect(r.examined, contains('Bxf7+'));
  await engine.dispose();
  return ms;
}

Future<AnalysisController> _controller() async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setLlmMode(LlmMode.off);
  await settings.setPreset(EnginePreset.custom);
  await settings.setCustom(multiPv: 4, depth: 20, threads: 1, hashMb: 64);
  await settings.setEngineEnabled(false);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  final llm = LlmRegistry(settings: settings, keyStore: MemoryKeyStore(), models: models);
  final engine = StockfishService(ProcessUciTransport(_stockfish!));
  return AnalysisController(engine: engine, settings: settings, llm: llm, runner: inlineRunner);
}

/// Analyses the position for [head] first, then searches; [restart] does
/// what the app did before: stop that analysis and let the search start
/// Stockfish again (its hash still warm).
Future<int> _searchDuringAnalysis({required bool restart, required Duration head}) async {
  final c = await _controller();
  expect(c.loadFen(evansFen), isNull);
  unawaited(c.analyse());
  await Future<void>.delayed(head);
  if (restart) c.stopAnalysis();
  final sw = Stopwatch()..start();
  await c.search('жертва фигуры');
  final ms = sw.elapsedMilliseconds;
  expect(c.searchError, isNull);
  expect(c.outcome!.examined, contains('Bxf7+'));
  c.dispose();
  return ms;
}

void main() {
  final skip = _stockfish == null ? 'set STOCKFISH_PATH to run' : false;
  const timeout = Timeout(Duration(minutes: 5));

  test('the best lines are computed while the model reads the query', () async {
    final before = await _targeted(overlap: false);
    final after = await _targeted(overlap: true);
    _log('model reads the query for 3 s, depth 18: one after the other $before ms, together $after ms');
    expect(after, lessThan(before));
  }, skip: skip, timeout: timeout);

  test('Stockfish looks at the moves the rules ask for while the model reads the query', () async {
    for (final cached in [false, true]) {
      final before = await _targeted(overlap: true, speculate: false, cached: cached);
      final after = await _targeted(overlap: true, cached: cached);
      _log('model reads the query for 3 s, depth 18, best lines ${cached ? 'known' : 'computed'}: '
          'root moves after the model $before ms, while it reads $after ms');
      expect(after, lessThan(before));
    }
  }, skip: skip, timeout: timeout);

  test('a search during the analysis takes it over', () async {
    const head = Duration(seconds: 2);
    final before = await _searchDuringAnalysis(restart: true, head: head);
    final after = await _searchDuringAnalysis(restart: false, head: head);
    _log('search 2 s into a depth-20 analysis: started over $before ms, taken over $after ms');
    expect(after, lessThan(before));
  }, skip: skip, timeout: timeout);

  // On the host's few cores llama.cpp (up to four threads) and Stockfish
  // fight for the CPU: the case the app avoids (see
  // TargetedSearch.overlapsWith); measured to know what it would cost.
  test('an on-device model and Stockfish at once on a few cores', () async {
    final model = LocalQwenProvider(spec: _spec, modelPath: () async => _gguf);
    await _targeted(overlap: false, provider: model); // loads the model
    final before = await _targeted(overlap: false, provider: model);
    final after = await _targeted(overlap: true, provider: model);
    _log('${Platform.numberOfProcessors} cores, on-device model: one after the other $before ms, together $after ms');
    await model.unload();
  }, skip: _stockfish == null || _gguf == null ? 'set STOCKFISH_PATH and QWEN_GGUF to run' : false, timeout: timeout);

  // A search reads the query with one system prompt and ranks with
  // another: llama.cpp keeps only the prompt it read last.
  test('the on-device model does not read its instructions again', () async {
    final answers = <bool, List<String>>{};
    final times = <bool, List<int>>{};
    for (final keep in [false, true]) {
      final dir = Directory.systemTemp.createTempSync('prefix');
      final model = LocalQwenProvider(
        spec: _spec,
        modelPath: () async => _gguf,
        prefixDir: keep ? () async => dir : null,
      );
      await model.generateText(system: 'Ты помощник.', user: 'привет', maxTokens: 2); // loads the model
      final log = <String>[];
      for (final (i, q) in ['жертва фигуры', 'поменять королев', 'атака на короля'].indexed) {
        var sw = Stopwatch()..start();
        final plan = await model.generateJson(
          system: SearchPlanner.meaningSystem(),
          user: SearchPlanner.meaningUser(q),
          schema: SearchPlanner.meaningSchema(),
          maxTokens: 90,
        );
        (answers[keep] ??= []).add(plan);
        (times[keep] ??= []).add(sw.elapsedMilliseconds);
        log.add('plan ${sw.elapsedMilliseconds}');
        sw = Stopwatch()..start();
        await model.generateJson(
          system: PromptBuilder.systemRanking(compact: true),
          user: 'Линия 1: 4. O-O. Ответь пустым смыслом. $i',
          schema: SearchPlanner.meaningSchema(),
          maxTokens: 20,
        );
        log.add('ranking ${sw.elapsedMilliseconds}');
      }
      final files = dir.listSync().whereType<File>().map((f) => '${f.lengthSync() >> 20} MB').join(', ');
      _log('kept=$keep: ${log.join(', ')}; files: $files');
      await model.unload();
      expect(dir.listSync(), isEmpty, reason: 'the files go with the model');
      dir.deleteSync(recursive: true);
    }
    expect(answers[true], answers[false]);
    expect(times[true]!.last, lessThan(times[false]!.last ~/ 2));
  }, skip: _gguf == null ? 'set QWEN_GGUF to run' : false, timeout: const Timeout(Duration(minutes: 15)));
}
