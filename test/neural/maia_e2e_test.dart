// Maia (a Leela network trained on human games) run in plain Dart.
//
//   MAIA_WEIGHTS=/path/maia-1100.pb.gz [MAIA_DIR=/dir/with/all/levels] \
//     flutter test test/neural/maia_e2e_test.dart --tags e2e
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/neural/lc0_moves.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/lc0_weights.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

final _weights = Platform.environment['MAIA_WEIGHTS'];
final _dir = Platform.environment['MAIA_DIR'];

// ignore: avoid_print
void _log(Object o) => print(o);

List<Position> _game(String san) {
  Position pos = Chess.initial;
  final out = [pos];
  for (final s in san.split(RegExp(r'\s+')).where((w) => w.isNotEmpty && !RegExp(r'^\d+\.').hasMatch(w))) {
    pos = pos.play(pos.parseSan(s)!);
    out.add(pos);
  }
  return out;
}

void main() {
  final skip = _weights == null ? 'set MAIA_WEIGHTS to run' : false;
  late Lc0Network net;

  setUpAll(() {
    if (_weights == null) return;
    final w = Lc0Weights.parse(File(_weights!).readAsBytesSync());
    _log('net ${w.shape}, policy ${w.policyFormat.name}, wdl ${w.wdl}');
    net = Lc0Network(w);
  });

  String top(Lc0Prediction p, List<Position> h, [int n = 5]) =>
      [for (final m in p.policy.take(n)) '${h.last.makeSan(Move.parse(m.$1)!).$2} ${(m.$2 * 100).toStringAsFixed(1)}%']
          .join(', ');

  test('the start position: people open with e4 and d4', () {
    final h = _game('');
    final sw = Stopwatch()..start();
    final p = net.evaluate(h);
    _log('start: ${top(p, h)} | wdl ${p.wdl!.win}/${p.wdl!.draw}/${p.wdl!.loss} | ${sw.elapsedMilliseconds} ms');
    expect(p.policy.take(3).map((m) => m.$1), containsAll(['e2e4', 'd2d4']));
    final sum = p.policy.fold<double>(0, (a, m) => a + m.$2);
    expect(sum, closeTo(1, 1e-6));
  }, skip: skip);

  test('a piece taken must be taken back', () {
    // 1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Bxc6: Black recaptures.
    final h = _game('1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Bxc6');
    final p = net.evaluate(h);
    _log('after 4. Bxc6: ${top(p, h)}');
    expect(['d7c6', 'b7c6'], contains(p.policy.first.$1));
    expect(p.policy.first.$2 + p.policy[1].$2, greaterThan(0.8));
  }, skip: skip);

  test('Black to move after 1. e4: e5 and c5 lead', () {
    final h = _game('1. e4');
    final p = net.evaluate(h);
    _log('after 1. e4: ${top(p, h)} | wdl white ${p.wdl!.win}/${p.wdl!.draw}/${p.wdl!.loss}');
    expect(p.policy.take(3).map((m) => m.$1), contains('e7e5'));
  }, skip: skip);

  test('raw outputs match an independent numpy forward pass of maia-1100', () {
    // Reference: a numpy implementation that reads the same file, applies
    // batch norm unfolded and maps the policy through lc0's policy_map.h.
    // Logits are those of moves in lc0's own (side-to-move) notation.
    const cases = {
      '': ([0.8877, -1.6788, 0.7928], {'e2e4': 14.0198, 'd2d4': 12.8727, 'e2e3': 10.9311}),
      '1. e4': ([0.7847, -1.6642, 0.8810], {'e2e4': 13.9895, 'c2c4': 12.3283, 'd2d4': 12.2913}),
      '1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Bxc6': ([0.6798, -1.5734, 0.8950], {'d2c3': 14.5267, 'b2c3': 13.7860}),
    };
    for (final MapEntry(key: game, value: (value, logits)) in cases.entries) {
      final (l, v) = net.raw(_game(game));
      for (var i = 0; i < 3; i++) {
        expect(v[i], closeTo(value[i], 1e-3), reason: '$game value $i');
      }
      for (final MapEntry(key: m, value: x) in logits.entries) {
        expect(l[Lc0Moves.indexOf(m)], closeTo(x, 1e-3), reason: '$game $m');
      }
    }
  }, skip: skip);

  test('speed of one evaluation', () {
    final h = _game('1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. c3 Nf6 5. d4 exd4 6. cxd4 Bb4+');
    net.evaluate(h);
    final sw = Stopwatch()..start();
    for (var i = 0; i < 10; i++) {
      net.evaluate(h);
    }
    _log('10 evaluations: ${sw.elapsedMilliseconds} ms; ${top(net.evaluate(h), h)}');
  }, skip: skip);

  test('the app path: the store checks the file, the worker answers from its isolate', () async {
    final bytes = File(_weights!).readAsBytesSync();
    final level = MaiaLevel.values.firstWhere((l) => l.sizeBytes == bytes.length);
    final dir = Directory.systemTemp.createTempSync('maia');
    addTearDown(() => dir.deleteSync(recursive: true));
    final store = MaiaStore(
      directory: () async => dir,
      clientFactory: () => MockClient((r) async => http.Response.bytes(bytes, 200)),
    );
    final path = await store.download(level);
    expect(await store.installedPath(level), path);
    final w = await MaiaWorker.spawn(level, path);
    addTearDown(w.dispose);
    expect(w.shape, '6×64, SE');
    final game = _game('1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Bxc6');
    final fens = [for (final p in game) p.fen];
    final sw = Stopwatch()..start();
    final answers = await Future.wait([for (var i = 1; i <= fens.length; i++) w.predict(fens.sublist(0, i))]);
    _log('${answers.length} positions through the isolate: ${sw.elapsedMilliseconds} ms');
    expect(answers.first.top!.$2, 'e4');
    expect(answers.last.top!.$2, 'dxc6');
    expect(answers.last.moves.take(2).map((m) => m.$2), containsAll(['dxc6', 'bxc6']));
  }, skip: skip);

  test('every Maia level loads and finds the known idea Qg5', () async {
    // 1. e4 e5 2. Nf3 Nc6 3. Bc4 Nd4?! 4. Nxe5?: the queen goes to g5 next.
    final h = _game('1. e4 e5 2. Nf3 Nc6 3. Bc4 Nd4 4. Nxe5');
    final fens = [for (final p in h) p.fen];
    final qg5 = <int, double>{};
    for (final level in MaiaLevel.values) {
      final f = File('$_dir/${level.fileName}');
      final bytes = f.readAsBytesSync();
      expect(bytes.length, level.sizeBytes, reason: level.fileName);
      final net = Lc0Network(Lc0Weights.parse(bytes));
      final p = HumanMoves.fromPrediction(level, fens.last, net.evaluate(h));
      qg5[level.rating] = p.probabilityOf('d8g5');
      _log('${level.rating}: ${p.moves.take(3).map((m) => '${m.$2} ${humanPercent(m.$3)}').join(', ')}');
    }
    expect(qg5.values.every((p) => p > 0.2), isTrue, reason: 'Qg5 is a known idea at every level');
  }, skip: _dir == null || _weights == null ? 'set MAIA_DIR to run' : false);
}
