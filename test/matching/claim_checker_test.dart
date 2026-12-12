import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/matching/claim_checker.dart';
import 'package:flutter_test/flutter_test.dart';

import '../features/feature_test_utils.dart';
import 'matching_fixtures.dart';

void main() {
  final p = evansProfiles();
  final castling = p[0], gambit = p[1], bxf7 = p[2];
  const rookEnding = '8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8 w - - 0 40';
  final endgame = profile(rookEnding, sanToUci(rookEnding, '40. Ra1 Rb2 41. e5 Rb7'), score: const EngineScore.cp(7));

  test('claims supported by the features pass', () {
    expect(ClaimChecker.contradictions('Белые жертвуют пешку ходом 4. b4.', gambit), isEmpty);
    expect(ClaimChecker.contradictions('Слон жертвуется на f7, затем шахи и атака на короля.', bxf7), isEmpty);
    expect(ClaimChecker.contradictions('Спокойная рокировка без жертв и без размена ферзей.', castling), isEmpty);
  });

  test('hallucinated claims are caught', () {
    expect(
      ClaimChecker.contradictions('Жертва пешки на 40. Ra1, атака на короля на 41. e5.', endgame),
      ['жертва', 'атака на короля'],
    );
    expect(ClaimChecker.contradictions('Белые ставят мат и выигрывают материал.', castling), ['мат']);
    expect(ClaimChecker.contradictions('Вилка конём решает.', castling), ['вилка']);
    // "материал" is not "мат".
    expect(ClaimChecker.contradictions('Белые выигрывают материал.', castling), isEmpty);
    // A real sacrifice denied.
    expect(ClaimChecker.contradictions('Белые играют без жертв.', gambit), ['жертва']);
  });

  test('glued move numbers are malformed notation, proper numbering is not', () {
    expect(ClaimChecker.hasMalformedNotation('Жертва пешки на 40e5 и 40Ra3.'), isTrue);
    expect(ClaimChecker.hasMalformedNotation('После 40. e5 Rc3+ и 14...f5 всё ясно, оценка +0.07.'), isFalse);
  });
}
