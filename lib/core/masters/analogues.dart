import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/board_ideas.dart';
import '../features/pawn_structures.dart';
import '../features/position_feature_extractor.dart';
import '../matching/heuristic_ranker.dart';
import '../matching/query_intents.dart';
import 'championship_data.dart';

/// The moves belong to the historical board only. No engine score is
/// attached to the example or transferred to the user's position.
class Analogue {
  const Analogue(this.game, this.score, this.reasons, this.line, this.idea, this.exact);
  final String game;
  final int score;
  final List<String> reasons;
  final ValidatedLine line;
  final String idea;
  final bool exact;
}

class _Signature {
  _Signature(this.pos)
      : key = pos.fen.split(' ').take(4).join(' '),
        pawns = pos.board.pawns.size,
        count = pos.board.occupied.size,
        structure = PawnStructureClassifier.classify(pos.board),
        pieces = [
          for (final side in [Side.white, Side.black])
            for (final role in [Role.queen, Role.rook, Role.bishop, Role.knight, Role.pawn])
              pos.board.piecesOf(side, role).size,
        ];
  final Position pos;
  final String key;
  final PawnStructure? structure;
  final int pawns, count;
  final List<int> pieces;

  (int, List<String>)? compare(Position other) {
    final b = other.board, a = pos.board;
    if (pos.turn != other.turn || pos.isCheck != other.isCheck ||
        (count - b.occupied.size).abs() > 5 || (pawns - b.pawns.size).abs() > 4 ||
        (a.queens.isEmpty != b.queens.isEmpty)) return null;
    final candidate = _Signature(other);
    var material = 0;
    for (var i = 0; i < pieces.length; i++) {
      material += (pieces[i] - candidate.pieces[i]).abs() * const [9, 5, 3, 3, 1][i % 5];
    }
    if (material > 12) return null;
    int shared = 0, samePieces = 0, shelter = 0;
    for (final side in [Side.white, Side.black]) {
      final king = a.kingOf(side)!, king2 = b.kingOf(side)!;
      final guard = (kingAttacks(king) & a.piecesOf(side, Role.pawn)).size;
      final guard2 = (kingAttacks(king2) & b.piecesOf(side, Role.pawn)).size;
      if ((king.file - king2.file).abs() <= 1 && (king.rank - king2.rank).abs() <= 1 &&
          (guard - guard2).abs() <= 1) shelter++;
      shared += (a.piecesOf(side, Role.pawn) & b.piecesOf(side, Role.pawn)).size;
      for (final role in [Role.knight, Role.bishop, Role.rook, Role.queen]) {
        samePieces += (a.piecesOf(side, role) & b.piecesOf(side, role)).size;
      }
    }
    final pawnTotal = pawns + candidate.pawns;
    final pieceTotal = count + candidate.count - 4 - pawnTotal;
    final placement = pieceTotal == 0 ? 1.0 : 2 * samePieces / pieceTotal;
    final ratio = pawnTotal == 0 ? 1.0 : 2 * shared / pawnTotal;
    final named = structure != null && structure!.id == candidate.structure?.id &&
        structure!.whitePlan == candidate.structure?.whitePlan;
    if (!named && ratio < 0.43 && pawnTotal > 4) return null;
    final exact = key == candidate.key;
    final score = exact ? 100 : math.min(99, (39 * ratio + 24 * placement +
        22 * (1 - material / 13) + 7.5 * shelter + (named ? 8 : 0)).round());
    if (score < 55) return null;
    final why = [
      if (exact) 'Та же позиция',
      if (named) structure!.name,
      if (material == 0) 'Одинаковый состав материала',
      if (shared > 0) 'Пешек на тех же полях — $shared',
      if (shelter == 2) 'Сходное положение обоих королей',
      if (samePieces > 0) 'Совпадений фигур — $samePieces',
      if (pos.isCheck) 'Нужно выйти из шаха',
    ];
    return (score, why);
  }
}

abstract final class Analogues {
  static const _unscored = {Intents.equal, Intents.best, Intents.winning, Intents.fortress};
  static List<Analogue> find(String fen, {String query = '', int limit = 6}) {
    final ref = _Signature(Chess.fromSetup(Setup.parseFen(fen)));
    if (ref.pos.isGameOver) return const [];
    final intents = QueryIntentParser.parse(query).where((i)=>i.weight>=.5).toList();
    if (intents.any((i) => _unscored.contains(i.id))) {
      throw const FormatException('Для фильтра по оценке нужен анализ движка. Выберите тему или структуру позиции.');
    }
    final candidates = <({int score, List<String> why, String fen, int ply, List<String> moves, String game})>[];
    for (final (year, number, white, black, result, text) in championshipGames) {
      final moves = text.split(' ');
      Position pos = Chess.initial;
      final game = '$white – $black · $year, №$number · $result';
      for (var i = 0; i < moves.length; i++) {
        final move = Move.parse(moves[i]);
        if (move == null || !pos.isLegal(move)) break;
        final hit = ref.compare(pos);
        if (hit != null) {
          candidates.add((score: hit.$1, why: hit.$2, fen: pos.fen, ply: i, moves: moves, game: game));
        }
        pos = pos.play(move);
      }
    }
    candidates.sort((a, b) {
      final order = b.score.compareTo(a.score);
      return order != 0 ? order : a.game.compareTo(b.game);
    });
    final result = <Analogue>[];
    final seen = <String>{};
    final games = <String>{};
    const extractor = PositionFeatureExtractor();
    for (final c in candidates) {
      if (result.length >= limit) break;
      if (games.contains(c.game)) continue;
      final line = LineValidator.validate(startFen: c.fen, line: EngineLine(multipv: 1, depth: 0,
          score: const EngineScore.cp(0), pvUci: c.moves.skip(c.ply).take(16).toList()));
      if (line.isEmpty || line.truncated) continue;
      final key = '${c.fen.split(' ').take(4).join(' ')} ${line.uci.take(4).join(' ')}';
      if (!seen.add(key)) continue;
      final profile = extractor.extract(line);
      double fit(QueryIntent q) => HeuristicRanker.intentScore(q, profile);
      if (QueryIntent.bestOf(intents, fit).any((q) => q.negated ? fit(q) >= 0.5 : fit(q) < 0.7)) continue;
      final mark = profile.tactics.markers.where((m) =>
          m.byWhite == profile.moverWhite && m.ply != null && m.ply! <= 6 &&
          (BoardIdeas.labels.containsKey(m.type) || const {'pin','fork','skewer','double_check'}.contains(m.type))).firstOrNull;
      final strategic = profile.strategy.of(profile.moverWhite);
      final idea = mark?.text ??
          (strategic.minorityAttack != null ? 'Атака меньшинства · ${strategic.minorityAttack}' : null) ??
          profile.delta?.structuralSentences().firstOrNull ??
          'Сравните, куда игрок перевёл фигуры за первые три хода.';
      games.add(c.game);
      result.add(Analogue(c.game, c.score, c.why, line, idea, c.score == 100));
    }
    return result;
  }
}
