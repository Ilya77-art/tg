import 'package:dartchess/dartchess.dart';

/// Events witnessed on a legal move, shared by root selection, replay and coaching.
/// Conditions involving a reply are only confirmed on a replayed sequence.
abstract final class BoardIdeas {
  static const labels = {
    'doubled_rooks': 'сдвоение ладей',
    'seventh': 'ладья на седьмой',
    'pigs': 'две ладьи на седьмой',
    'rook_lift': 'подъём ладьи',
    'open_rook': 'ладья на открытой линии',
    'behind_passer': 'ладья позади проходной',
    'blockade': 'блокада проходной',
    'protected_passer': 'защищённая проходная',
    'connected_passers': 'связанные проходные',
    'passer_push': 'продвижение проходной',
    'opposition': 'оппозиция',
    'cutoff': 'отсечение короля',
    'luft': 'форточка',
    'fianchetto': 'фианкетто',
    'battery': 'батарея ферзя и слона',
    'central_knight': 'централизация коня',
    'en_passant': 'взятие на проходе',
    'underpromotion': 'слабое превращение',
    'interpose': 'перекрытие шаха',
    'zwischenzug': 'промежуточный ход',
    'clearance': 'освобождение поля',
    'deflection': 'отвлечение защитника',
    'remove_guard': 'устранение защитника',
    'outside_passer': 'отдалённая проходная',
  };

  static bool passed(Board b, Side side, Square s) {
    final sign = side == Side.white ? 1 : -1;
    return !b.piecesOf(side.opposite, Role.pawn).squares.any(
      (t) => (t.file - s.file).abs() <= 1 && (t.rank - s.rank) * sign > 0,
    );
  }

  static Map<String, String> after(Position before, NormalMove m, Position next) {
    final out = <String, String>{};
    final side = before.turn, enemy = side.opposite;
    final old = before.board, b = next.board;
    final to = m.to, from = m.from;
    final role = old.roleAt(from);
    final us = b.kingOf(side)!, them = b.kingOf(enemy)!;
    final sign = side == Side.white ? 1 : -1;
    int row(Square s) => side == Side.white ? s.rank + 1 : 8 - s.rank;
    bool clear(Square a, Square z) => (between(a, z) & b.occupied).isEmpty;
    final path = '${from.name}–${to.name}';
    final pawns = b.piecesOf(side, Role.pawn).squares;
    final theirs = b.piecesOf(enemy, Role.pawn).squares;
    if (role == Role.king && (from.file - to.file).abs() >= 2) return out;
    if (before.isCheck && role != Role.king && old.pieceAt(to) == null &&
        before.checkers.squares.any((s) => between(us, s).has(to))) {
      out['interpose'] = 'Ход $path закрывает короля на ${us.name} от шаха.';
    }
    if (m.promotion != null && m.promotion != Role.queen) {
      out['underpromotion'] = 'На ${to.name} появляется ${m.promotion!.uppercaseLetter} вместо ферзя.';
    }
    if (role == Role.pawn) {
      if (from.file != to.file && old.pieceAt(to) == null) {
        out['en_passant'] = 'При взятии $path пешка соперника уходит с ${to.file.name}${from.name[1]}.';
      }
      if (row(us) == 1 && (us.file <= 2 || us.file >= 5) && row(from) == 2 && (us.file - from.file).abs() <= 1 &&
          b.attacksTo(from, enemy).isEmpty && !next.isCheckmate) {
        out['luft'] = 'Пешка освобождает королю безопасное поле ${from.name} на случай шаха.';
      }
      if (m.promotion == null && passed(b, side, to)) {
        if (passed(old, side, from)) {
          out['passer_push'] = 'Проходная идёт на ${to.name}. До поля превращения осталось ${8 - row(to)} кл.';
        }
        final guard = (pawnAttacks(enemy, to) & b.piecesOf(side, Role.pawn)).first;
        if (guard != null) {
          out['protected_passer'] = 'Пешка ${guard.name} защищает проходную на ${to.name}.';
        }
        for (final p in pawns) {
          if ((p.file - to.file).abs() == 1 && (p.rank - to.rank).abs() <= 1 && passed(b, side, p)) {
            out['connected_passers'] = 'Проходные ${p.name} и ${to.name} могут продвигаться вместе.';
            break;
          }
        }
        if ((to.file <= 1 || to.file >= 6) && b.pawns.size > 1 &&
            b.pawns.squares.every((s) => s == to || (to.file <= 1 ? s.file - to.file : to.file - s.file) >= 3)) {
          out['outside_passer'] = 'Пешка ${to.name} может отвлечь короля от остальных пешек.';
        }
      }
    }
    if (role != Role.pawn) {
      for (final p in theirs) {
        if (p.file == to.file && p.rank - to.rank == sign && passed(b, enemy, p)) {
          out['blockade'] = 'Фигура на ${to.name} останавливает проходную ${p.name}.';
        }
      }
    }
    if (role == Role.knight && (to.file == 3 || to.file == 4) && (row(to) == 4 || row(to) == 5)) {
      out['central_knight'] = 'С ${to.name} конь контролирует поля на обоих флангах.';
    }
    if (role == Role.bishop && row(to) == 2 && row(from) == 1 &&
        ((to.file == 1 && from.file == 2) || (to.file == 6 && from.file == 5))) {
      out['fianchetto'] = 'Слон выходит на большую диагональ через ${to.name}.';
    }
    if (role == Role.queen || role == Role.bishop) {
      for (final s in b.piecesOf(side, role == Role.queen ? Role.bishop : Role.queen).squares) {
        if ((s.file - to.file).abs() == (s.rank - to.rank).abs() && clear(s, to)) {
          out['battery'] = 'Ферзь и слон на ${s.name} и ${to.name} действуют по одной диагонали.';
        }
      }
    }
    if (role == Role.king && b.queens.isEmpty && b.rooks.isEmpty &&
        ((us.file == them.file && (us.rank - them.rank).abs() == 2) ||
         (us.rank == them.rank && (us.file - them.file).abs() == 2)) && clear(us, them)) {
      out['opposition'] = 'Между королями ${us.name} и ${them.name} одно поле. Теперь ход соперника.';
    }
    if (role != Role.rook) return out;
    if (row(to) == 7 && row(from) != 7) {
      out['seventh'] = 'Ладья $path вторгается в тыл, где может атаковать пешки сбоку.';
    }
    if (row(from) <= 2 && (row(to) == 3 || row(to) == 4) && b.queens.isNotEmpty &&
        old.pieceAt(to) == null &&
        attacks(b.pieceAt(to)!, to, b.occupied).squares.any((s) => (s.file - to.file).abs() >= 2 && b.pieceAt(s) == null)) {
      out['rook_lift'] = 'После $path ладью можно перебросить вдоль горизонтали.';
    }
    if (from.file != to.file && !b.pawns.squares.any((s) => s.file == to.file)) {
      out['open_rook'] = 'На вертикали ${to.file.name} нет пешек. Ладья занимает её ходом $path.';
    }
    for (final r in b.piecesOf(side, Role.rook).squares) {
      if (r == to) continue;
      if (row(to) == 7 && row(r) == 7 && row(from) != 7) {
        out['pigs'] = 'Обе ладьи проникли в тыл на ${r.name} и ${to.name}.';
      }
      if (r.file == to.file && from.file != to.file && clear(r, to)) {
        out['doubled_rooks'] = 'Ладьи на ${r.name} и ${to.name} поддерживают друг друга по вертикали ${r.file.name}.';
      }
    }
    for (final p in b.pawns.squares) {
      final owner = b.sideAt(p)!;
      if (!passed(b, owner, p)) continue;
      if (to.file == p.file && (p.rank - to.rank) * (owner == side ? sign : -sign) > 0 && clear(to, p) &&
          (from.file != to.file || (between(from, p) & old.occupied).isNotEmpty)) {
        final task = owner == side ? 'поддерживает свою' : 'атакует чужую';
        out['behind_passer'] = 'Ладья с ${to.name} $task проходную ${p.name} с тыла.';
      }
      if (owner == side && b.queens.isEmpty && (them.file - to.file) * (p.file - to.file) < 0 &&
          from.file != to.file && (them.file - to.file).abs() >= 2 &&
          !b.occupied.squares.any((s) => s != to && s.file == to.file)) {
        out['cutoff'] = 'Ладья контролирует вертикаль ${to.file.name} между королём ${them.name} и проходной ${p.name}.';
      }
    }
    return out;
  }

