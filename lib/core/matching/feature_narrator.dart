import '../features/feature_tags.dart';
import '../features/position_features.dart';
import 'query_intents.dart';

/// Builds Russian titles/explanations from feature profiles without any LLM.
///
/// Used in the deterministic fallback mode and as the "facts" block of the
/// detailed view, so the user can always see what the explanation is based on.
abstract final class FeatureNarrator {
  static String side(bool white) => white ? 'белые' : 'чёрные';
  static String sideGen(bool white) => white ? 'белых' : 'чёрных';
  static String sideCap(bool white) => white ? 'Белые' : 'Чёрные';

  static const _kindAcc = {
    'pawn': 'пешку',
    'exchange': 'качество',
    'piece': 'фигуру',
    'rook': 'ладью',
    'queen': 'ферзя',
  };

  static const _kindGen = {
    'pawn': 'пешки',
    'exchange': 'качества',
    'piece': 'фигуры',
    'rook': 'ладьи',
    'queen': 'ферзя',
  };

  static const _endgameRu = {
    'pawn_endgame': 'пешечный эндшпиль',
    'rook_endgame': 'ладейный эндшпиль',
    'bishop_endgame': 'слоновый эндшпиль',
    'knight_endgame': 'коневой эндшпиль',
    'queen_endgame': 'ферзевый эндшпиль',
    'minor_piece_endgame': 'эндшпиль с лёгкими фигурами',
    'rook_and_minor_endgame': 'эндшпиль ладей и лёгких фигур',
    'mixed_endgame': 'эндшпиль',
  };

  static String evalVerdict(LineProfile p) {
    final e = p.evalForMoverCp;
    final w = p.moverWhite;
    if (p.score.mate != null) {
      final m = p.score.mate!;
      return m > 0 ? 'мат в $m за белых' : 'мат в ${-m} за чёрных';
    }
    if (e >= 300) return 'решающий перевес ${sideGen(w)}';
    if (e >= 150) return 'заметный перевес ${sideGen(w)}';
    if (e >= 60) return 'небольшой перевес ${sideGen(w)}';
    if (e > -60) return 'примерное равенство';
    if (e > -150) return 'небольшой перевес ${sideGen(!w)}';
    if (e > -300) return 'заметный перевес ${sideGen(!w)}';
    return 'решающий перевес ${sideGen(!w)}';
  }

  /// Short title, ≤ ~60 chars.
  static String title(LineProfile p, {List<QueryIntent> matched = const []}) {
    final first = p.sanList.isEmpty ? '' : _firstMove(p);
    for (final i in matched.where((i) => !i.negated)) {
      final t = planTitle(p, i.id);
      if (t != null) return t;
    }
    final sac = p.material.sacrifices.where((s) => s.byWhite == p.moverWhite).firstOrNull;
    if (sac != null) {
      final what = _kindGen[sac.kind] ?? 'материала';
      final t = sac.temporary ? 'Временная жертва' : 'Жертва';
      final goal = p.hasTag(FeatureTags.kingAttack)
          ? ' ради атаки'
          : (p.pawns.centerOpened ? ' за вскрытие центра' : '');
      return '$t $what$goal: ${sac.atMove ?? first}';
    }
    final bad = p.material.unsoundSacrifices.where((s) => s.byWhite == p.moverWhite).firstOrNull;
    if (bad != null) {
      return 'Некорректная жертва ${_kindGen[bad.kind] ?? 'материала'}: ${bad.atMove ?? first}';
    }
    if (p.tactics.mateInLine) {
      final smothered = p.tactics.ofType('smothered_mate').any((m) => m.byWhite == p.moverWhite);
      return smothered ? 'Спёртый мат: $first' : 'Форсированный мат: $first';
    }
    final fork = p.tactics.ofType('fork').where((m) => m.byWhite == p.moverWhite).firstOrNull;
    if (fork != null) return 'Вилка и выигрыш материала: $first';
    if (p.hasTag(FeatureTags.kingAttack)) return 'Атака на короля: $first';
    if (p.material.queensTraded && p.phaseEnd == 'endgame') {
      final eg = _endgameRu[p.endgameType] ?? 'эндшпиль';
      return p.hasTag(FeatureTags.extraPawn)
          ? 'Размен ферзей и $eg с лишней пешкой'
          : 'Размен ферзей и переход в $eg';
    }
    if (p.phaseEnd == 'endgame' && p.hasTag(FeatureTags.extraPawn)) {
      final eg = _endgameRu[p.endgameType] ?? 'эндшпиль';
      return '${_capitalize(eg)} с лишней пешкой: $first';
    }
    if (p.pawns.centerOpened) return 'Вскрытие центра: $first';
    if (p.hasTag(FeatureTags.pawnStorm)) return 'Пешечный штурм: $first';
    for (final id in const [
      Intents.perpetual,
      Intents.minorityAttack,
      Intents.outpost,
      Intents.kingWalk,
      Intents.prophylaxis,
      Intents.fortress,
    ]) {
      final t = planTitle(p, id);
      if (t != null) return t;
    }
    if (matched.isNotEmpty) return '${_capitalize(matched.first.label)}: $first';
    if (p.rank == 1) return 'Лучший ход движка: $first';
    if (p.hasTag(FeatureTags.quiet)) return 'Спокойное продолжение: $first';
    return 'Вариант $first';
  }

