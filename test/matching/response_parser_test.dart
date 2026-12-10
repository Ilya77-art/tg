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
}
