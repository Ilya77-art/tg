import 'dart:convert';

import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/lichess/lichess_services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

void main() {
  // White: Kh6, Pg7 vs Kg8 — wins after the pawn queens, white to move.
  const kp = '6k1/6P1/7K/8/8/8/8/8 w - - 0 1';
  // Rook against bishop: a theoretical draw, the bishop side a pawn-unit short.
  const rb = '8/8/4k3/8/8/2b5/8/K6R w - - 0 1';

  group('tablebase', () {
    test('reads the verdict and the best move, and caches it', () async {
      var calls = 0;
      final svc = LichessServices(
        client: MockClient((req) async {
          calls++;
          expect(req.url.host, 'tablebase.lichess.ovh');
          expect(req.url.queryParameters['fen'], kp);
          return http.Response(
            jsonEncode({
              'category': 'win',
              'dtm': 7,
              'dtz': 1,
              'checkmate': false,
              'stalemate': false,
              'moves': [
                {'uci': 'h6g6', 'san': 'Kg6', 'category': 'loss'},
              ],
            }),
            200,
          );
        }),
      );
      final v = (await svc.tablebase(kp))!;
      expect(v.category, TbCategory.win);
      expect(v.whiteWins, isTrue);
      expect(v.bestSan, 'Kg6');
      expect(v.describe(), contains('Белые выигрывают'));
      expect(v.describe(), contains('мат в 4'));
      expect(v.fortress(), isNull);
      await svc.tablebase(kp);
      expect(calls, 1, reason: 'cached');
    });

    test('a draw a piece-worth down is reported as a fortress', () async {
      final svc = LichessServices(
        client: MockClient((_) async => http.Response(jsonEncode({'category': 'draw', 'dtz': 0, 'moves': []}), 200)),
      );
      final v = (await svc.tablebase(rb))!;
      expect(v.isDraw, isTrue);
      expect(v.fortress(), allOf(contains('Крепость'), contains('Чёрные'), contains('доказано таблицами')));
    });

    test('big positions and positions with castling rights are not looked up', () async {
      final svc = LichessServices(client: MockClient((_) async => fail('no request expected')));
      expect(await svc.tablebase('rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1'), isNull);
      expect(await svc.tablebase('4k3/8/8/8/8/8/8/R3K3 w Q - 0 1'), isNull);
    });

    test('errors are not cached', () async {
      var status = 429;
      final svc = LichessServices(
        client: MockClient((_) async => http.Response(jsonEncode({'category': 'win', 'dtz': 1}), status)),
      );
      expect(await svc.tablebase(kp), isNull);
      status = 200;
      expect(await svc.tablebase(kp), isNotNull);
    });
  });

  group('cloud eval', () {
    const fen = 'rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1';

    test('parses lines, sends the token and caches', () async {
      var calls = 0;
      String? auth;
      final svc = LichessServices(
        token: () async => 'tok',
        client: MockClient((req) async {
          calls++;
          auth = req.headers['Authorization'];
          expect(req.url.path, '/api/cloud-eval');
          expect(req.url.queryParameters['multiPv'], '2');
          return http.Response(
            jsonEncode({
              'fen': fen,
              'knodes': 13683,
              'depth': 38,
              'pvs': [
                {'moves': 'c7c5 g1f3 d7d6', 'cp': 26},
                {'moves': 'e7e5 g1f3 b8c6', 'mate': -12},
              ],
            }),
            200,
          );
        }),
      );
      final c = (await svc.cloudEval(fen, multiPv: 2))!;
      expect(auth, 'Bearer tok');
      expect(c.depth, 38);
      expect(c.lines, hasLength(2));
      expect(c.lines.first.pvUci, ['c7c5', 'g1f3', 'd7d6']);
      expect(c.lines.first.score, const EngineScore.cp(26));
      expect(c.lines[1].score, const EngineScore.mate(-12));
      await svc.cloudEval(fen, multiPv: 2);
      expect(calls, 1);
    });

    test('404 means "not in the cloud" and is remembered; 429 is not', () async {
      var status = 404;
      var calls = 0;
      final svc = LichessServices(
        client: MockClient((_) async {
          calls++;
          return http.Response('{"error":"Not found"}', status);
        }),
      );
      expect(await svc.cloudEval(fen), isNull);
      expect(await svc.cloudEval(fen), isNull);
      expect(calls, 1);
      status = 429;
      expect(await svc.cloudEval(fen, multiPv: 5), isNull);
      expect(await svc.cloudEval(fen, multiPv: 5), isNull);
      expect(calls, 3);
    });

    test('a network failure gives null', () async {
      final svc = LichessServices(client: MockClient((_) async => throw http.ClientException('offline')));
      expect(await svc.cloudEval(fen), isNull);
    });
  });
}
