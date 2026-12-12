// Builds test/golden/golden_set.json from tool/golden/puzzles.csv with the
// REAL Stockfish: for each puzzle position (after the opponent's setup
// move) the engine's three best lines, and the solution's own line when the
// engine prefers another first move.
//
//   STOCKFISH_PATH=/usr/games/stockfish flutter test test/golden/generate_golden_test.dart --tags golden-gen
@Tags(['golden-gen'])
library;

import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

import '../e2e/process_uci_transport.dart';

final _stockfish = Platform.environment['STOCKFISH_PATH'];
const _depth = 14;
const _maxPlies = 16;

Map<String, Object?> _line(EngineLine l) => {
  'pv': l.pvUci.take(_maxPlies).join(' '),
  if (l.score.mate != null) 'mate': l.score.mate else 'cp': l.score.cp,
  'depth': l.depth,
};

void main() {
  test(
    'generate the golden set',
    () async {
      final engine = StockfishService(ProcessUciTransport(_stockfish!));
      final rows = const CsvRows().parse(File('tool/golden/puzzles.csv').readAsStringSync());
      final out = <Map<String, Object?>>[];
      const cfg = EngineConfig(threads: 2, hashMb: 64, multiPv: 3, depth: _depth);
      for (final r in rows) {
        final moves = r['moves']!.split(' ');
        Position pos = Chess.fromSetup(Setup.parseFen(r['fen']!));
        pos = pos.play(Move.parse(moves.first)!);
        final fen = pos.fen;
        final res = await engine.analyse(fen, cfg);
        final lines = [...res.lines];
        var target = lines.indexWhere((l) => l.pvUci.isNotEmpty && l.pvUci.first == moves[1]);
        if (target < 0) {
          final own = await engine.analyse(fen, cfg.copyWith(multiPv: 1, searchMoves: [moves[1]]));
          if (own.lines.isEmpty) continue;
          lines.add(own.lines.first.copyWith(multipv: lines.length + 1));
          target = lines.length - 1;
        }
        out.add({
          'id': r['id'],
          'bucket': r['bucket'],
          'rating': int.parse(r['rating']!),
          'themes': r['themes'],
          'fen': fen,
          'solution': moves.skip(1).join(' '),
          'target': target,
          'lines': [for (final l in lines) _line(l)],
        });
      }
      await engine.dispose();
      final json = const JsonEncoder.withIndent(' ').convert({
        'source':
            'Lichess puzzle database (CC0), https://database.lichess.org/#puzzles; '
            'lines: ${engine.engineName ?? 'Stockfish'}, depth $_depth, MultiPV 3',
        'examples': out,
      });
      File('test/golden/golden_set.json').writeAsStringSync('$json\n');
      // ignore: avoid_print
      print('${out.length} examples');
    },
    skip: _stockfish == null ? 'set STOCKFISH_PATH to run' : false,
    timeout: const Timeout(Duration(minutes: 20)),
  );
}

/// The few CSV rules tool/golden/puzzles.csv needs: a header, commas, no
/// quoted commas.
class CsvRows {
  const CsvRows();

  List<Map<String, String>> parse(String text) {
    final lines = const LineSplitter().convert(text).where((l) => l.trim().isNotEmpty).toList();
    final head = lines.first.split(',');
    return [
      for (final l in lines.skip(1)) {for (final (i, v) in l.split(',').indexed) head[i]: v},
    ];
  }
}
