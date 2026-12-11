import 'package:dartchess/dartchess.dart';

import '../search/why_not.dart';

/// The offline router: what a request asks for, read by rules. It answers
/// at once and needs no model, so explicit requests («почему нельзя Nxe5?»,
/// «какие здесь планы?», «найди новинку») never wait for one.
abstract final class RuleRouter {
  static final _plans = RegExp(
    r'^(?:а\s+)?(?:(?:какие|какой|каков|что\s+за)\s+)?(?:(?:здесь|тут)\s+)?(?:планы?|план\s+игры)'
    r'(?:\s+(?:здесь|тут|у\s+\S+|в\s+этой\s+позиции))?\s*[?!.]*$'
    // (\w and \b know only Latin letters.)
    r'|^сравн[а-яё]*\s+планы?(?:\s|[?!.]|$)'
    r'|^(?:а\s+)?что\s+(?:(?:здесь|тут|теперь)\s+)?делать(?:\s|[?!.]|$)'
    r'|^(?:а\s+)?как\s+(?:(?:здесь|тут|теперь)\s+)?(?:играть|продолжать)(?:\s|[?!.]|$)',
    caseSensitive: false,
  );

  /// «Какие здесь планы?», «сравни планы», «что делать?».
  static bool isPlans(String query) => _plans.hasMatch(query.trim());

  static final _novelty = RegExp(
    r'(?:^|\s)(?:новинк[а-яё]*|сюрприз[а-яё]*|(?:редк|необычн|ядовит)[а-яё]*\s+(?:ход|продолжени)[а-яё]*)'
    r'(?:\s|[?!.,]|$)',
    caseSensitive: false,
  );

  /// «Найди новинку», «есть ли здесь редкий ход?», «сюрприз для соперника».
  static bool isNovelty(String query) => _novelty.hasMatch(query.trim());

  static final _whyNot = RegExp(
    r'^(?:а\s+)?(?:почему\s+(?:нельзя|не|плохо|бы\s+не)(?:\s+сыграть)?|что\s+(?:если|будет\s+после)|если)\s+(.+?)\s*[?!.]*$',
    caseSensitive: false,
  );

  /// The move (UCI) that a query like «почему нельзя Nxe5?» or «а если
  /// Кf6» asks about, if it is legal in [fen].
  static String? whyNotMove(String query, String fen) {
    final m = _whyNot.firstMatch(query.trim());
    if (m == null) return null;
    final rest = m[1]!.toLowerCase();
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    // «рокировка», «длинная рокировка», «рокироваться».
    if (RegExp(r'рокиров').hasMatch(rest)) {
      final long = rest.contains('длинн');
      return WhyNotService.parseMove(fen, long ? 'O-O-O' : 'O-O');
    }
    // «взять на e5», «бить на f7»: a capture there, by the cheapest piece.
    final take = RegExp(r'(?:взять|брать|бить|побить|съесть|размен[а-яё]*)\s+(?:на\s+)?([a-hасе][1-8])')
        .firstMatch(rest);
    if (take != null) {
      final to = Square.parse(
        take[1]!.replaceAllMapped(RegExp('[асе]'), (x) => const {'а': 'a', 'с': 'c', 'е': 'e'}[x[0]]!),
      );
      if (to != null && pos.board.pieceAt(to) != null) {
        NormalMove? cheapest;
        int value(Role r) =>
            const {Role.pawn: 1, Role.knight: 3, Role.bishop: 3, Role.rook: 5, Role.queen: 9, Role.king: 99}[r]!;
        for (final e in pos.legalMoves.entries) {
          if (!e.value.has(to)) continue;
          final mv = NormalMove(from: e.key, to: to);
          final role = pos.board.roleAt(e.key)!;
          if (cheapest == null || value(role) < value(pos.board.roleAt(cheapest.from)!)) cheapest = mv;
        }
        if (cheapest != null) {
          final promo =
              pos.board.roleAt(cheapest.from) == Role.pawn && (to.rank == Rank.first || to.rank == Rank.eighth);
          return (promo ? NormalMove(from: cheapest.from, to: to, promotion: Role.queen) : cheapest).uci;
        }
      }
    }
    final words = m[1]!.split(RegExp(r'\s+'));
    // «почему нельзя 12. f4», «почему не Кf6 сразу»: try the move words.
    for (var i = 0; i < words.length; i++) {
      final w = words[i];
      final uci =
          WhyNotService.parseMove(fen, w) ??
          (i + 1 < words.length && RegExp(r'^\d+\.+$').hasMatch(w) ? WhyNotService.parseMove(fen, words[i + 1]) : null);
      if (uci != null) return uci;
    }
    return null;
  }
}