  /// Title for a positional plan if [p] really contains it.
  static String? planTitle(LineProfile p, String intentId) {
    final first = p.sanList.isEmpty ? '' : _firstMove(p);
    final mine = p.strategy.of(p.moverWhite), theirs = p.strategy.of(!p.moverWhite);
    bool blow(String type) => p.tactics.ofType(type).any((m) => m.byWhite == p.moverWhite);
    return switch (intentId) {
      Intents.smotheredMate when blow('smothered_mate') => 'Спёртый мат: $first',
      Intents.backRankMate when blow('back_rank_mate') => 'Мат по последней горизонтали: $first',
      Intents.doubleCheck when blow('double_check') => 'Двойной шах: $first',
      Intents.skewer when blow('skewer') => 'Линейный удар: $first',
      Intents.discoveredAttack when blow('discovered_attack') || blow('discovered_check') =>
        'Вскрытое нападение: $first',
      Intents.trappedPiece when blow('trapped') => 'Ловля фигуры: $first',
      Intents.hangingPiece when blow('free_capture') => 'Забирает незащищённую фигуру: $first',
      Intents.perpetual when p.hasTag(FeatureTags.perpetual) => 'Вечный шах: $first',
      Intents.minorityAttack when mine.minorityAttack != null => 'Атака меньшинства: ${mine.minorityAttack}',
      Intents.outpost when mine.outposts.isNotEmpty =>
        'Форпост на ${mine.outposts.first.substring(1)}: $first',
      Intents.weakSquares when theirs.newHoles.isNotEmpty => 'Слабые поля ${theirs.newHoles.take(2).join(', ')}: $first',
      Intents.badBishop when theirs.badBishop => 'Плохой слон у соперника: $first',
      Intents.oppositeBishops when p.strategy.oppositeBishops => 'Разноцветные слоны: $first',
      Intents.kingWalk when mine.kingWalk != null => 'Поход короля: ${mine.kingWalk}',
      Intents.prophylaxis when p.strategy.prophylaxis != null => 'Профилактика: $first',
      Intents.fortress when p.hasTag(FeatureTags.fortress) => 'Защита без материала: $first',
      Intents.kingInCenter when p.hasTag(FeatureTags.enemyKingInCenter) =>
        'Король ${sideGen(!p.moverWhite)} застрял в центре: $first',
      Intents.minorTrade when p.material.minorTrades > 0 => 'Размен лёгких фигур: $first',
      Intents.rookTrade when p.material.rookTrades > 0 => 'Размен ладей: $first',
      Intents.stalemate when p.tactics.stalemateInLine => 'Пат: $first',
      Intents.backwardPawn when (p.delta?.side(!p.moverWhite).backwardGained.isNotEmpty ?? false) =>
        'Отсталая пешка ${p.delta!.side(!p.moverWhite).backwardGained.first}: $first',
      Intents.halfOpenFile when (p.delta?.side(p.moverWhite).halfOpenFilesGained.isNotEmpty ?? false) =>
        'Полуоткрытая линия ${p.delta!.side(p.moverWhite).halfOpenFilesGained.first}: $first',
      Intents.pawnMajority when p.delta?.side(p.moverWhite).majorityAfter != null =>
        'Пешечное большинство на ${p.delta!.side(p.moverWhite).majorityAfter!.startsWith('queenside') ? 'ферзевом' : 'королевском'} фланге: $first',
      Intents.development when mine.developed > 0 => 'Развитие: $first',
      Intents.centralization when mine.centralEnd > mine.centralStart => 'Централизация: $first',
      Intents.space when mine.advancedEnd > mine.advancedStart => 'Захват пространства: $first',
      _ => null,
    };
  }

