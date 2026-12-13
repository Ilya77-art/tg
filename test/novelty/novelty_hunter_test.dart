import 'dart:convert';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/masters/lichess_masters.dart';
import 'package:chess_lens/core/novelty/novelty_hunter.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/matching_fixtures.dart';
import 'novelty_fixtures.dart';

void main() {
  test('a sound move masters never played, with a trap people fall into, comes first', () async {
    final transport = FakeUciTransport(infoLinesFor: noveltyLines);
    final engine = StockfishService(transport);
    addTearDown(engine.dispose);
    final asked = <Uri>[];
    final client = LichessMastersClient(
      token: () async => 'token',
      client: MockClient((r) async {
        asked.add(r.url);
        if (r.url.path == '/masters') return http.Response(jsonEncode(noveltyMastersJson), 200);
        return http.Response('{"error":"unauthorized"}', 401);
      }),
    );
    final hunter = NoveltyHunter(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 18),
      masters: client.position,
      lichess: (fen) => client.lichessGames(fen, ratings: const [1400, 1600]),
      lichessRatings: '1400–1600',
      human: noveltyHuman,
    );
    final stages = <String>[];
    final hunt = await hunter.hunt(evansFen, onProgress: (_, s) => stages.add(s));

    final first = hunt.novelties.first;
    expect(first.label, '4. Nc3');
    expect(first.kind, 'Новинка');
    expect(first.theoretical, isTrue);
    expect(first.lossCp, 12);
    expect(first.risk, NoveltyRisk.low);
    expect(first.rarityText, 'Мастера: ни одной партии из 12 000.');
    expect(first.replies.map((r) => r.label), ['4... Nf6', '4... d6', '4... Nd4']);
    expect(first.replies.map((r) => r.lossCp), [0, 2, 122]);
    expect(first.trapChance, closeTo(0.15, 1e-9));
    // Against people the move scores more than against the best reply.
    final pr = first.practical!;
    expect(pr.rating, 1500);
    expect(pr.expected, greaterThan(pr.engineExpected));
    expect(pr.engineExpected, greaterThan(0.5), reason: '+0,18 for White');
    expect(pr.bestReply, '4... Nf6');
    expect(pr.replyDepth, 14);
    expect(pr.text, startsWith('Против людей ~1500: '));
    expect(pr.bestReplyP, 0.55);
    expect(pr.depthText, isNull, reason: 'people find 4... Nf6 more often than not');
    expect((first.toJson()['vs_humans']! as Map)['best_reply_depth'], 14);
    expect(first.trapText, 'Ловушка: люди ~1500 отвечают 4... Nd4? в 15 % случаев — 5. Nxe5! и перевес 1,2.');

    // 4. h3 loses 0.6 and is not offered; the main line is named as such.
    expect(hunt.novelties.map((n) => n.label), isNot(contains('4. h3')));
    final c3 = hunt.novelties.firstWhere((n) => n.label == '4. c3');
    expect(c3.kind, 'Главный ход');
    expect(c3.rarityText, 'Мастера: 5 000 партий из 12 000 (42 %).');
    expect(hunt.novelties.length, lessThanOrEqualTo(4));

    // The lichess database needs a token the user did not give: noted, not fatal.
    expect(hunt.notes.single, startsWith('База lichess недоступна: '));
    expect(hunt.opening!.eco, 'C50');
    final lichess = asked.firstWhere((u) => u.path == '/lichess');
    expect(lichess.queryParameters['ratings'], '1400,1600');
    expect(lichess.queryParameters['speeds'], 'blitz,rapid,classical');
    expect(lichess.queryParameters['fen'], evansFen);

    // Replies were measured with searchmoves, the engine's own reply included.
    expect(transport.searched, anyElement(unorderedEquals(['g8f6', 'd7d6', 'c6d4'])));
    expect(stages, containsAll(['Смотрю базы партий', 'Выбираю новинки']));
    expect(hunt.toJson()['novelties'], isA<List<Object?>>());
  });

  test('without databases and Maia the hunt still ranks sound moves', () async {
    final engine = StockfishService(FakeUciTransport(infoLinesFor: noveltyLines));
    addTearDown(engine.dispose);
    final hunter = NoveltyHunter(
      analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 18),
    );
    final hunt = await hunter.hunt(evansFen);
    expect(hunt.novelties, hasLength(4));
    expect(hunt.novelties.first.label, '4. c3', reason: 'equal rarity: the best evaluation wins');
    expect(hunt.novelties.every((n) => n.replies.isEmpty && n.trapText == null), isTrue);
    expect(hunt.novelties.first.rarityText, 'Нет данных баз партий.');
  });

  test('the databases and Maia answer while Stockfish works', () async {
    final engine = StockfishService(FakeUciTransport(infoLinesFor: noveltyLines));
    addTearDown(engine.dispose);
    final events = <String>[];
    Future<T> slow<T>(String name, Future<T> Function() f) async {
      events.add('$name start');
      await Future<void>.delayed(const Duration(milliseconds: 100));
      final r = await f();
      events.add('$name end');
      return r;
    }

    final client = LichessMastersClient(
      token: () async => 'token',
      client: MockClient((r) async => http.Response(jsonEncode(noveltyMastersJson), 200)),
    );
    final hunter = NoveltyHunter(
      analyse: (f, c, {onProgress, cancel}) {
        events.add('stockfish');
        return engine.analyse(f, c, onProgress: onProgress, cancel: cancel);
      },
      config: const EngineConfig(threads: 1, hashMb: 16, multiPv: 1, depth: 18),
      masters: (fen) => slow('masters', () => client.position(fen)),
      lichess: (fen) => slow('lichess', () => client.position(fen)),
      human: (fens) => slow('maia', () => noveltyHuman(fens)),
    );
    final hunt = await hunter.hunt(evansFen);
    expect(hunt.novelties.first.label, '4. Nc3', reason: 'the same result as one after the other');
    // Both databases are asked before Stockfish starts and at once.
    expect(events.take(3), ['masters start', 'lichess start', 'stockfish']);
    // Maia is asked about every sound move before Stockfish measures the
    // replies to the first.
    final maiaStarts = events.where((e) => e == 'maia start').length;
    expect(events.indexOf('maia end'), greaterThan(events.lastIndexOf('maia start')));
    expect(maiaStarts, greaterThan(1));
  });
}
