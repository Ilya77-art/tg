// Query recognition on the wording set (test/golden/query_set.dart).
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:flutter_test/flutter_test.dart';

import 'query_holdout.dart';
import 'query_set.dart';

/// Whether the parser reads [c] right, and what it read.
(bool, String) check(QueryCase c) {
  final got = QueryIntentParser.parse(c.query);
  final wished = {for (final i in got) if (!i.negated) i.id};
  // The parser's form of «избежать размена ферзей» is «сохранить ферзей».
  final avoided = {
    for (final i in got) if (i.negated) i.id,
    if (wished.contains('queens_kept')) 'queens_traded',
  };
  final ok = wished.containsAll(c.want) && avoided.containsAll(c.avoid) && wished.intersection(c.forbid).isEmpty;
  return (ok, '+${wished.join(',')} -${avoided.join(',')}');
}

({int dev, int devN, int test, int testN, List<String> failures}) score() {
  var dev = 0, devN = 0, test = 0, testN = 0;
  final failures = <String>[];
  for (final c in querySet) {
    final (ok, read) = check(c);
    if (c.isDev) {
      devN++;
      if (ok) dev++;
    } else {
      testN++;
      if (ok) test++;
    }
    if (!ok) failures.add('${c.isDev ? 'dev ' : 'test'} «${c.query}» want ${c.want} avoid ${c.avoid} → $read');
  }
  return (dev: dev, devN: devN, test: test, testN: testN, failures: failures);
}

void main() {
  test('wording set: the parser reads what users mean', () {
    final s = score();
    // ignore: avoid_print
    print('dev ${s.dev}/${s.devN}, test ${s.test}/${s.testN}\n${s.failures.join('\n')}');
    expect(querySet.map((c) => c.query).toSet().length, querySet.length, reason: 'no duplicates');
    expect(s.devN, greaterThan(70));
    expect(s.testN, greaterThan(70));
    // Before this set existed the parser read 69/95 and 65/90.
    expect(s.dev, greaterThanOrEqualTo(93));
    expect(s.test, greaterThanOrEqualTo(88));
  });

  test('held-out wording, not used to tune the rules', () {
    var ok = 0;
    final failures = <String>[];
    for (final c in queryHoldout) {
      final (good, read) = check(c);
      if (good) {
        ok++;
      } else {
        failures.add('«${c.query}» want ${c.want} avoid ${c.avoid} → $read');
      }
    }
    // ignore: avoid_print
    print('held-out $ok/${queryHoldout.length}\n${failures.join('\n')}');
    // Measured once: 43/60 with the parser before, 54/60 after.
    expect(ok, greaterThanOrEqualTo(54));
  });
}
