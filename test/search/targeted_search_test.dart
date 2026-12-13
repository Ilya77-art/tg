import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/features/position_features.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/search/targeted_search.dart';
import 'package:flutter_test/flutter_test.dart';

import '../matching/matching_fixtures.dart';

/// A scripted Stockfish for the Evans position: every move gets a fixed
/// line; [deepScore] overrides a move's score at full depth (a sacrifice
/// whose compensation disappears when Stockfish looks deeper).
class _Engine {
  _Engine({this.deepScore = const {}});

  final Map<String, int> deepScore;
  final calls = <EngineConfig>[];

  static const _lines = {
    // The best lines: quiet development.
    'e1g1': ['e1g1', 'g8f6', 'd2d3', 'd7d6'],
    'b1c3': ['b1c3', 'g8f6', 'd2d3', 'd7d6'],
    'd2d3': ['d2d3', 'g8f6', 'b1c3', 'd7d6'],
    // Piece sacrifices.
    'c4f7': ['c4f7', 'e8f7', 'd2d3', 'd7d6', 'b1c3', 'g8f6'],
    'f3e5': ['f3e5', 'c6e5', 'd2d3', 'd7d6', 'b1c3', 'g8f6'],
  };

  static const _scores = {'e1g1': 40, 'b1c3': 30, 'd2d3': 25, 'c4f7': -150, 'f3e5': -200};

  Future<AnalysisResult> analyse(
    String fen,
    EngineConfig config, {
    void Function(AnalysisProgress progress)? onProgress,
    CancelToken? cancel,
  }) async {
    calls.add(config);
    final moves = config.searchMoves.isEmpty ? ['e1g1', 'b1c3', 'd2d3'] : config.searchMoves;
    final deep = (config.depth ?? 0) > 10;
    final lines = [
      for (final (i, m) in moves.indexed)
        EngineLine(
          multipv: i + 1,
          depth: config.depth ?? 12,
          score: EngineScore.cp(deep ? deepScore[m] ?? _scores[m] ?? -50 : _scores[m] ?? -50),
          pvUci: _lines[m] ?? [m, 'd7d6'],
        ),
    ];
    return AnalysisResult(fen: fen, lines: lines, config: config);
  }
}

Future<TargetedResult> _run(_Engine engine, String query, {int? screenDepth = 10}) {
  const x = PositionFeatureExtractor();
  const config = EngineConfig(threads: 1, hashMb: 16, multiPv: 3, depth: 18);
  final search = TargetedSearch(
    analyse: engine.analyse,
    extract: (lines, best) async => [
      for (var i = 0; i < lines.length; i++) x.extract(lines[i], bestScore: best, rank: i + 1),
    ],
    config: config,
    screenDepth: screenDepth,
    rethink: false,
  );
  return search.run(
    query: query,
    fen: evansFen,
    context: x.context(evansFen),
    baseline: (_) async =>
        LineValidator.validateAll(startFen: evansFen, lines: (await engine.analyse(evansFen, config)).lines),
  );
}

List<String> _firstSan(TargetedResult r) => [
  for (final l in r.lines)
    if (r.exactIds!.contains(l.lineId)) l.san.first,
];

void main() {
  test('only the candidates that carry the idea get the full depth', () async {
    final engine = _Engine();
    final r = await _run(engine, 'жертва фигуры');
    expect(_firstSan(r), containsAll(['Bxf7+', 'Nxe5']));
    final searches = engine.calls.where((c) => c.searchMoves.isNotEmpty).toList();
    // The quick look at all of them, then the full depth for the two.
    expect(searches.first.depth, 10);
    expect(searches.first.searchMoves.length, greaterThan(2));
    expect(searches[1].depth, 16);
    expect(searches[1].searchMoves, unorderedEquals(['c4f7', 'f3e5']));
    expect(r.examined, containsAll(['Bxf7+', 'Nxe5']), reason: 'every candidate counts as examined');
  });

  test('without the quick look every candidate gets the full depth at once', () async {
    final engine = _Engine();
    final r = await _run(engine, 'жертва фигуры', screenDepth: null);
    expect(_firstSan(r), containsAll(['Bxf7+', 'Nxe5']));
    final searches = engine.calls.where((c) => c.searchMoves.isNotEmpty).toList();
    expect(searches.first.depth, 16);
    expect(searches.first.searchMoves.length, greaterThan(2));
  });

  test('a shallow match that does not hold: the set-aside candidates are searched in full', () async {
    // At full depth Nxe5 loses too much to be a way to play for the idea.
    final engine = _Engine(deepScore: {'f3e5': -900});
    final r = await _run(engine, 'жертва фигуры');
    final full = engine.calls.where((c) => c.searchMoves.isNotEmpty && c.depth == 16).toList();
    expect(full.length, 2, reason: 'the two picked first, then the rest');
    expect(full[0].searchMoves, unorderedEquals(['c4f7', 'f3e5']));
    expect(full[1].searchMoves, isNot(contains('c4f7')));
    expect(full[1].searchMoves, isNotEmpty);
    expect(_firstSan(r), contains('Bxf7+'));
    expect(_firstSan(r), isNot(contains('Nxe5')));
  });

  test('when the best lines already carry the idea, only the quick look runs at the root', () async {
    final engine = _Engine();
    final r = await _run(engine, 'быстрее развить фигуры');
    final base = _firstSan(r).where((s) => ['O-O', 'Nc3', 'd3'].contains(s));
    expect(base.length, greaterThanOrEqualTo(2), reason: 'the scripted best lines develop');
    final root = engine.calls.where((c) => c.searchMoves.isNotEmpty).toList();
    expect(root.first.depth, 10);
    // At most two more shallow matches confirmed, never all candidates.
    for (final c in root.skip(1)) {
      expect(c.searchMoves.length, lessThanOrEqualTo(2));
    }
  });

  test('an unsound sacrifice of the asked-for kind is shown if it loses no more than it gives', () async {
    final engine = _Engine(deepScore: {'c4f7': -260, 'f3e5': -650});
    final r = await _run(engine, 'жертва фигуры', screenDepth: null);
    LineProfile profile(String san) =>
        r.profiles.firstWhere((p) => r.lines.firstWhere((l) => l.lineId == p.lineId).san.first == san);
    final piece = [QueryIntent(Intents.pieceSacrifice)];
    final pawn = [QueryIntent(Intents.pawnSacrifice)];
    // 4. Bxf7+ gives a bishop and is 3.0 worse: what «жертва фигуры» asks.
    expect(profile('Bxf7+').evalLossCp, inInclusiveRange(250, 350));
    expect(TargetedSearch.paysForSacrifice(piece, profile('Bxf7+')), isTrue);
    // Not what «жертва пешки» asks.
    expect(TargetedSearch.paysForSacrifice(pawn, profile('Bxf7+')), isFalse);
    // A knight given for 6.9: more than it is worth.
    expect(TargetedSearch.paysForSacrifice(piece, profile('Nxe5')), isFalse);
    // A quiet move pays for nothing.
    expect(TargetedSearch.paysForSacrifice(piece, profile('O-O')), isFalse);
  });
}
