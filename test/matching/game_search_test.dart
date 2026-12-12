import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/matching/game_search.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import 'matching_fixtures.dart';

const _config = EngineConfig(threads: 1, hashMb: 16, multiPv: 2, depth: 12);

EngineLine _line(int pv, int cp, List<String> uci) =>
    EngineLine(multipv: pv, depth: 12, score: EngineScore.cp(cp), pvUci: uci);

/// The Evans position offers the gambit; everywhere else a quiet move.
Future<AnalysisResult?> _analyse(String fen) async {
  if (fen == evansFen) {
    return AnalysisResult(
      fen: fen,
      config: _config,
      lines: [
        _line(1, 25, ['e1g1', 'g8f6', 'd2d3', 'd7d6']),
        _line(2, 5, ['b2b4', 'c5b4', 'c2c3', 'b4a5', 'd2d4', 'e5d4', 'e1g1']),
      ],
    );
  }
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final e = pos.legalMoves.entries.firstWhere((e) => e.value.isNotEmpty);
  return AnalysisResult(
    fen: fen,
    config: _config,
    lines: [
      _line(1, 0, [NormalMove(from: e.key, to: e.value.first!).uci]),
    ],
  );
}

void main() {
  test('finds the missed gambit in the game and what was played instead', () async {
    final tree = GameTree.fromPgn('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. c3 Nf6 5. d4 exd4 *');
    final intents = QueryIntentParser.parse('где я упустил жертву пешки за инициативу?');
    expect(intents, isNotEmpty);
    final progress = <(int, int)>[];
    final found = await const GameSearchService().run(
      tree: tree,
      intents: intents,
      side: Side.white,
      analyse: _analyse,
      onProgress: (d, t) => progress.add((d, t)),
    );

    expect(found, hasLength(1));
    final m = found.single;
    expect(m.position.fen, evansFen);
    expect(m.line.san.first, 'b4');
    expect(m.missed, isTrue);
    expect(m.playedLabel, '4. c3');
    expect(m.title, isNotEmpty);
    expect(m.explanation, isNotEmpty);
    // White to move: the start position and after each black move (6).
    expect(progress.last, (6, 6));
  });

  test('side from the query; no intents, no work', () async {
    expect(GameSearchService.sideFromQuery('где чёрные могли пожертвовать'), Side.black);
    expect(GameSearchService.sideFromQuery('где белые упустили вилку'), Side.white);
    expect(GameSearchService.sideFromQuery('вилка'), isNull);
    var calls = 0;
    final none = await const GameSearchService().run(
      tree: GameTree.fromPgn('1. e4 e5 *'),
      intents: const [],
      side: null,
      analyse: (f) async {
        calls++;
        return null;
      },
    );
    expect(none, isEmpty);
    expect(calls, 0);
  });

  test('moves that fit the query are examined by the engine; unsound ones are dropped', () async {
    // Two Knights: 6. Nxf7 is not among the engine's best lines here.
    final tree = GameTree.fromPgn('1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng5 d5 5. exd5 Nxd5 6. d4 *');
    const fried = 'r1bqkb1r/ppp2ppp/2n5/3np1N1/2B5/8/PPPP1PPP/RNBQK2R w KQkq - 0 6';
    final intents = QueryIntentParser.parse('где белые упустили жертву фигуры');
    final asked = <List<String>>[];
    Future<AnalysisResult?> analyse(String fen) async {
      final pos = Chess.fromSetup(Setup.parseFen(fen));
      final e = pos.legalMoves.entries.firstWhere((e) => e.value.isNotEmpty);
      final quiet = fen == fried ? 'd2d4' : NormalMove(from: e.key, to: e.value.first!).uci;
      return AnalysisResult(
        fen: fen,
        config: _config,
        lines: [
          _line(1, 30, [quiet]),
        ],
      );
    }

    Future<AnalysisResult?> examine(String fen, List<String> uci) async {
      if (fen == fried) asked.add(uci);
      return AnalysisResult(
        fen: fen,
        config: _config,
        lines: [
          for (final (i, u) in uci.indexed)
            if (fen == fried && u == 'g5f7')
              _line(i + 1, 10, ['g5f7', 'e8f7', 'd1f3', 'f7e6', 'b1c3'])
            else
              _line(i + 1, -400, [u]),
        ],
      );
    }

    final found = await const GameSearchService().run(
      tree: tree,
      intents: intents,
      side: Side.white,
      analyse: analyse,
      examine: examine,
    );

    expect(asked.single, contains('g5f7'));
    expect(found, hasLength(1), reason: 'moves 400 cp worse than the best are not missed ideas');
    expect(found.single.line.san.first, 'Nxf7');
    expect(found.single.playedLabel, '6. d4');
    expect(found.single.profile.evalLossCp, lessThanOrEqualTo(150));
  });
}