  /// Sentences about positional plans.
  static List<String> planSentences(LineProfile p) {
    final out = <String>[];
    final w = p.moverWhite;
    final mine = p.strategy.of(w), theirs = p.strategy.of(!w);
    if (p.hasTag(FeatureTags.perpetual)) out.add('${sideCap(w)} дают вечный шах.');
    if (mine.minorityAttack != null) {
      out.add('${sideCap(w)} начинают атаку меньшинства ходом ${mine.minorityAttack}.');
    }
    if (mine.outposts.isNotEmpty) {
      out.add('${_capitalize(mine.outposts.map((o) => '${_pieceRu[o[0]]} на ${o.substring(1)}').join(', '))} — на форпосте.');
    }
    if (theirs.newHoles.isNotEmpty) out.add('У ${sideGen(!w)} появляются слабые поля ${theirs.newHoles.join(', ')}.');
    if (theirs.badBishop) out.add('У ${sideGen(!w)} остаётся плохой слон, запертый своими пешками.');
    if (p.strategy.oppositeBishops) out.add('На доске разноцветные слоны.');
    if (mine.kingWalk != null) out.add('Король ${sideGen(w)} идёт вперёд: ${mine.kingWalk}.');
    if (p.strategy.prophylaxis != null) out.add('Профилактика: ${p.strategy.prophylaxis}.');
    if (p.hasTag(FeatureTags.fortress)) out.add('${sideCap(w)} держат позицию, несмотря на нехватку материала.');
    return out;
  }

  static const _pieceRu = {'N': 'конь', 'B': 'слон'};

