import 'package:chess_lens/core/chess/game_tree.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/board_ideas.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/features/position_themes.dart';
import 'package:chess_lens/core/masters/analogues.dart';
import 'package:chess_lens/core/masters/championship_data.dart';
import 'package:chess_lens/core/matching/heuristic_ranker.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/review/game_review.dart';
import 'package:chess_lens/core/review/training.dart';
import 'package:chess_lens/core/search/search_plan.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

import '../plans/plan_fixtures.dart';

void main() {
  test('catalogue has at least 100 distinct searchable conditions', () {
    final ids = SearchPlanner.themes.toSet();
    print('catalogue: ${ids.length} searchable themes');
    expect(ids.length, greaterThanOrEqualTo(100));
    expect(ids.length, SearchPlanner.themes.length);
    final failures = <String>[];
    for (final id in ids) {
      final query = SearchPlanner.labelOf(id);
      if (!QueryIntentParser.parse(query).any((q) => q.id == id && !q.negated)) failures.add('$query → $id');
    }
    expect(failures, isEmpty);
  });

  test('headers, years and legal replay of every championship move', () {
    var count = 0;
    final games = <(int, int)>{};
    for (final (year, number, white, black, _, text) in championshipGames) {
      expect(games.add((year, number)), isTrue);
      expect(white, isNot(black));
      Position pos = Chess.initial;
      for (final u in text.split(' ')) {
        final move = Move.parse(u)!;
        if (!pos.isLegal(move)) fail('$year #$number $u ${pos.fen}');
        pos = pos.play(move);
        count++;
      }
    }
    print('catalogue: ${games.length} games, $count plies');
    expect(games, hasLength(134));
    expect(count, 12108);
  });

  test('historical examples preserve side and their own board and reject distant material', () {
    final target = fenAfter('e4 e5 Nf3 Nc6 Bb5 a6 Ba4 Nf6 O-O Be7 Re1 b5 Bb3 O-O h3');
    final hits = Analogues.find(target);
    expect(hits, isNotEmpty);
    expect(hits.first.exact, isTrue);
    expect(hits.map((m) => m.game).toSet().length, hits.length);
    expect(hits.every((m) => m.line.startFen.split(' ')[1] == 'b' && !m.line.truncated), isTrue);
    expect(Analogues.find('8/8/8/3k4/8/3K4/8/8 w - - 0 1'), isEmpty);
    final close = Analogues.find(breyer);
    expect(close.where((a) => !a.exact), isNotEmpty);
    expect(close.every((a) => a.reasons.isNotEmpty), isTrue);
  });

  test('structure and ending are proved by the board', () {
    final f = fenAfter('e4 e6 d4 d5 e5');
    final p = const PositionFeatureExtractor().extract(line(f, 1, 0, 'c5'));
    expect(p.hasTag('french'), isTrue);
    expect(HeuristicRanker.intentScore(const QueryIntent('carlsbad'), p), 0);
    final e = const PositionFeatureExtractor().extract(line('6k1/4r3/8/8/8/8/4R3/6K1 w - - 0 1', 1, 10, 'Ra2'));
    expect(e.hasTag('pure_rooks'), isTrue);
    expect(e.hasTag('rook_bishop'), isFalse);
    expect(PositionThemes.read(Chess.initial.board), isEmpty);
    expect(QueryIntentParser.parse('ладейное окончание без бокового шаха ладьёй')
        .any((q) => q.id == 'rook_check_side' && q.negated), isTrue);
    expect(QueryIntentParser.parse('чешская Бенони').map((q) => q.id), ['czech_benoni']);
    expect(BoardIdeas.labels.keys, contains('connect_rooks'));
  });

  test('personal positions use the selected side, fit the move and survive a restart without duplicates', () async {
    final game = GameTree();
    final move = game.addMove(game.root, Move.parse('a2a3')!)!;
    const cfg = EngineConfig(threads: 1, hashMb: 16, multiPv: 3, depth: 14);
    ReviewEval? at(String fen) => ReviewEval.of(AnalysisResult(fen: fen, config: cfg, lines: [
      if (fen == game.rootFen) ...[
        const EngineLine(multipv: 1, depth: 14, score: EngineScore.cp(60), pvUci: ['e2e4', 'e7e5']),
        const EngineLine(multipv: 2, depth: 14, score: EngineScore.cp(48), pvUci: ['d2d4']),
        const EngineLine(multipv: 3, depth: 14, score: EngineScore.cp(-85), pvUci: ['a2a3']),
      ] else const EngineLine(multipv: 1, depth: 14, score: EngineScore.cp(-85), pvUci: ['e7e5']),
    ]));
    final r = GameReview.build(rootFen: game.rootFen, mainline: [move], evalOf: at);
    expect(ExerciseBuilder.fromReview(r, false, at), isEmpty);
    final tasks = ExerciseBuilder.fromReview(r, true, at);
    final card = tasks.single;
    expect(card.played, 'a3');
    expect(card.accept(Move.parse('d2d4')! as NormalMove), isNotNull);
    expect(card.accept(Move.parse('a2a3')! as NormalMove), isNull);
    final store = MemoryKvStore();
    final book = TrainingBook(store);
    await book.add(tasks);
    card.solved = 1;
    await book.add(ExerciseBuilder.fromReview(r, true, at));
    final other = TrainingBook(store);
    await other.read();
    expect(other.deck.single.solved, 1);
    expect(other.counts[card.theme], 1);
    await other.clear();
    expect(other.deck, isEmpty);
  });
}
