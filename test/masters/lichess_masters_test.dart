import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/masters/lichess_masters.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/fake_llm_provider.dart';

const _italian = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';

const _positionJson = {
  'white': 1200,
  'draws': 1500,
  'black': 900,
  'moves': [
    {'uci': 'c2c3', 'san': 'c3', 'averageRating': 2470, 'white': 700, 'draws': 900, 'black': 500, 'game': null},
    {
      'uci': 'b2b4',
      'san': 'b4',
      'averageRating': 2440,
      'white': 120,
      'draws': 60,
      'black': 70,
      'game': {
        'id': 'evans001',
        'winner': 'white',
        'white': {'name': 'Kasparov, Garry', 'rating': 2795},
        'black': {'name': 'Anand, Viswanathan', 'rating': 2725},
        'year': 1995,
      },
    },
  ],
  'topGames': [
    {
      'uci': 'e1g1',
      'id': 'castle01',
      'winner': null,
      'white': {'name': 'Carlsen, Magnus', 'rating': 2863},
      'black': {'name': 'Caruana, Fabiano', 'rating': 2832},
      'year': 2018,
    },
  ],
  'opening': {'eco': 'C50', 'name': 'Italian Game: Giuoco Piano'},
};

const _evansPgn = '''
[Event "Riga Tal Memorial"]
[White "Kasparov, Garry"]
[Black "Anand, Viswanathan"]
[Date "1995.??.??"]
[Result "1-0"]

1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. b4 Bxb4 5. c3 Ba5 6. d4 exd4 7. O-O dxc3 8. Qb3 Qe7
9. Nxc3 Nf6 10. Nd5 Nxd5 11. exd5 Ne5 12. Nxe5 Qxe5 13. Bb2 Qg5 14. h4 Qxh4 15. Bxg7 Rg8
16. Rfe1+ Kd8 17. Qg3 1-0
''';

const _castlePgn = '''
[White "Carlsen, Magnus"]
[Black "Caruana, Fabiano"]
[Date "2018.11.09"]
[Result "1/2-1/2"]

1. Nf3 Nc6 2. e4 e5 3. Bc4 Bc5 4. O-O Nf6 5. d3 O-O 6. a4 d6 7. c3 a5 1/2-1/2
''';

http.Client _mock({List<http.Request>? log, int status = 200}) => MockClient((req) async {
      log?.add(req);
      if (status != 200) return http.Response('', status);
      if (req.url.path == '/masters') return http.Response(jsonEncode(_positionJson), 200);
      if (req.url.path == '/masters/pgn/evans001') return http.Response(_evansPgn, 200);
      if (req.url.path == '/masters/pgn/castle01') return http.Response(_castlePgn, 200);
      return http.Response('', 404);
    });

void main() {
  test('sends the token, parses moves, games and the opening', () async {
    final log = <http.Request>[];
    final client = LichessMastersClient(client: _mock(log: log), token: () async => 'lip_test');
    final p = await client.position(_italian);
    expect(log.single.url.host, 'explorer.lichess.ovh');
    expect(log.single.url.queryParameters['fen'], _italian);
    expect(log.single.headers['Authorization'], 'Bearer lip_test');
    expect(p.moves.map((m) => m.san), ['c3', 'b4']);
    expect(p.moves.first.total, 2100);
    expect(p.topGames.map((g) => g.id), ['castle01', 'evans001']);
    expect(p.topGames.last.label, 'Kasparov – Anand, 1995, 1-0');
    expect(p.topGames.first.result, '½-½');
    expect(p.opening?.eco, 'C50');

    final pgn = await client.gamePgn('evans001');
    expect(pgn, contains('Kasparov'));
    expect(log.last.headers['Accept'], 'application/x-chess-pgn');
  });

  test('maps 401, 429 and 404 to clear errors; no token, no header', () async {
    final log = <http.Request>[];
    final none = LichessMastersClient(client: _mock(log: log, status: 401), token: () async => null);
    await expectLater(
      none.position(_italian),
      throwsA(isA<MastersException>().having((e) => e.kind, 'kind', MastersErrorKind.unauthorized)),
    );
    expect(log.single.headers.containsKey('Authorization'), isFalse);
    final busy = LichessMastersClient(client: _mock(status: 429), token: () async => 't');
    await expectLater(
      busy.position(_italian),
      throwsA(isA<MastersException>().having((e) => e.kind, 'kind', MastersErrorKind.rateLimited)),
    );
    final ok = LichessMastersClient(client: _mock(), token: () async => 't');
    await expectLater(
      ok.gamePgn('missing'),
      throwsA(isA<MastersException>().having((e) => e.kind, 'kind', MastersErrorKind.notFound)),
    );
  });

  test('fragment starts where the game reaches the position, even by transposition', () {
    final evans = MasterFragment.fromPgn(_evansPgn, _italian, lineId: 1)!;
    expect(evans.line.san.take(4), ['b4', 'Bxb4', 'c3', 'Ba5']);
    expect(evans.line.san.length, 16);
    expect(evans.restUci.length, 27);
    expect(evans.label, 'Kasparov – Anand, 1995, 1-0');

    // 1. Nf3 Nc6 2. e4 e5 3. Bc4 Bc5 reaches the same position.
    final castle = MasterFragment.fromPgn(_castlePgn, _italian, lineId: 2)!;
    expect(castle.line.san.first, 'O-O');
    expect(castle.line.uci.first, 'e1g1');
    expect(castle.label, 'Carlsen – Caruana, 2018, ½-½');

    expect(MasterFragment.fromPgn(_castlePgn, 'rnbqkbnr/pppppppp/8/8/3P4/8/PPP1PPPP/RNBQKBNR b KQkq - 0 1', lineId: 3),
        isNull);
  });

  test('controller: masters search ranks game fragments and adds a whole game as a variation', () async {
    final settings = AppSettings(store: MemoryKvStore(), cores: 2);
    await settings.setEngineEnabled(false);
    final keys = MemoryKeyStore();
    final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
    final fake = FakeLlmProvider(jsonResponse: '{}');
    final llm = LlmRegistry(
      settings: settings,
      keyStore: keys,
      models: models,
      geminiFactory: (_) => fake,
      localFactory: (_) => fake,
    );
    await settings.setLlmMode(LlmMode.off);
    // Every position is "equal" for the fake engine.
    final transport = FakeUciTransport(infoLinesFor: (_) => const []);
    final c = AnalysisController(
      engine: StockfishService(transport),
      settings: settings,
      llm: llm,
      runner: inlineRunner,
      masters: LichessMastersClient(client: _mock(), token: () async => 't'),
    );
    expect(c.loadFen(_italian), isNull);
    await c.search('жертва пешки за атаку на короля', scope: SearchScope.masters);

    expect(c.searchError, isNull);
    expect(c.mastersInfo!.moves, hasLength(2));
    final first = c.outcome!.matches.first;
    final p = c.profileFor(first.lineId)!;
    expect(p.origin, 'Kasparov – Anand, 1995, 1-0');
    expect(p.tags, contains('pawn_sacrifice'));
    expect(c.fragmentFor(first.lineId), isNotNull);

    c.openPreview(first.lineId);
    c.applyMasterGame(first.lineId);
    expect(c.current.san, 'b4');
    expect(c.current.comment, 'Kasparov – Anand, 1995, 1-0');
    expect(c.tree.endOfLine(c.current).san, 'Qg3');
    c.dispose();
  });
}
