import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:flutter_test/flutter_test.dart';

Set<String> ids(String q) => QueryIntentParser.parse(q).map((i) => '${i.negated ? '!' : ''}${i.id}${i.arg != null ? ':${i.arg}' : ''}').toSet();

void main() {
  test('«тихий ход» is a quiet move in a combination, «тихая игра» is calm play', () {
    expect(ids('тихий ход'), contains(Intents.quietMove));
    expect(ids('тихий ход'), isNot(contains(Intents.quiet)));
    expect(ids('find a quiet move'), contains(Intents.quietMove));
    expect(ids('тихая игра'), contains(Intents.quiet));
    expect(ids('quiet positional play'), contains(Intents.quiet));
    expect(ids('quiet positional play'), isNot(contains(Intents.quietMove)));
  });

  test('«вариант с жертвой пешки за атаку на короля»', () {
    expect(ids('вариант с жертвой пешки за атаку на короля'), {'pawn_sacrifice', 'king_attack'});
  });

  test('«сухой эндшпиль с лишней пешкой»', () {
    expect(ids('сухой эндшпиль с лишней пешкой'), {'quiet', 'endgame', 'extra_pawn'});
  });

  test('«избежать размена ферзей и вскрыть центр»', () {
    expect(ids('избежать размена ферзей и вскрыть центр'), {'queens_kept', 'center_opened'});
  });

  test('specific sacrifice kinds', () {
    expect(ids('жертва качества'), {'exchange_sacrifice'});
    expect(ids('пожертвовать коня на f7'), {'piece_sacrifice'});
    expect(ids('жертва ферзя с матом'), {'queen_sacrifice', 'mate'});
    expect(ids('гамбитная игра'), {'pawn_sacrifice'});
    expect(ids('жертва качества за пешку'), {'exchange_sacrifice'});
  });

  test('negation of sacrifices and trades', () {
    expect(ids('без жертв, спокойная игра'), {'!sacrifice', 'quiet'});
    expect(ids('не меняться, сохранить напряжение'), contains('!simplification'));
  });

  test('open a specific file', () {
    expect(ids('вскрыть линию f против короля'), containsAll(['open_file:f', 'king_attack']));
    expect(ids('открыть вертикаль h'), contains('open_file:h'));
    expect(ids('play on the open c-file'), contains('open_file:c'));
  });

  test('«мат» does not fire on «материал», «шах» not on «шахматы»', () {
    expect(ids('выиграть материал'), {'material_advantage'});
    expect(ids('шахматная партия'), isEmpty);
    expect(ids('матовая атака'), containsAll(['mate', 'king_attack']));
    expect(ids('серия шахов'), {'checks'});
  });

  test('winning a pawn is material, not a general "winning" wish', () {
    expect(ids('выиграть пешку'), {'extra_pawn'});
    expect(ids('выигрывающий вариант'), {'winning'});
  });

  test('English queries', () {
    expect(ids('pawn sacrifice for a kingside attack'), {'pawn_sacrifice', 'king_attack'});
    expect(ids('avoid trading queens and open the center'), {'queens_kept', 'center_opened'});
    expect(ids('quiet endgame a pawn up'), {'quiet', 'endgame', 'extra_pawn'});
  });

  test('labels are human readable', () {
    final i = QueryIntentParser.parse('избежать размена ферзей и вскрыть центр');
    expect(i.map((e) => e.label), containsAll(['сохранить ферзей', 'вскрытие центра']));
  });

  test('everyday wordings: queen a pawn, a bishop shut in by its pawns, an equal position', () {
    List<String> ids(String q) => [for (final i in QueryIntentParser.parse(q)) i.id];
    expect(ids('провести пешку в дамки'), contains(Intents.promotion));
    expect(ids('чтобы у соперника остался слон, запертый своими пешками'), contains(Intents.badBishop));
    expect(ids('равная позиция'), contains(Intents.equal));
  });
}
