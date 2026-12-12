import 'dart:io';

import 'package:chess_lens/core/chess/opening_names_ru.dart';
import 'package:chess_lens/core/chess/openings.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('the most specific known part names the opening in Russian', () {
    expect(
      OpeningNamesRu.title('Italian Game: Two Knights Defense, Knight Attack, Normal Variation'),
      'Защита двух коней',
    );
    expect(OpeningNamesRu.title('Italian Game: Two Knights Defense, Fried Liver Attack'), 'Атака Фегателло');
    expect(OpeningNamesRu.title('Italian Game: Evans Gambit Accepted'), 'Принятый гамбит Эванса');
    expect(OpeningNamesRu.title('Italian Game: Paris Defense'), 'Итальянская партия');
    expect(
      OpeningNamesRu.title('Sicilian Defense: Najdorf Variation, English Attack'),
      'Сицилианская защита, вариант Найдорфа',
    );
    expect(OpeningNamesRu.title('Ruy Lopez: Berlin Defense, Rio Gambit Accepted'), 'Берлинская защита');
    expect(OpeningNamesRu.title("Queen's Gambit Declined"), 'Отказанный ферзевый гамбит');
    expect(OpeningNamesRu.title('Sodium Attack'), isNull);
  });

  test('every family of the book with more than 20 positions has a Russian name', () {
    final tsv = File('assets/openings.tsv').readAsLinesSync();
    final families = <String, int>{};
    for (final l in tsv) {
      final parts = l.split('\t');
      if (parts.length < 3) continue;
      final f = parts[2].split(':').first.trim();
      families[f] = (families[f] ?? 0) + 1;
    }
    final missing = [
      for (final e in families.entries)
        if (e.value > 20 && OpeningNamesRu.title(e.key) == null) e.key,
    ];
    expect(missing, isEmpty);
    expect(const OpeningName('C57', 'Italian Game: Two Knights Defense, Knight Attack').title, 'Защита двух коней');
  });
}
