// Where the time of a targeted search goes, call by call, with the REAL
// Stockfish at the «Баланс» preset (2 threads, depth 18, 5 lines): every
// engine call is logged with its MultiPV, `searchmoves`, depth and time,
// and the whole search with its total; the baseline is analysed before
// the query, as in the app. Each case runs without and with the quick
// look at the root candidates (TargetedSearch.screenDepth).
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/e2e/engine_calls_bench_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/matching/game_search.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/search/targeted_search.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import '../matching/matching_fixtures.dart';
import 'process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];

// ignore: avoid_print
void _log(Object o) => print(o);

String fenAfter(String pgn) {
  final game = PgnGame.parsePgn(pgn);
  Position pos = Chess.initial;
  for (final node in game.moves.mainline()) {
    pos = pos.play(pos.parseSan(node.san)!);
  }
  return pos.fen;
}

/// The cases: position, query.
final cases = <(String, String)>[
  (evansFen, 'жертва фигуры'),
  (evansFen, 'гамбит, пожертвовать пешку за развитие'),
  (evansFen, 'разменять ферзей'),
  (
    fenAfter(
      '1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. cxd5 exd5 5. Bg5 Be7 6. e3 c6 7. Bd3 O-O 8. Qc2 Nbd7 '
      '9. Nf3 Re8 10. O-O Nf8 *',
    ),
    'атака меньшинства',
  ),
  (fenAfter('1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng5 d5 5. exd5 Nxd5 *'), 'поймать короля в центре'),
  (fenAfter('1. e4 e5 *'), 'быстрее развить фигуры'),
  (fenAfter('1. e4 e6 2. d4 d5 *'), 'захват пространства'),
  (fenAfter('1. d4 d5 2. c4 e6 3. Nc3 Nf6 *'), 'вскрыть диагональ для слона'),
  (fenAfter('1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. cxd5 exd5 5. Bg5 Be7 6. e3 c6 *'), 'форпост для коня'),
];

int _env(String name, int fallback) => int.tryParse(Platform.environment[name] ?? '') ?? fallback;

/// «Баланс» by default; BENCH_THREADS, BENCH_MPV, BENCH_DEPTH override it
/// (one thread makes Stockfish reproducible).
final config = EngineConfig(
  threads: _env('BENCH_THREADS', 2),
  hashMb: 64,
  multiPv: _env('BENCH_MPV', 5),
  depth: _env('BENCH_DEPTH', 18),
);

/// One search; returns its total in ms and logs every engine call.
Future<(int, List<String>)> runCase(
  String fen,
  String query, {
  int? screenDepth = 10,
  bool baselineCached = true,
}) async {
  final engine = StockfishService(ProcessUciTransport(_stockfish!));
  await engine.ensureReady();
  const x = PositionFeatureExtractor();
  final calls = <String>[];
  Future<AnalysisResult> analyse(
    String f,
    EngineConfig c, {
    void Function(AnalysisProgress)? onProgress,
    CancelToken? cancel,
  }) async {
    final sw = Stopwatch()..start();
    final r = await engine.analyse(f, c, onProgress: onProgress, cancel: cancel);
    calls.add(
      '${c.searchMoves.isEmpty ? 'mpv' : 'sm'}${c.multiPv}'
      '${c.depth == null ? ' ${c.movetimeMs}ms' : ' d${c.depth}'} ${sw.elapsedMilliseconds}',
    );
    return r;
  }

  final search = TargetedSearch(
    analyse: analyse,
    extract: (lines, best) async => [
      for (var i = 0; i < lines.length; i++) x.extract(lines[i], bestScore: best, rank: i + 1),
    ],
    config: config,
    rethink: false,
    screenDepth: screenDepth,
  );
  // In the app the position has usually been analysed before the query:
  // the baseline comes from the cache, and only the search itself counts.
  final cached = baselineCached ? await engine.analyse(fen, config) : null;
  final sw = Stopwatch()..start();
  final r = await search.run(
    query: query,
    fen: fen,
    context: x.context(fen),
    baseline: (onFraction) async {
      final a = cached ?? await analyse(fen, config);
      return LineValidator.validateAll(startFen: fen, lines: a.lines);
    },
  );
  final ms = sw.elapsedMilliseconds;
  final exact = [
    for (final l in r.lines)
      if (r.exactIds?.contains(l.lineId) ?? false) l.san.first,
  ];
  _log('«$query»: $ms ms, exact ${exact.join(' ')}, examined ${r.examined.join(' ')}');
  _log('  calls: ${calls.join(' | ')}');
  await engine.dispose();
  return (ms, exact);
}

void main() {
  final skip = _stockfish == null ? 'set STOCKFISH_PATH to run' : false;

  test(
    'the quick look at the root candidates saves Stockfish time and finds the idea as before',
    () async {
      final totals = <String, int>{};
      for (final (fen, q) in cases) {
        final found = <int?, List<String>>{};
        for (final screen in [null, 10]) {
          _log('screenDepth=$screen');
          final (ms, exact) = await runCase(fen, q, screenDepth: screen);
          totals['$screen'] = (totals['$screen'] ?? 0) + ms;
          found[screen] = exact;
        }
        if (found[null]!.isNotEmpty) {
          expect(found[10], isNotEmpty, reason: '«$q» found the idea without the quick look');
        }
      }
      _log('total, the baseline cached: $totals');
      expect(totals['10']!, lessThan(totals['null']!));
    },
    skip: skip,
    timeout: const Timeout(Duration(minutes: 10)),
  );

  test('engine calls of a whole-game search', () async {
    final engine = StockfishService(ProcessUciTransport(_stockfish!));
    // A game Stockfish plays against itself at a low depth (one thread:
    // the same game every time).
    final tree = GameTree();
    var node = tree.root;
    for (var ply = 0; ply < 60; ply++) {
      final r = await engine.analyse(node.fen, const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 6));
      if (r.lines.isEmpty) break;
      node = tree.addMove(node, Move.parse(r.lines.first.pvUci.first)!)!;
    }
    await engine.newGame();
    const quick = EngineConfig(threads: 2, hashMb: 64, multiPv: 3, depth: 12);
    for (final q in ['жертва фигуры', 'атака на короля', 'размен ферзей']) {
      var analyseMs = 0, examineMs = 0, examined = 0;
      await engine.newGame();
      final sw = Stopwatch()..start();
      final found = await const GameSearchService().run(
        tree: tree,
        intents: QueryIntentParser.parse(q),
        side: null,
        analyse: (f) async {
          final t = Stopwatch()..start();
          final r = await engine.analyse(f, quick);
          analyseMs += t.elapsedMilliseconds;
          return r;
        },
        examine: (f, uci) async {
          final t = Stopwatch()..start();
          final r = await engine.analyse(f, quick.copyWith(multiPv: uci.length, searchMoves: uci));
          examineMs += t.elapsedMilliseconds;
          examined += uci.length;
          return r;
        },
      );
      _log('game «$q»: ${sw.elapsedMilliseconds} ms (positions $analyseMs ms, $examined moves examined '
          '$examineMs ms), ${found.length} moments: ${found.map((m) => m.moveLabel).join(', ')}');
    }
    await engine.dispose();
  }, skip: skip, timeout: const Timeout(Duration(minutes: 10)));
}
