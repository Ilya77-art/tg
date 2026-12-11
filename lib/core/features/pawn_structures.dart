import 'package:dartchess/dartchess.dart';

/// A named pawn structure with the typical plans of both sides.
class PawnStructure {
  const PawnStructure({required this.id, required this.name, required this.whitePlan, required this.blackPlan});

  final String id;
  final String name;

  /// Typical plans, in Russian, for White and for Black.
  final String whitePlan;
  final String blackPlan;

  String planFor(Side side) => side == Side.white ? whitePlan : blackPlan;

  @override
  String toString() => 'PawnStructure($id)';
}

/// Recognises the classical pawn structures (Carlsbad, isolated queen pawn,
/// hanging pawns, Maroczy bind, Hedgehog, Stonewall, Benoni, King's Indian
/// closed centre, French chain, Scheveningen…) from the pawns alone.
///
/// Every pattern is described for "side A" and checked in both colour
/// orientations, so the reversed structures (a Carlsbad for Black, an
/// isolani of Black) are found too.
abstract final class PawnStructureClassifier {
  static PawnStructure? classify(Board board) {
    for (final t in _templates) {
      for (final aIsWhite in const [true, false]) {
        final v = _View(board, aIsWhite);
        if (t.test(v)) {
          return PawnStructure(
            id: t.id,
            // Squares in the name are seen from White: «d4» of side A is
            // «d5» when A is Black.
            name: aIsWhite || t.symmetric ? t.name : '${_mirror(t.name)} (за чёрных)',
            whitePlan: aIsWhite ? t.planA : t.planB,
            blackPlan: aIsWhite ? t.planB : t.planA,
          );
        }
      }
    }
    return null;
  }

