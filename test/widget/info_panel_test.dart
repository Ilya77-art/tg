import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/lichess/lichess_services.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:chess_lens/ui/widgets/info_panel.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../engine/fake_uci_transport.dart';

Future<AnalysisController> _controller(http.Client client) async {
  final settings = AppSettings(store: MemoryKvStore(), cores: 2);
  await settings.setEngineEnabled(false);
  final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
  return AnalysisController(
    engine: StockfishService(FakeUciTransport(infoLinesFor: (_) => const [])),
    settings: settings,
    llm: LlmRegistry(settings: settings, keyStore: MemoryKeyStore(), models: models),
    runner: inlineRunner,
    lichess: LichessServices(client: client),
  );
}

Widget _host(AnalysisController c, {double height = 200}) => MaterialApp(
      home: Scaffold(
        body: ChangeNotifierProvider.value(
          value: c,
          child: InfoPanel(height: height, onPullDown: () {}),
        ),
      ),
    );

void main() {
  testWidgets('a drawn endgame a piece down shows the tablebase verdict and the fortress', (tester) async {
    var requests = 0;
    final c = await _controller(MockClient((req) async {
      requests++;
      return http.Response(jsonEncode({'category': 'draw', 'dtz': 0, 'moves': []}), 200);
    }));
    await tester.pumpWidget(_host(c));
    // Rook against bishop: a draw the bishop side holds.
    expect(c.loadFen('8/8/4k3/8/8/2b5/8/K6R w - - 0 1'), isNull);
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
    await tester.pump();
    expect(requests, 1);
    expect(find.byKey(const Key('tablebase')), findsOneWidget);
    expect(find.textContaining('Ничья при точной игре'), findsOneWidget);
    expect(find.byKey(const Key('fortress')), findsOneWidget);
    expect(find.textContaining('Белые +2'), findsOneWidget);
    c.dispose();
  });

  testWidgets('a Carlsbad shows the structure and the plan of the side to move', (tester) async {
    final c = await _controller(MockClient((_) async => fail('no lookup for a middlegame')));
    await tester.pumpWidget(_host(c));
    c.loadFen('r1bqrnk1/pp2bppp/2p2n2/3p2B1/3P4/2NBP3/PPQ1NPPP/R4RK1 w - - 0 11');
    await tester.pump();
    expect(find.byKey(const Key('structure')), findsOneWidget);
    expect(find.textContaining('Карлсбад', findRichText: true), findsOneWidget);
    expect(find.textContaining('Белым: атака меньшинства', findRichText: true), findsOneWidget);
    expect(find.text('Материал равный'), findsOneWidget);
    expect(find.byKey(const Key('pull-hint')), findsOneWidget);
    c.dispose();
  });

  testWidgets('rows that do not fit are left out, the opening line first', (tester) async {
    final c = await _controller(MockClient((_) async => http.Response('{}', 404)));
    await tester.pumpWidget(_host(c, height: 48));
    c.loadFen('r1bqrnk1/pp2bppp/2p2n2/3p2B1/3P4/2NBP3/PPQ1NPPP/R4RK1 w - - 0 11');
    await tester.pump();
    expect(find.byKey(const Key('opening')), findsOneWidget);
    expect(find.byKey(const Key('structure')), findsNothing);
    expect(tester.takeException(), isNull);
    c.dispose();
  });

  test('material text names the extra pieces', () {
    String m(String fen) => InfoPanel.materialText(Setup.parseFen(fen).board);
    expect(m('rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1'), 'Материал равный');
    expect(m('4k3/8/8/8/8/8/4P3/4K3 w - - 0 1'), 'Белые +1: лишние ♙');
    expect(m('4k3/3n4/8/8/8/8/8/R3K3 w - - 0 1'), 'Белые +2: ♖ против ♘');
    expect(m('4k3/3q4/8/8/8/8/8/1R2KR2 w - - 0 1'), 'Белые +1: ♖♖ против ♕');
  });
}
