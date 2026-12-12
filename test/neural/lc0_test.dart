import 'dart:typed_data';

import 'package:chess_lens/core/neural/lc0_moves.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

/// History from the start position (or [fen]) through the SAN moves.
List<Position> _game(String moves, {String? fen}) {
  Position pos = fen == null ? Chess.initial : Chess.fromSetup(Setup.parseFen(fen));
  final out = [pos];
  for (final s in moves.split(' ').where((w) => w.isNotEmpty)) {
    pos = pos.play(pos.parseSan(s)!);
    out.add(pos);
  }
  return out;
}

Float32List _encode(List<Position> h) {
  final out = Float32List(112 * 64);
  Lc0Network.encode(h, out);
  return out;
}

/// Squares (0 = a1) set in plane [p].
List<int> _sq(Float32List planes, int p) => [
  for (var s = 0; s < 64; s++)
    if (planes[p * 64 + s] != 0) s,
];

double _value(Float32List planes, int p) {
  final v = planes[p * 64];
  expect(planes.sublist(p * 64, p * 64 + 64).every((x) => x == v), isTrue, reason: 'plane $p is not uniform');
  return v;
}

int _sqOf(String name) => (name.codeUnitAt(1) - 49) * 8 + name.codeUnitAt(0) - 97;

void main() {
  group('Lc0Moves', () {
    test('1858 unique moves in lc0 order', () {
      expect(Lc0Moves.all, hasLength(1858));
      expect(Lc0Moves.all.toSet(), hasLength(1858));
      expect(Lc0Moves.all.first, 'a1b1');
      expect(Lc0Moves.all[7], 'a1a2');
      expect(Lc0Moves.all.last, 'h7h8b');
      expect(Lc0Moves.all.where((m) => m.length == 5), hasLength(66));
      expect(Lc0Moves.all.any((m) => m.endsWith('n')), isFalse, reason: 'a knight promotion is the plain move');
      for (var i = 0; i < Lc0Moves.all.length; i += 97) {
        expect(Lc0Moves.indexOf(Lc0Moves.all[i]), i);
      }
      expect(Lc0Moves.indexOf('a1a1'), -1);
    });

    test('every queen-line and knight move from every square is listed', () {
      for (var from = 0; from < 64; from++) {
        for (var to = 0; to < 64; to++) {
          if (from == to) continue;
          final dx = (to % 8 - from % 8).abs(), dy = (to ~/ 8 - from ~/ 8).abs();
          final line = dx == 0 || dy == 0 || dx == dy;
          final knight = dx * dy == 2;
          final uci =
              '${String.fromCharCode(97 + from % 8)}${from ~/ 8 + 1}${String.fromCharCode(97 + to % 8)}${to ~/ 8 + 1}';
          expect(Lc0Moves.indexOf(uci) >= 0, line || knight, reason: uci);
        }
      }
    });

    test('the convolution policy map covers each move once', () {
      final map = Lc0Moves.convPolicyMap;
      expect(map, hasLength(73 * 64));
      final used = map.where((i) => i >= 0).toList();
      expect(used, hasLength(1858));
      expect(used.toSet(), hasLength(1858));
      // Plane 0 is "north, one square": e2e3 sits at square e2.
      expect(map[_sqOf('e2')], Lc0Moves.indexOf('e2e3'));
      // Plane 56 is the knight jump (+2 ranks, +1 file).
      expect(map[56 * 64 + _sqOf('g1')], Lc0Moves.indexOf('g1h3'));
      // Planes 64..72 are underpromotions; a plain move to the last rank is the knight one.
      expect(map[(64 + 4) * 64 + _sqOf('e7')], Lc0Moves.indexOf('e7e8b'));
      expect(map[_sqOf('e7')], Lc0Moves.indexOf('e7e8'));
    });
  });

  group('lc0Uci', () {
    test('mirrors ranks for black and folds knight promotions', () {
      expect(Lc0Network.lc0Uci('e2e4', black: false), 'e2e4');
      expect(Lc0Network.lc0Uci('e7e5', black: true), 'e2e4');
      expect(Lc0Network.lc0Uci('g8f6', black: true), 'g1f3');
      expect(Lc0Network.lc0Uci('a7a8n', black: false), 'a7a8');
      expect(Lc0Network.lc0Uci('b7a8q', black: false), 'b7a8q');
      expect(Lc0Network.lc0Uci('e2d1r', black: true), 'e7d8r');
      expect(Lc0Network.lc0Uci('e2e1n', black: true), 'e7e8');
    });
  });

  group('encode', () {
    test('start position: own pieces at the bottom, no history, white to move', () {
      final p = _encode(_game(''));
      expect(_sq(p, 0), [for (var s = 8; s < 16; s++) s]); // our pawns
      expect(_sq(p, 5), [_sqOf('e1')]); // our king
      expect(_sq(p, 4), [_sqOf('d1')]); // our queen
      expect(_sq(p, 6), [for (var s = 48; s < 56; s++) s]); // their pawns
      expect(_sq(p, 11), [_sqOf('e8')]);
      expect(_sq(p, 12), isEmpty); // no repetition
      for (var k = 13; k < 104; k++) {
        expect(_sq(p, k), isEmpty, reason: 'history plane $k');
      }
      expect([for (var k = 104; k < 112; k++) _value(p, k)], [1, 1, 1, 1, 0, 0, 0, 1]);
    });

    test('black to move: the board is mirrored and history follows', () {
      final p = _encode(_game('e4'));
      // Black's pawns are "ours" and appear on the second rank.
      expect(_sq(p, 0), [for (var s = 8; s < 16; s++) s]);
      expect(_sq(p, 5), [_sqOf('e1')]); // black king e8 mirrored
      // White's e-pawn on e4 is seen from black's side on e5.
      expect(_sq(p, 6), contains(_sqOf('e5')));
      expect(_sq(p, 6), isNot(contains(_sqOf('e7'))));
      // History plane set 1 is the start position, still from black's side.
      expect(_sq(p, 13 + 6), contains(_sqOf('e7')));
      expect(_sq(p, 26), isEmpty, reason: 'nothing before the start');
      expect(_value(p, 108), 1);
    });

    test('castling rights are ours first, then theirs', () {
      final p = _encode(_game('e4 e5 Ke2'));
      expect([for (var k = 104; k < 108; k++) _value(p, k)], [1, 1, 0, 0]);
      final q = _encode(_game('e4 e5 Ke2 Ke7'));
      expect([for (var k = 104; k < 108; k++) _value(q, k)], [0, 0, 0, 0]);
    });

    test('rule-50 counter is raw half-moves', () {
      expect(_value(_encode(_game('Nf3 Nf6 Ng1')), 109), 3);
      expect(_value(_encode(_game('Nf3 e5')), 109), 0);
    });

    test('a repeated position fills the repetition plane', () {
      final p = _encode(_game('Nf3 Nf6 Ng1 Ng8'));
      expect(_value(p, 12), 1);
      expect(_value(p, 13 + 12), 0);
    });

    test('a FEN start fills history with the first position, undoing a double push', () {
      const fen = 'rnbqkbnr/pppp1ppp/8/8/3Pp3/8/PPP1PPPP/RNBQKBNR b KQkq d3 0 2';
      final p = _encode(_game('', fen: fen));
      for (var i = 0; i < 8; i++) {
        expect(_sq(p, i * 13 + 6).isNotEmpty, isTrue, reason: 'history $i filled');
      }
      // Current: white pawn on d4 → mirrored d5. Filled history: back on d2 → mirrored d7.
      expect(_sq(p, 6), contains(_sqOf('d5')));
      expect(_sq(p, 13 + 6), contains(_sqOf('d7')));
      expect(_sq(p, 13 + 6), isNot(contains(_sqOf('d5'))));
    });
  });
}
