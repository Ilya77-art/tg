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
import 'package:chess_lens/ui/theme.dart';
import 'package:chess_lens/ui/widgets/position_header.dart';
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

Widget _host(AnalysisController c, {bool compact = false, double width = 400}) => MaterialApp(
  theme: AppTheme.light(),
  home: Scaffold(
    body: MultiProvider(
      providers: [
        ChangeNotifierProvider.value(value: c),
        ChangeNotifierProvider.value(value: c.settings),
      ],
      child: Center(
        child: SizedBox(
          width: width,
          child: Column(
            children: [
              PositionHeader(compact: compact, onMenu: () {}),
              const StructureCard(),
            ],
          ),
        ),
      ),
    ),
  ),
);

void main() {
  testWidgets('a drawn endgame a piece down shows the tablebase verdict and the fortress', (tester) async {
    var requests = 0;
    final c = await _controller(
      MockClient((req) async {
        requests++;
        return http.Response(jsonEncode({'category': 'draw', 'dtz': 0, 'moves': []}), 200);
      }),
    );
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
    // Engine off: the tiles show no numbers yet, the source line says so.
    expect(find.byKey(const Key('chances')), findsOneWidget);
    expect(find.text('Stockfish выключен'), findsOneWidget);
    c.dispose();
  });

  testWidgets('the compact header fits a narrow phone', (tester) async {
    final c = await _controller(MockClient((_) async => http.Response('{}', 404)));
    await tester.pumpWidget(_host(c, compact: true, width: 320));
    c.loadPgn('1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng5 d5 5. exd5 Nxd5 *');
    await tester.pump();
    expect(find.byKey(const Key('opening')), findsOneWidget);
    expect(tester.takeException(), isNull);
    c.dispose();
  });

  test('material text names the extra pieces', () {
    String m(String fen) => PositionHeader.materialText(Setup.parseFen(fen).board);
    expect(m('rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1'), 'Материал равный');
    expect(m('4k3/8/8/8/8/8/4P3/4K3 w - - 0 1'), 'Белые +1: лишние ♙');
    expect(m('4k3/3n4/8/8/8/8/8/R3K3 w - - 0 1'), 'Белые +2: ♖ против ♘');
    expect(m('4k3/3q4/8/8/8/8/8/1R2KR2 w - - 0 1'), 'Белые +1: ♖♖ против ♕');
  });
}
