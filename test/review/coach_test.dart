import 'dart:convert';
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
  test('coach reads legacy cards and schedules by calendar day, including retries', () async {
    final store = MemoryKvStore();
    final fen = GameTree().rootFen;
    final card = Lesson(fen:fen,played:'a3',theme:'Развитие фигур',reason:'Темп',
      answers:[line(fen,1,55,'e4')],reply:'',drop:12);
    final old = card.json()..remove('due')..remove('interval');
    await store.setString(TrainingBook.key,jsonEncode([old]));
    final book = TrainingBook(store);
    await book.read();
    var date = DateTime(2026,12,31,23,59);
    for(final days in [1,3,7,14,14]) {
      final task = book.today(date).single;
      task.grade(true,date);
      expect(task.interval,days);
      expect(book.today(date),isEmpty);
      date = DateTime(date.year,date.month,date.day+days);
    }
    await book.add([card]);
    expect(card.solved,5);
    expect(card.interval,14);
    card.grade(false,date);
    await book.save();
    final restored = TrainingBook(store);
    await restored.read();
    expect(restored.today(date).single.attempts,6);
    await restored.clear();
    await book.read();
    expect(book.deck,isEmpty);
  });

  test('recurrence needs two games, preserves colour and replay after reopening',() async {
    final store=MemoryKvStore();
    final book=TrainingBook(store);
    CoachGame game(String san) {
      final tree=GameTree.fromPgn(san);
      return CoachGame(tree.rootFen,tree.mainline().map((n)=>n.uci).toList(),true,'Партия',81,
          {0:'Развитие фигур',2:'Развитие фигур'});
    }
    await book.add([],game:game('1. a3 e5 2. h3 *'));
    await book.add([],game:game('1. a3 e5 2. h3 {заметка} *'));
    expect(book.games.length,1);
    expect(book.recurring,isEmpty);
    await book.add([],game:game('1. h3 d5 2. a3 *'));
    final restored=TrainingBook(store);
    await restored.read();
    expect(restored.recurring,{'Развитие фигур':2});
    expect(restored.games.first.replay().mainline().last.san,'a3');
    expect(restored.games.first.white,isTrue);
    await restored.clear();
    await book.read();
    expect(book.games,isEmpty);
  });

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

  test('nested themes keep the scope of exclusions, choices and square constraints', () {
    final avoid = QueryIntentParser.parse('без ладейного эндшпиля');
    expect(avoid, [const QueryIntent('pure_rooks', negated: true)]);
    final choice = QueryIntentParser.parse('пешечное окончание или слоновый эндшпиль');
    expect(choice.map((i) => i.id), ['pure_pawns', 'pure_bishops']);
    expect(choice.first.alternative, isNotNull);
    expect(choice.last.alternative, choice.first.alternative);
    final p = const PositionFeatureExtractor().extract(
      line('6k1/8/8/3p4/3P4/8/8/6K1 w - - 0 1', 1, 0, 'Kf2'),
    );
    for (final square in ['d3', 'd4', 'd5']) {
      final query = QueryIntentParser.parse('изолированная пешка на $square');
      expect(query.map((i) => i.id), contains(Intents.isolatedPawn));
      final specific = query.singleWhere((i) => i.id == 'iqp');
      expect(specific.arg, square);
      expect(HeuristicRanker.intentScore(specific, p), square == 'd3' ? 0 : 1);
    }
    final mate = QueryIntentParser.parse('мат ферзём на первой горизонтали');
    expect(mate.map((i) => i.id), containsAll(['mate_queen', Intents.backRankMate]));
  });

  final events = <String, (String, String)>{
    'connect_rooks': ('4k3/8/8/8/8/8/4K3/R2B3R w - - 0 1', 'Bc2'),
    'semi_open': ('6k1/8/4p3/8/8/8/8/R5K1 w - - 0 1', 'Re1'),
    'rook_check_side': ('6k1/8/8/8/8/8/8/R5K1 w - - 0 1', 'Ra8+'),
    'king_center': ('7k/7p/8/8/8/4K3/8/8 w - - 0 1', 'Ke4'),
    'knight_rim': (Chess.initial.fen, 'Nh3'),
    'tempo_queen': ('6k1/8/8/3q4/8/8/8/1N4K1 w - - 0 1', 'Nc3'),
    'central_duo': (fenAfter('d4 e6'), 'e4'),
    'edge_push': (Chess.initial.fen, 'h4'),
    'pawn_wedge': ('6k1/8/8/8/3PPP2/8/8/6K1 w - - 0 1', 'e5'),
    'remove_pair': ('6k1/8/8/3bb3/8/5N2/8/6K1 w - - 0 1', 'Nxe5'),
    'mate_pawn': ('k7/p1K5/1P6/8/8/8/8/8 w - - 0 1', 'b7#'),
    'mate_rook': ('k7/p1K5/8/8/8/8/8/7R w - - 0 1', 'Rh8#'),
    'mate_knight': ('k1K5/pn6/4N3/8/8/8/8/8 w - - 0 1', 'Nc7#'),
    'mate_bishop': ('k7/p1K5/B7/8/8/8/8/8 w - - 0 1', 'Bb7#'),
    'mate_queen': ('k7/2K5/8/8/8/8/8/1Q6 w - - 0 1', 'Qb7#'),
    'check_capture': ('k7/1pK5/8/8/8/8/8/1Q6 w - - 0 1', 'Qxb7#'),
    'stalemate': ('k7/3Q4/2K5/8/8/8/8/8 w - - 0 1', 'Qc7'),
  };
  for (final e in events.entries) {
    test('new event found by replay · ${e.key}', () {
      final (fen, san) = e.value;
      final p = const PositionFeatureExtractor().extract(line(fen, 1, 0, san));
      expect(HeuristicRanker.intentScore(QueryIntent(e.key), p), 1);
    });
  }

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
    final secondFen = fenAfter('e4 e5');
    final second = Lesson(fen: secondFen, played: 'a3', theme: card.theme, reason: 'Учебный пример',
      answers: [line(secondFen, 1, 60, 'Nf3')], reply: '', drop: 13);
    await other.add([second]);
    expect(other.counts[card.theme], 2);
    expect(other.deck.first, same(second));
    await other.clear();
    expect(other.deck, isEmpty);
  });
}
