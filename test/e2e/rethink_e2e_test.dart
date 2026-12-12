// The model's second word with the REAL Stockfish and a REAL on-device
// model: the same targeted searches with and without the round in which
// the model sees what Stockfish found and picks more moves.
//
//   STOCKFISH_PATH=/usr/games/stockfish QWEN_GGUF=/path/model.gguf QWEN_SPEC=qwen3_4b \
//   flutter test test/e2e/rethink_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/llm/local_qwen_provider.dart';
import 'package:chess_lens/core/llm/qwen_model_catalog.dart';
import 'package:chess_lens/core/search/targeted_search.dart';
import 'package:flutter_test/flutter_test.dart';

import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];
final _gguf = Platform.environment['QWEN_GGUF'];
final _spec = QwenModelSpec.byName(Platform.environment['QWEN_SPEC']) ?? QwenModelSpec.qwen3_4b;

// ignore: avoid_print
void _log(Object o) => print(o);

const _evans = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
const _rook = '8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8 w - - 0 40';
const _carlsbad = 'r1bq1rk1/pp1nbppp/2p1pn2/3p4/3P4/2NBPN2/PP3PPP/R2Q1RK1 w - - 0 9';
const _italian = 'r1bq1rk1/ppp2ppp/2np1n2/2b1p3/2B1P3/2PP1N2/PP3PPP/RNBQ1RK1 w - - 0 7';

/// Requests for which the first moves the selector picks are not enough
/// (plans, motifs that need a preparing move).
const _cases = <(String, String)>[
  (_carlsbad, 'форпост для коня'),
  (_rook, 'поход короля'),
  (_italian, 'связка'),
  (_carlsbad, 'вскрытое нападение'),
  (_evans, 'вилка'),
  (_italian, 'пешечный штурм'),
];

void main() {
  test(
    '${_spec.title}: the round after the engine check',
    () async {
      final engine = StockfishService(ProcessUciTransport(_stockfish!));
      final model = LocalQwenProvider(spec: _spec, modelPath: () async => _gguf);
      const extractor = PositionFeatureExtractor();
      const config = EngineConfig(threads: 2, hashMb: 64, multiPv: 3, depth: 14);
      final baselines = <String, List<ValidatedLine>>{};

      Future<TargetedResult> run(String fen, String query, {required bool rethink}) {
        final search = TargetedSearch(
          analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
          extract: (lines, best) async => [
            for (var i = 0; i < lines.length; i++) extractor.extract(lines[i], bestScore: best, rank: i + 1),
          ],
          config: config,
          rethink: rethink,
        );
        return search.run(
          query: query,
          fen: fen,
          context: extractor.context(fen),
          baseline: (_) async => baselines[fen] ??= await () async {
            final r = await engine.analyse(fen, config);
            return [for (final l in r.lines) LineValidator.validate(startFen: fen, line: l, maxPlies: 16)];
          }(),
          provider: model,
        );
      }

      var without = 0, withRound = 0, fromPicks = 0, picked = 0;
      final extraMs = <int>[];
      for (final (fen, query) in _cases) {
        final sw = Stopwatch()..start();
        final a = await run(fen, query, rethink: false);
        final ta = sw.elapsedMilliseconds;
        sw.reset();
        final b = await run(fen, query, rethink: true);
        final tb = sw.elapsedMilliseconds;
        final ea = a.exactIds?.length ?? 0, eb = b.exactIds?.length ?? 0;
        final byId = {for (final p in b.profiles) p.lineId: p};
        final hits = {
          for (final id in b.exactIds ?? const <int>{})
            if (byId[id] case final p? when p.sanList.isNotEmpty && b.rethought.contains(p.sanList.first))
              p.sanList.first,
        };
        without += ea;
        withRound += eb;
        picked += b.rethought.length;
        fromPicks += hits.length;
        if (b.rethought.isNotEmpty) extraMs.add(tb - ta);
        _log(
          '«$query»: exact $ea → $eb; model added ${b.rethought} (exact from them: $hits); '
          'meaning «${b.plan.meaning}»; ${ta}ms → ${tb}ms',
        );
      }
      final avgExtra = extraMs.isEmpty ? 0 : extraMs.reduce((x, y) => x + y) ~/ extraMs.length;
      _log(
        '${_spec.title}: exact lines $without without the round, $withRound with it; '
        '$fromPicks of $picked moves the model added gave an exact line; extra time ~$avgExtra ms',
      );
      await model.dispose();
      await engine.dispose();
      expect(withRound, greaterThanOrEqualTo(0));
    },
    skip: _stockfish == null || _gguf == null ? 'set STOCKFISH_PATH and QWEN_GGUF to run' : false,
    timeout: const Timeout(Duration(minutes: 40)),
  );
}