  /// Require the follow-up in the actual line before naming a tactical combination.
  static Map<String, String> sequence(List<Position> positions, List<NormalMove> moves, int i) {
    final out = <String, String>{};
    if (i + 2 >= moves.length) return out;
    final before = positions[i], after = positions[i + 1], reply = positions[i + 2];
    final first = moves[i], answer = moves[i + 1], follow = moves[i + 2];
    final opp = before.turn.opposite;
    final target = follow.to;
    if (i > 0 && after.isCheck && first.to != moves[i - 1].to && target == moves[i - 1].to &&
        positions[i - 1].board.sideAt(target) == before.turn && reply.board.sideAt(target) == opp &&
        answer.from != target && answer.to != target && before.board.attacksTo(target, before.turn).isNotEmpty) {
      out['zwischenzug'] = 'Перед ответным взятием на ${target.name} вставлен шах с ходом на ${first.to.name}.';
    }
    if (target == first.from && follow.from != first.to && answer.to != target &&
        reply.board.pieceAt(target) == null && (positions[i + 3].isCheck || follow.promotion != null)) {
      out['clearance'] = 'Поле ${target.name} освобождено для следующего хода другой фигуры.';
    }
    if (before.board.sideAt(target) != opp || reply.board.sideAt(target) != opp ||
        answer.from == target || answer.to == target || first.to == target) return out;
    final guards = before.board.attacksTo(target, opp);
    if (guards.size != 1 || reply.board.attacksTo(target, opp).isNotEmpty) return out;
    final guard = guards.first!;
    if (guard == first.to) {
      out['remove_guard'] = 'После взятия защитника ${guard.name} удаётся забрать фигуру на ${target.name}.';
    } else if (guard == answer.from && (answer.to == first.to || after.isCheck ||
        after.board.attacksTo(guard, before.turn).has(first.to))) {
      out['deflection'] = 'Защитник уходит с ${guard.name}, и цель на ${target.name} остаётся без защиты.';
    }
    return out;
  }
}