  /// 2–4 sentences grounded only in computed features.
  static String explanation(LineProfile p, {int maxSentences = 4}) {
    final s = <String>[];
    final w = p.moverWhite;
    s.add('После ${_firstMoves(p, 4)} оценка ${_ru(p.score.format())} — ${evalVerdict(p)}.');

    for (final sac in p.material.sacrifices) {
      final what = _kindAcc[sac.kind] ?? 'материал';
      final at = sac.atMove != null ? ' ходом ${sac.atMove}' : '';
      s.add(sac.temporary
          ? '${sideCap(sac.byWhite)} временно отдают $what$at, но материал возвращается.'
          : '${sideCap(sac.byWhite)} жертвуют $what$at.');
    }
    for (final sac in p.material.unsoundSacrifices) {
      final what = _kindAcc[sac.kind] ?? 'материал';
      final at = sac.atMove != null ? ' ходом ${sac.atMove}' : '';
      s.add('${sideCap(sac.byWhite)} отдают $what$at, но Stockfish не видит компенсации: '
          'вариант хуже лучшего на ${_ru((p.evalLossCp / 100).toStringAsFixed(1))}.');
    }

    final enemy = p.king(!w);
    final checks = p.tactics.checksBy(w);
    if (p.hasTag(FeatureTags.kingAttack)) {
      final parts = <String>[];
      if (checks > 0) parts.add('$checks ${_plural(checks, 'шах', 'шаха', 'шахов')}');
      if (enemy.openFilesNearKing.isNotEmpty) {
        parts.add('открыты линии ${enemy.openFilesNearKing.join(', ')} у короля');
      }
      if (enemy.zoneAttackers > 0) parts.add('${_pieces(enemy.zoneAttackers)} зону короля');
      s.add('Атака на короля ${sideGen(!w)}${parts.isEmpty ? '' : ': ${parts.join(', ')}'}.');
    }

    if (p.material.queensTraded) {
      s.add(p.phaseEnd == 'endgame'
          ? 'Ферзи разменены, возникает ${_endgameRu[p.endgameType] ?? 'эндшпиль'} (${p.material.summaryEnd}).'
          : 'Ферзи разменены.');
    } else if (p.material.totalTrades >= 2) {
      s.add('Происходит ${p.material.totalTrades} ${_plural(p.material.totalTrades, 'размен', 'размена', 'разменов')} фигур.');
    }

    final pawnBits = <String>[];
    if (p.pawns.centerOpened) pawnBits.add('вскрывается центр');
    final opened = p.pawns.filesOpened.where((f) => f != 'd' && f != 'e' || !p.pawns.centerOpened).toList();
    if (opened.isNotEmpty) pawnBits.add('открываются вертикали ${opened.join(', ')}');
    final passed = p.pawns.of(w).newPassed;
    if (passed.isNotEmpty) pawnBits.add('у ${sideGen(w)} появляется проходная ${passed.join(', ')}');
    if (p.pawns.stormBy != null) pawnBits.add('${p.pawns.stormBy == 'white' ? 'белые' : 'чёрные'} ведут пешечный штурм');
    if (pawnBits.isNotEmpty) s.add('${_capitalize(pawnBits.join(', '))}.');

    final tactics = <String>[];
    for (final m in p.tactics.markers) {
      final t = switch (m.type) {
        'fork' => 'вилка (${m.text})',
        'pin' => 'связка (${m.text})',
        'discovered_check' => 'вскрытый шах (${m.text})',
        'discovered_attack' => 'вскрытое нападение (${m.text})',
        'double_check' || 'skewer' => m.text,
        'trapped' => 'ловля фигуры (${m.text})',
        'smothered_mate' || 'back_rank_mate' => m.text,
        'promotion' => 'превращение пешки',
        _ => null,
      };
      if (t != null && !tactics.contains(t)) tactics.add(t);
    }
    if (tactics.isNotEmpty) s.add('Тактика: ${tactics.take(2).join('; ')}.');
    // One fact about what changed on the board that was not said above.
    final change = p.delta?.structuralSentences().firstWhere(
      (x) => _deltaWords.any(x.contains) && !s.any((y) => y.contains(x.split(' ').last.replaceAll('.', ''))),
      orElse: () => '',
    );
    if (change != null && change.isNotEmpty) s.add(change);
    s.addAll(planSentences(p));

    if (p.evalLossCp >= 120) {
      s.add('Это на ${_ru((p.evalLossCp / 100).toStringAsFixed(1))} пешки хуже лучшего варианта движка.');
    }
    return s.take(maxSentences).join(' ');
  }

