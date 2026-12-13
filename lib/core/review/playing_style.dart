import 'dart:convert';

import 'package:dartchess/dartchess.dart';

import '../features/position_delta.dart';
import '../features/position_feature_extractor.dart';
import '../plans/plan_comparer.dart';
import '../settings/kv_store.dart';
import 'game_review.dart';

/// Observations from explicitly selected games. No rating is inferred.
/// Compare accuracy on concrete attacking choices vs other decisions.
class PlayingStyle {
  PlayingStyle(this.store);
  final KvStore store;
  static const _key = 'style_v1';
  final _moves = <String, (bool, int)>{};
  bool enabled = true;

  int get count => _moves.length;
  int get active => _moves.values.where((x) => x.$1).length;
  int? accuracy(bool sharp) {
    final sample = _moves.values.where((x) => x.$1 == sharp).toList();
    if (sample.isEmpty) return null;
    return (sample.fold<int>(0, (n, x) => n + x.$2) / sample.length).round();
  }

  PlanRisk? get preference {
    if (!enabled || count < 12) return null;
    final a = accuracy(true), b = accuracy(false);
    if (active >= 4 && count - active >= 4 && a! + 10 < b!) return PlanRisk.low;
    if (active / count >= .4 && (a ?? 0) >= 85) return PlanRisk.high;
    if (active / count < .2 || (a ?? 0) < 70) return PlanRisk.low;
    return PlanRisk.medium;
  }

  String get summary {
    if (count == 0) return 'Для профиля разберите свою партию в разделе «Мои ошибки».';
    final a = accuracy(true), b = accuracy(false);
    final enough = active >= 4 && count - active >= 4;
    return [
      'Активных решений $active из $count. Это шахи, пешечные подрывы, новые нападения на фигуры и ослабление прикрытия короля.',
      if (a != null) 'Точность в активной игре $a%.',
      if (b != null) 'В остальных позициях $b%.',
      if (enough && (a! - b!).abs() >= 5)
        a! > b! ? 'Сильнее играете с инициативой. В спокойных позициях ищите улучшение худшей фигуры.'
          : 'Сильнее играете в спокойных позициях. Перед обострением считайте ответные шахи и взятия.',
      if (count < 12) 'До персональной рекомендации осталось решений · ${12 - count}.',
      if (preference != null) 'Предпочтение · ${preference!.label}. Учитывается среди близких по оценке планов.',
      if (preference != null && (a ?? 0) < 80) 'Сначала проверьте ответ соперника и защиту, затем переходите к длинной линии.',
      if (!enabled) 'Персональные рекомендации выключены.',
    ].join(' ');
  }

  void observe(GameReview review, bool white) {
    for (final m in review.moves.where((x) => x.white == white)) {
      final fen = m.node.parent!.fen;
      final pos = Chess.fromSetup(Setup.parseFen(fen));
      // Do not call a forced reply a preference.
      if (pos.isCheck || pos.legalMoves.values.fold<int>(0, (n, e) => n + e.size) <= 1) continue;
      final after = Chess.fromSetup(Setup.parseFen(m.node.fen));
      final move = Move.parse(m.node.uci)! as NormalMove;
      final side = pos.turn;
      final b = after.board;
      final attack = b.bySide(after.turn).squares.any((s) =>
          roleValue(b.roleAt(s)!) >= 3 && b.attacksTo(s, side).has(move.to) &&
          !pos.board.attacksTo(s, side).has(move.from));
      final lever = pos.board.roleAt(move.from) == Role.pawn &&
          pawnAttacks(side, move.to).isIntersected(b.piecesOf(after.turn, Role.pawn));
      final exposes = pos.board.queens.isNotEmpty && pos.board.roleAt(move.from) == Role.pawn &&
          PositionDelta.shield(b, side) < PositionDelta.shield(pos.board, side);
      _moves[GameReview.keyOf(fen)] = (after.isCheck || attack || lever || exposes, m.accuracy.round());
    }
    while (_moves.length > 500) { _moves.remove(_moves.keys.first); }
  }

  Future<void> read() async {
    final raw = await store.getString(_key);
    if (raw == null) return;
    final data = jsonDecode(raw) as Map<String, dynamic>;
    enabled = data['enabled'] != false;
    _moves.clear();
    for (final entry in (data['moves'] as Map).entries) {
      final v = entry.value;
      if (v is List && v.length == 2 && v.first is bool && v.last is int) {
        _moves[entry.key as String] = (v.first as bool, v.last as int);
      }
    }
  }

  Future<void> save() => store.setString(_key, jsonEncode({
    'enabled': enabled, 'moves': {for (final e in _moves.entries) e.key: [e.value.$1, e.value.$2]},
  }));

  Future<void> clear() async {
    _moves.clear();
    await save();
  }
}
