import 'dart:io';

import 'package:chess_lens/core/cancel_token.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:chess_lens/core/search/why_not.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

void main() {
  group('MaiaLevel', () {
    test('nine levels, nearest rating, files on the authors\' GitHub', () {
      expect(MaiaLevel.values.map((l) => l.rating), [1100, 1200, 1300, 1400, 1500, 1600, 1700, 1800, 1900]);
      expect(MaiaLevel.nearest(1000), MaiaLevel.r1100);
      expect(MaiaLevel.nearest(1540), MaiaLevel.r1500);
      expect(MaiaLevel.nearest(2400), MaiaLevel.r1900);
      expect(
        MaiaLevel.r1500.downloadUri.toString(),
        'https://raw.githubusercontent.com/CSSLab/maia-chess/master/maia_weights/maia-1500.pb.gz',
      );
      for (final l in MaiaLevel.values) {
        expect(l.sha256, matches(RegExp(r'^[0-9a-f]{64}$')));
        expect(l.sizeBytes, inInclusiveRange(1000000, 2000000));
      }
    });
  });

  test('percentages: rounded, narrow space, a floor for the tail', () {
    expect(humanPercent(0.661), '66 %');
    expect(humanPercent(0.004), '<1 %');
    expect(humanPercent(0), '0 %');
  });

  group('HumanMoves', () {
    const fen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
    final h = HumanMoves.fromPrediction(
      MaiaLevel.r1500,
      fen,
      const Lc0Prediction(
        policy: [('e1h1', 0.41), ('c2c3', 0.2), ('f3e5', 0.04)],
        wdl: Wdl(400, 200, 400),
        q: 0,
        whiteToMove: true,
      ),
    );

    test('carries SAN and finds castling in either notation', () {
      expect(h.moves.map((m) => m.$2), ['O-O', 'c3', 'Nxe5']);
      expect(h.probabilityOf('e1g1'), 0.41);
      expect(h.probabilityOf('e1h1'), 0.41);
      expect(h.rankOf('e1g1'), 1);
      expect(h.rankOf('f3e5'), 3);
      expect(h.rankOf('a2a4'), isNull);
      expect(h.probabilityOf('a2a4'), 0);
      expect(h.toJson()['rating'], 1500);
    });

    test('the why-not card: how often people play the move and find the refutation', () {
      final pos = Chess.fromSetup(Setup.parseFen(fen));
      final afterNxe5 = pos.play(Move.parse('f3e5')!).fen;
      final after = HumanMoves.fromPrediction(
        MaiaLevel.r1500,
        afterNxe5,
        const Lc0Prediction(policy: [('d7d6', 0.5), ('c6e5', 0.12)], wdl: null, q: 0, whiteToMove: false),
      );
      expect(after.moves.map((m) => m.$2), ['d6', 'Nxe5']);
      final human = WhyNotHuman(
        rating: 1500,
        move: '4. Nxe5',
        played: h.probabilityOf('f3e5'),
        popular: '4. O-O',
        popularP: 0.41,
        refutation: '4... Nxe5',
        refutationP: after.probabilityOf('c6e5'),
      );
      expect(human.playedText, 'Люди ~1500 играют 4. Nxe5 в 4 % случаев; чаще — 4. O-O (41 %).');
      expect(
        human.refutationText,
        'Опровержение 4... Nxe5 люди ~1500 находят лишь в 12 % случаев: на практике ход может пройти.',
      );
      const top = WhyNotHuman(rating: 1100, move: '4. O-O', played: 0.41);
      expect(top.playedText, 'Люди ~1100 чаще всего играют именно 4. O-O (41 %).');
      expect(top.refutationText, isNull);
      const sure = WhyNotHuman(
        rating: 1900,
        move: '6. Bb5',
        played: 0.003,
        popular: '6. O-O',
        popularP: 0.5,
        refutation: '6... Qg5',
        refutationP: 0.8,
      );
      expect(sure.playedText, 'Люди ~1900 почти не играют 6. Bb5; чаще — 6. O-O (50 %).');
      expect(sure.refutationText, endsWith('в 80 % случаев: соперник почти наверняка ответит так.'));
    });
  });

  group('MaiaStore', () {
    late Directory dir;
    setUp(() => dir = Directory.systemTemp.createTempSync('maia'));
    tearDown(() => dir.deleteSync(recursive: true));

    test('a server error and a damaged file are reported; nothing is kept', () async {
      var calls = <Uri>[];
      final notFound = MaiaStore(
        directory: () async => dir,
        clientFactory: () => MockClient((r) async {
          calls.add(r.url);
          return http.Response('no', 404);
        }),
      );
      await expectLater(
        notFound.download(MaiaLevel.r1100),
        throwsA(isA<MaiaException>().having((e) => e.message, 'message', 'Сервер вернул код 404')),
      );
      expect(calls.single, MaiaLevel.r1100.downloadUri);

      final damaged = MaiaStore(
        directory: () async => dir,
        clientFactory: () =>
            MockClient((r) async => http.Response.bytes(List.filled(MaiaLevel.r1100.sizeBytes, 7), 200)),
      );
      final progress = <double>[];
      await expectLater(
        damaged.download(MaiaLevel.r1100, onProgress: progress.add),
        throwsA(isA<MaiaException>().having((e) => e.message, 'message', contains('контрольная сумма'))),
      );
      expect(progress.last, 1.0);
      expect(await damaged.installedPath(MaiaLevel.r1100), isNull);
      expect(Directory('${dir.path}/maia').listSync(), isEmpty);
    });

    test('a cancelled download stops', () async {
      final token = CancelToken()..cancel();
      final store = MaiaStore(
        directory: () async => dir,
        clientFactory: () => MockClient.streaming((r, _) async {
          return http.StreamedResponse(Stream.fromIterable([List.filled(1000, 0)]), 200);
        }),
      );
      await expectLater(
        store.download(MaiaLevel.r1200, cancel: token),
        throwsA(isA<MaiaException>().having((e) => e.message, 'message', 'Загрузка отменена')),
      );
    });

    test('an installed file of the right size is found and deleted', () async {
      final f = File('${dir.path}/maia/maia-1300.pb.gz')
        ..createSync(recursive: true)
        ..writeAsBytesSync(List.filled(MaiaLevel.r1300.sizeBytes, 0));
      final store = MaiaStore(directory: () async => dir);
      expect(await store.installedPath(MaiaLevel.r1300), f.path);
      expect(await store.installedPath(MaiaLevel.r1400), isNull);
      await store.delete(MaiaLevel.r1300);
      expect(f.existsSync(), isFalse);
    });
  });
}