  /// Bullet list of facts for the detailed sheet.
  static List<String> facts(LineProfile p) {
    final f = <String>[
      'Оценка: ${p.score.format()} (${evalVerdict(p)}), глубина варианта ${p.plies} полуходов',
      'Материал: ${p.material.balanceStart >= 0 ? '+' : ''}${p.material.balanceStart} → '
          '${p.material.balanceEnd >= 0 ? '+' : ''}${p.material.balanceEnd} (${p.material.summaryEnd})',
      'Король белых: ${_kingRu(p.kingWhite)}',
      'Король чёрных: ${_kingRu(p.kingBlack)}',
      'Шахи: белые ${p.tactics.checksWhite}, чёрные ${p.tactics.checksBlack}; '
          'взятия: ${p.tactics.capturesWhite + p.tactics.capturesBlack}',
    ];
    final wp = p.pawns.white, bp = p.pawns.black;
    String pawnLine(String who, PawnSideProfile x) {
      final parts = <String>[
        if (x.passed.isNotEmpty) 'проходные ${x.passed.join(', ')}',
        if (x.isolated.isNotEmpty) 'изолированные ${x.isolated.join(', ')}',
        if (x.doubledFiles.isNotEmpty) 'сдвоенные на ${x.doubledFiles.join(', ')}',
      ];
      return 'Пешки $who: ${x.count}${parts.isEmpty ? '' : ' — ${parts.join('; ')}'}';
    }

    f
      ..add(pawnLine('белых', wp))
      ..add(pawnLine('чёрных', bp));
    if (p.pawns.filesOpened.isNotEmpty) f.add('Вскрытые линии: ${p.pawns.filesOpened.join(', ')}');
    for (final m in p.tactics.markers.take(5)) {
      f.add('Тактика (${m.type}): ${m.text}');
    }
    if (p.phaseEnd == 'endgame') f.add('Финал варианта: ${_endgameRu[p.endgameType] ?? 'эндшпиль'}');
    f.addAll(planSentences(p).map((x) => x.endsWith('.') ? x.substring(0, x.length - 1) : x));
    for (final x in p.delta?.structuralSentences() ?? const <String>[]) {
      f.add('Изменилось: ${x.endsWith('.') ? x.substring(0, x.length - 1) : x}');
    }
    if (p.origin != null) f.add('Партия: ${p.origin}');
    return f;
  }

  /// What a delta sentence must be about to be worth a place in a short
  /// explanation.
  static const _deltaWords = ['форпост', 'ослаб', 'изолированн', 'отсталая', 'большинство', 'диагональ', 'вытянут'];

  static String _kingRu(KingSafety k) {
    final status = switch (k.status) {
      'castled_kingside' => 'короткая рокировка',
      'castled_queenside' => 'длинная рокировка',
      'uncastled' => 'не рокирован (право сохраняется)',
      'center' => 'застрял в центре',
      'exposed' => 'вышел из укрытия',
      'active' => 'активен',
      _ => k.status,
    };
    final open = k.openFilesNearKing.isEmpty ? '' : ', открытые линии ${k.openFilesNearKing.join(', ')}';
    return '${k.square}, $status, щит из ${k.pawnShield} пешек$open, уязвимость ${k.exposure}/10';
  }

  static String _firstMove(LineProfile p) => p.movesSan.split(' ').take(2).join(' ');

  static String _firstMoves(LineProfile p, int plies) {
    final tokens = p.movesSan.split(' ');
    // tokens interleave numbers and moves; count only SAN tokens
    final out = <String>[];
    var n = 0;
    for (final t in tokens) {
      out.add(t);
      if (!t.endsWith('.')) n++;
      if (n >= plies) break;
    }
    return out.join(' ');
  }

  static String _capitalize(String s) => s.isEmpty ? s : s[0].toUpperCase() + s.substring(1);

  static String _plural(int n, String one, String few, String many) {
    final m10 = n % 10, m100 = n % 100;
    if (m10 == 1 && m100 != 11) return one;
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
    return many;
  }
}

/// Russian decimal comma: «+0,71».
String _ru(String number) => number.replaceAll('.', ',');

/// «1 фигура атакует», «3 фигуры атакуют», «5 фигур атакуют».
String _pieces(int n) {
  final ten = n % 10, hundred = n % 100;
  if (ten == 1 && hundred != 11) return '$n фигура атакует';
  if (ten >= 2 && ten <= 4 && (hundred < 12 || hundred > 14)) return '$n фигуры атакуют';
  return '$n фигур атакуют';
}
