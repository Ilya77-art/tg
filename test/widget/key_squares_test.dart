import 'package:chess_lens/core/features/position_delta.dart';
import 'package:chess_lens/ui/widgets/board_view.dart';
import 'package:chessground/chessground.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  test('the squares a line changed become circles: outpost blue, weakness red', () {
    final d = PositionDelta.compute(
      'rnbqkb1r/1p2pppp/p2p1n2/8/3NP3/2N5/PPP2PPP/R1BQKB1R b KQkq - 1 6',
      'rnbqkb1r/1p3ppp/p2p1n2/4p3/3NP3/2N5/PPP2PPP/R1BQKB1R w KQkq - 0 7',
    );
    final circles = BoardViewKeySquares.circles(d.keySquares);
    final byName = {for (final c in circles) c.orig.name: c.color};
    expect(byName['d5'], const Color(0xCC2438E7), reason: 'the outpost wins over the hole on the same square');
    expect(byName['d6'], const Color(0xCCCD3C39));
    expect(circles.whereType<Circle>().length, byName.length, reason: 'one circle per square');
    expect(Square.d5.name, 'd5');
  });
}
