import 'package:chess_lens/core/matching/match_models.dart';
import 'package:chess_lens/core/matching/response_parser.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('MatchResponseParser', () {
    test('strict JSON', () {
      final r = MatchResponseParser.parse(
        '{"matches":[{"line_id":2,"relevance_score":92,"title":"Жертва","explanation":"После 14. f5..."}]}',
      );
      expect(r.single.lineId, 2);
      expect(r.single.relevanceScore, 92);
      expect(r.single.title, 'Жертва');
    });

    test('markdown fence, prose and trailing commas', () {
      final r = MatchResponseParser.parse('''
Вот ответ:
```json
{"matches": [
  {"line_id": "3", "relevance_score": "75", "title": "A", "explanation": "B",},
],}
```''');
      expect(r.single.lineId, 3);
      expect(r.single.relevanceScore, 75);
    });

    test('alternative keys, fractional scores and clamping', () {
      final r = MatchResponseParser.parse(
        '{"results":[{"id":1,"score":0.83,"name":"x","reason":"y"},{"line":"line 4","relevance":250}]}',
      );
      expect(r[0].lineId, 1);
      expect(r[0].relevanceScore, 83);
      expect(r[0].title, 'x');
      expect(r[1].lineId, 4);
      expect(r[1].relevanceScore, 100);
    });

    test('top-level array is accepted', () {
      final r = MatchResponseParser.parse('[{"line_id":5,"relevance_score":40,"title":"t","explanation":"e"}]');
      expect(r.single.lineId, 5);
    });

    test('garbage throws FormatException', () {
      expect(() => MatchResponseParser.parse('no json here'), throwsFormatException);
      expect(() => MatchResponseParser.parse('{"foo": 1}'), throwsFormatException);
    });
  });

  group('SanMentionVerifier', () {
    const known = {'f5', 'exf5', 'Rxf5', 'g6', 'O-O', 'Nd5+'};

    test('known moves pass, invented ones are reported', () {
      expect(SanMentionVerifier.unknownMoves('После 14. f5 exf5 15. Rxf5 и O-O', known), isEmpty);
      expect(SanMentionVerifier.unknownMoves('Затем Qh5 и Nxe5 решают', known), ['Qh5', 'Nxe5']);
    });

    test('check marks are ignored, bare squares are not treated as moves', () {
      expect(SanMentionVerifier.unknownMoves('прыжок Nd5 на поле d5', known), isEmpty);
      expect(SanMentionVerifier.unknownMoves('15. h4 с идеей', known), ['h4']);
    });
  });

  test('an answer cut off by the token limit keeps its complete items', () {
    const cut = '{"matches":[{"line_id":2,"relevance_score":91,"title":"Гамбит {Эванса}",'
        '"explanation":"После 4. b4 белые \\"жертвуют\\" пешку."},'
        '{"line_id":5,"relevance_score":70,"title":"Спокойно","explanation":"Рокировка."},'
        '{"line_id":7,"relevance_score":60,"title":"Жер';
    final r = MatchResponseParser.parse(cut);
    expect(r.map((m) => m.lineId), [2, 5]);
    expect(r.first.title, 'Гамбит {Эванса}');
    expect(r.first.explanation, contains('"жертвуют"'));
  });

  test('schema caps string lengths only when asked (local grammar)', () {
    final local = MatchSchema.schema(maxItems: 3, titleMax: 70, explanationMax: 300);
    final item = ((local['properties'] as Map)['matches'] as Map)['items'] as Map;
    expect((item['properties'] as Map)['title'], {'type': 'string', 'maxLength': 70});
    final cloud = MatchSchema.schema();
    final cItem = ((cloud['properties'] as Map)['matches'] as Map)['items'] as Map;
    expect((cItem['properties'] as Map)['title'], {'type': 'string'});
  });

  test('numbered mentions must match the move number and side', () {
    const line = '10... h5 11. Qd3 Nxd4 12. Qxd4 Be6';
    final n = SanMentionVerifier.numbered(line);
    expect(n, containsAll(['10...h5', '11.Qd3', '11...Nxd4', '12.Qxd4', '12...Be6']));
    final known = {'h5', 'Qd3', 'Nxd4', 'Qxd4', 'Be6'};
    expect(SanMentionVerifier.unknownMoves('После 11. Qd3 Nxd4 12. Qxd4', known, numbered: n), isEmpty);
    expect(SanMentionVerifier.unknownMoves('Ход 12...Qxd4 разменивает', known, numbered: n), ['12...Qxd4']);
    expect(SanMentionVerifier.unknownMoves('Ход 13. Qxd4', known, numbered: n), ['13. Qxd4']);
  });
}
