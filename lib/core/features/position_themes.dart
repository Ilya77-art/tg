import 'package:dartchess/dartchess.dart';

import 'pawn_structures.dart';

/// Conditions on a position, not claims about which player caused it.
abstract final class PositionThemes {
  static const labels = <String, String>{
    'french': 'французская цепь',
    'kid_closed': 'староиндийский центр',
    'benoni': 'структура Бенони',
    'czech_benoni': 'чешская Бенони',
    'stonewall': 'каменная стена',
    'maroczy': 'зажим Мароци',
    'hedgehog': 'структура ёж',
    'scheveningen': 'схевенинген',
    'hanging': 'висячие пешки',
    'iqp': 'изолятор на линии d',
    'carlsbad': 'карлсбадская структура',
    'slav': 'славянский треугольник',
    'caro': 'структура Каро-Канн',
    'open_center': 'центр без пешек',
    'pure_pawns': 'пешечный эндшпиль',
    'pure_rooks': 'ладейный эндшпиль',
    'pure_knights': 'коневой эндшпиль',
    'pure_bishops': 'слоновый эндшпиль',
    'pure_queens': 'ферзевый эндшпиль',
    'bishop_knight': 'слон против коня',
    'rook_bishop': 'ладья против слона',
    'rook_knight': 'ладья против коня',
    'queen_rook': 'ферзь против ладьи',
    'same_bishops': 'одноцветные слоны',
    'opposite_wings': 'короли на разных флангах',
    'locked_center': 'закрытый центр',
  };

  static Set<String> read(Board b) {
    final found = <String>{};
    final type = PawnStructureClassifier.classify(b)?.id;
    if (type != null) found.add(type == 'iqp_d5' ? 'iqp' : type);
    // The strategic template describes one typical IQP formation. A
    // literal search for an isolated d-pawn also applies in other structures.
    for (final side in Side.values) {
      final pawns = b.piecesOf(side, Role.pawn).squares;
      if (pawns.any((s) => s.file == 2 || s.file == 4)) continue;
      for (final pawn in pawns.where((s) => s.file == 3)) {
        found.add('iqp');
        found.add('iqp_d${pawn.rank + 1}');
      }
    }
    final wk = b.kingOf(Side.white)!, bk = b.kingOf(Side.black)!;
    if ((wk.file <= 2 && bk.file >= 5 || wk.file >= 5 && bk.file <= 2) &&
        wk.rank <= 1 && bk.rank >= 6) found.add('opposite_wings');
    final locked = b.piecesOf(Side.white, Role.pawn).squares.where((s) =>
        (s.file == 3 || s.file == 4) && s.rank < 7 &&
        b.piecesOf(Side.black, Role.pawn).has(Square.fromCoords(s.file, Rank(s.rank + 1))));
    if (locked.map((s) => s.file).toSet().length == 2) found.add('locked_center');

    final n = b.occupied.size - b.pawns.size - 2;
    if (n == 0 && b.pawns.isNotEmpty) found.add('pure_pawns');
    if (n == 0) return found;
    if (b.rooks.size == n) found.add('pure_rooks');
    if (b.knights.size == n) found.add('pure_knights');
    if (b.queens.size == n) found.add('pure_queens');
    if (b.bishops.size == n) {
      found.add('pure_bishops');
      if (n == 2 && b.piecesOf(Side.white, Role.bishop).size == 1 &&
          b.bishops.squares.map((s) => (s.file + s.rank) % 2).toSet().length == 1) {
        found.add('same_bishops');
      }
    }
    bool duel(Role a, Role z) => n == 2 && [Side.white, Side.black].any((s) =>
        b.piecesOf(s, a).size == 1 && b.piecesOf(s.opposite, z).size == 1);
    if (duel(Role.bishop, Role.knight)) found.add('bishop_knight');
    if (duel(Role.rook, Role.bishop)) found.add('rook_bishop');
    if (duel(Role.rook, Role.knight)) found.add('rook_knight');
    if (duel(Role.queen, Role.rook)) found.add('queen_rook');
    return found;
  }
}
