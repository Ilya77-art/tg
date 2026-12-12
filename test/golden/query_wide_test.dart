// Wider wording (test/golden/query_wide.dart): ideas no query could ask for
// before, and new wording of known ones. The rules were widened on `tune`;
// `check` was measured once, after.
//
// Measured: before, tune 34/69 and check 22/72; after, tune 69/69 and
// check 54/72. One check failure («разменять лёгкие фигуры») showed a bug in
// the new rules (an ASCII-only `\w`); fixed, so check now reads 55/72 and is
// no longer a clean measure.
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

import 'query_recognition_test.dart' show check;
import 'query_wide.dart';

void main() {
  test('wider wording: tune and check halves', () {
    var tune = 0, tuneN = 0, chk = 0, chkN = 0;
    final tuneFail = <String>[], checkFail = <String>[];
    for (final c in queryWide) {
      final (ok, read) = check(c);
      final line = '«${c.query}» want ${c.want} avoid ${c.avoid} → $read';
      if (c.isDev) {
        tuneN++;
        if (ok) {
          tune++;
        } else {
          tuneFail.add(line);
        }
      } else {
        chkN++;
        if (ok) {
          chk++;
        } else {
          checkFail.add(line);
        }
      }
    }
    final showCheck = Platform.environment['SHOW_CHECK'] == '1';
    // ignore: avoid_print
    print('tune $tune/$tuneN, check $chk/$chkN\n${tuneFail.map((l) => 'tune  $l').join('\n')}'
        '${showCheck ? '\n${checkFail.map((l) => 'check $l').join('\n')}' : ''}');
    expect(queryWide.map((c) => c.query).toSet().length, queryWide.length, reason: 'no duplicates');
    // No regression below what was measured.
    expect(tune, greaterThanOrEqualTo(69));
    expect(chk, greaterThanOrEqualTo(55));
  });
}
