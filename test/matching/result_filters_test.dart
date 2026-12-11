import 'package:chess_lens/core/matching/result_filters.dart';
import 'package:flutter_test/flutter_test.dart';

import 'matching_fixtures.dart';

void main() {
  final p = {for (final x in evansProfiles()) x.lineId: x};
  List<int> pass(ResultFilters f) => [for (final x in p.values) if (f.passes(x)) x.lineId];

  test('no filter keeps everything', () {
    expect(ResultFilters.none.any, isFalse);
    expect(pass(ResultFilters.none), [1, 2, 3]);
  });

  test('not worse than −0.5 for the side to move', () {
    expect(pass(const ResultFilters(notWorse: true)), [1, 2]);
  });

  test('something concrete happens within 8 moves', () {
    expect(ResultFilters.firstEventPly(p[1]!), isNull, reason: 'O-O Nf6 d3 d6 is quiet');
    expect(ResultFilters.firstEventPly(p[2]!), 1, reason: '4... Bxb4 is the second ply');
    expect(pass(const ResultFilters(short: true)), [2, 3]);
  });

  test('forcing: the first three moves are checks or captures', () {
    expect(ResultFilters.isForcing(p[3]!), isTrue, reason: 'Bxf7+ Nxe5+ Qh5+');
    expect(pass(const ResultFilters(forcing: true)), [3]);
    expect(pass(const ResultFilters(forcing: true, notWorse: true)), isEmpty);
  });
}