  static final _templates = <_Template>[
    _Template(
      id: 'french',
      name: 'Французская цепь',
      // A: d4 e5 (no f5), B: d5 e6.
      test: (v) => v.a('d4') && v.a('e5') && v.b('d5') && v.b('e6'),
      planA: 'атака на королевском фланге (f4–f5, перевод фигур к королю), поддержка d4',
      planB: 'подрыв c5 под основание цепи d4, затем f6; давление на d4, плохой слон c8 разменять',
    ),
    _Template(
      id: 'kid_closed',
      name: 'Закрытый центр староиндийской',
      // A: d5 e4, B: d6 e5.
      test: (v) => v.a('d5') && v.a('e4') && v.b('d6') && v.b('e5') && !v.b('c5'),
      planA: 'игра на ферзевом фланге: c4–c5, b4, вскрытие линии c',
      planB: 'атака на королевском фланге: f5–f4, g5–g4, перевод коня на f4/h4',
    ),
    _Template(
      id: 'benoni',
      name: 'Структура Бенони',
      // A: d5 (+e4/e-pawn), B: c5 d6, no e-pawn for B.
      test: (v) => v.a('d5') && v.b('c5') && v.b('d6') && !v.bFile('e'),
      planA: 'прорыв e4–e5, конь на c4, сдерживание ферзевого перевеса чёрных',
      planB: 'пешечный перевес на ферзевом фланге: a6, b5; фигуры на e-линии, слон g7',
    ),
    _Template(
      id: 'czech_benoni',
      name: 'Закрытая Бенони',
      // A: c4 d5 e4, B: c5 d6 e5.
      test: (v) => v.a('d5') && v.a('e4') && v.a('c4') && v.b('c5') && v.b('d6') && v.b('e5'),
      planA: 'прорыв b4 или f4, манёвры за закрытым центром',
      planB: 'f5 и игра на королевском фланге; поле c5/e5 для фигур',
    ),
    _Template(
      id: 'stonewall',
      name: 'Стоунволл',
      // A: c3? d4 e3 f4.
      test: (v) => v.a('d4') && v.a('e3') && v.a('f4') && (v.a('c3') || v.a('c2')),
      planA: 'конь на e5, атака на королевском фланге (g4, Rf3–h3); слон c1 плохой — разменять',
      planB: 'размен на e5 или контроль e4; игра на ферзевом фланге c5, давление на полях e4 и c4',
    ),
    _Template(
      id: 'maroczy',
      name: 'Бинд Мароци',
      // A: c4 e4, no d-pawn; B: d6, no c-pawn.
      test: (v) => v.a('c4') && v.a('e4') && !v.aFile('d') && v.b('d6') && !v.bFile('c') && !v.b('e6'),
      planA: 'пространство в центре: не допускать b5 и d5; Be3, Qd2, Rc1, иногда f4',
      planB: 'подрывы b5 или d5, a6 и b5 после подготовки; размен фигур, контроль тёмных полей',
    ),
    _Template(
      id: 'hedgehog',
      name: 'Ёж',
      // A: c4 e4 no d; B: a6 b6 d6 e6 no c.
      test: (v) =>
          v.a('c4') && v.a('e4') && !v.aFile('d') && v.b('b6') && v.b('d6') && v.b('e6') && !v.bFile('c'),
      planA: 'сжать позицию: не допустить b5 и d5, давление по линии d на d6',
      planB: 'терпеливое маневрирование и подрывы d5 или b5 в нужный момент',
    ),
    _Template(
      id: 'scheveningen',
      name: 'Схевенинген (малый центр)',
      // A: e4, no d-pawn; B: d6 e6, no c-pawn.
      test: (v) => v.a('e4') && !v.aFile('d') && v.b('d6') && v.b('e6') && !v.bFile('c'),
      planA: 'атака на королевском фланге: f4, g4–g5, f5',
      planB: 'контригра на ферзевом фланге: a6, b5, линия c; подрыв d5 или e5',
    ),
    _Template(
      id: 'hanging',
      name: 'Висячие пешки',
      // A: c4 d4, no b- and e-pawns; B: no c-, d-pawns.
      test: (v) => v.a('c4') && v.a('d4') && !v.aFile('b') && !v.aFile('e') && !v.bFile('c') && !v.bFile('d'),
      planA: 'активность фигур, прорыв d5 или c5 в нужный момент, атака на короля',
      planB: 'давление на c4 и d4 (линии c и d), подрыв b5 или e5, вынудить одну из пешек продвинуться',
    ),
    _Template(
      id: 'iqp',
      name: 'Изолированная пешка d4',
      // A: d4, no c- and e-pawns; B: no d-pawn.
      test: (v) => v.a('d4') && !v.aFile('c') && !v.aFile('e') && !v.bFile('d'),
      planA: 'активные фигуры: конь на e5, атака на короля, прорыв d4–d5',
      planB: 'блокада на d5, размен фигур, давление на d4 и переход в эндшпиль',
    ),
    _Template(
      id: 'iqp_d5',
      name: 'Изолированная пешка d5',
      // A: d5 isolated (no c, e), B: no d-pawn — typical for Black after
      // the Tarrasch; for A = White it is rarer.
      test: (v) => v.a('d5') && !v.aFile('c') && !v.aFile('e') && !v.bFile('d'),
      planA: 'активные фигуры, контроль e4 и c4, атака на короля',
      planB: 'блокада на d4, размен фигур, давление на d5',
    ),
    _Template(
      id: 'carlsbad',
      name: 'Карлсбадская структура',
      // A: d4, no c-pawn; B: c6 d5, no e-pawn.
      test: (v) => v.a('d4') && !v.aFile('c') && v.b('d5') && v.b('c6') && !v.bFile('e'),
      planA: 'атака меньшинства: b4–b5 и размен на c6; или центральный прорыв e4',
      planB: 'игра на королевском фланге: Ne4, f5, перевод фигур к королю; контроль поля e4',
    ),
    _Template(
      id: 'slav',
      name: 'Славянский треугольник',
      // A: d4 c4; B: c6 d5 e6.
      test: (v) => v.a('d4') && v.a('c4') && v.b('c6') && v.b('d5') && v.b('e6'),
      planA: 'давление на d5, e4 или размен на d5 с переходом в Карлсбад',
      planB: 'подрывы c5 или e5, развитие слона c8 до e6',
    ),
    _Template(
      id: 'caro',
      name: 'Структура Каро-Канн',
      // A: d4 (no e-pawn), B: c6 e6, no d-pawn.
      test: (v) => v.a('d4') && !v.aFile('e') && v.b('c6') && v.b('e6') && !v.bFile('d'),
      planA: 'пространство и конь на e5, атака на королевском фланге после длинной рокировки соперника',
      planB: 'подрыв c5, конь на d5, прочная позиция и переход в эндшпиль',
    ),
    _Template(
      id: 'open_center',
      name: 'Открытый центр',
      symmetric: true,
      test: (v) => !v.aFile('d') && !v.aFile('e') && !v.bFile('d') && !v.bFile('e') && v.pawnCount >= 8,
      planA: 'быстрое развитие, открытые линии d и e для ладей, активность фигур',
      planB: 'быстрое развитие, открытые линии d и e для ладей, активность фигур',
    ),
  ];
}

class _Template {
  const _Template({
    required this.id,
    required this.name,
    required this.test,
    required this.planA,
    required this.planB,
    this.symmetric = false,
  });

  final String id;
  final String name;
  final bool Function(_View v) test;
  final String planA;
  final String planB;
  final bool symmetric;
}

/// Board seen from "side A": [a] and [b] take square names as if A were
/// White.
class _View {
  _View(this.board, this.aIsWhite);
  final Board board;
  final bool aIsWhite;

  Side get _sideA => aIsWhite ? Side.white : Side.black;

  Square _sq(String name) {
    final s = Square.fromName(name);
    return aIsWhite ? s : Square.fromCoords(s.file, Rank(7 - s.rank));
  }

  bool _pawnAt(String name, Side side) {
    final p = board.pieceAt(_sq(name));
    return p != null && p.role == Role.pawn && p.color == side;
  }

  bool a(String sq) => _pawnAt(sq, _sideA);
  bool b(String sq) => _pawnAt(sq, _sideA.opposite);

  bool _onFile(String f, Side side) {
    final file = File.fromName(f);
    return board.piecesOf(side, Role.pawn).squares.any((s) => s.file == file);
  }

  bool aFile(String f) => f.length == 1 && _onFile(f, _sideA);
  bool bFile(String f) => f.length == 1 && _onFile(f, _sideA.opposite);

  int get pawnCount => board.pawns.size;
}

String _mirror(String name) =>
    name.replaceAllMapped(RegExp(r'\b([a-h])([1-8])\b'), (m) => '${m[1]}${9 - int.parse(m[2]!)}');
