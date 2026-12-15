import 'package:chess_lens/core/chess/desktop_book.dart';
import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('Import games with alternate lines, comments, repetitions and malformed records', () {
    final book=DesktopBook.parse('''
[White "Анна"]
[Black "Ольга"]
[Date "2020.01.01"]
[Result "1-0"]

1. Nf3 Nf6 2. Ng1 Ng8 3. e4 {текст
[Event "inside comment"]
} e5 (3... c5) 1-0

[Event "Invalid"]
1. e5 *

[White "Антон"]
[Black "Максим"]
[Date "2019.01.01"]
[Result "0-1"]
1. d4 d5 0-1
''');
    expect(book.skipped,1);
    expect(book.games.length,2);
    expect(book.find('анна 2020').single.game.title,'Анна – Ольга');
    expect(book.find('',fen:GameTree().rootFen),hasLength(2));
    final after=GameTree.fromPgn('1. e4 *').mainline().first.fen;
    expect(book.find('',fen:after).single.ply,5);
    expect(book.find('',fen:after.replaceFirst(' b ',' w ')),isEmpty);
    expect(book.games.first.moves[4].children.length,2);
    expect(DesktopBook.parse('1. e4 e5 *\n\n1. d4 d5 *').games,hasLength(2));
  });

  test('championship index returns only one mainline hit per game', () {
    final db=DesktopBook.masters();
    expect(db.find('',fen:GameTree().rootFen),hasLength(134));
    expect(db.games.fold<int>(0,(n,g)=>n+g.moves.length),12108);
    expect(db.find('крамник 2008'),isNotEmpty);
  });
}
