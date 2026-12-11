@Tags(['screenshot'])
library;

import 'dart:io';
import 'dart:ui' as ui;

import 'package:chess_lens/app.dart';
import 'package:chess_lens/core/chess/openings.dart';
import 'package:chess_lens/core/engine/stockfish_service.dart';
import 'package:chess_lens/core/llm/llm_provider.dart';
import 'package:chess_lens/core/llm/model_downloader.dart';
import 'package:chess_lens/core/settings/app_settings.dart';
import 'package:chess_lens/core/settings/kv_store.dart';
import 'package:chess_lens/core/settings/secure_key_store.dart';
import 'package:chess_lens/core/voice/voice_input.dart';
import 'package:chess_lens/state/analysis_controller.dart';
import 'package:chess_lens/state/llm_registry.dart';
import 'package:chess_lens/state/model_manager.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import '../engine/fake_uci_transport.dart';
import '../matching/fake_llm_provider.dart';

/// Renders the main screen with real fonts into SCREENSHOT_DIR, to look at
/// the layout. Run: SCREENSHOT_DIR=/tmp/shots flutter test --tags screenshot
const _carlsbad = '[White "Каспаров"]\n[Black "Карпов"]\n[Event "Москва"]\n[Date "1985.??.??"]\n\n'
    '1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. cxd5 exd5 5. Bg5 Be7 6. e3 O-O 7. Bd3 Nbd7 8. Qc2 c6 9. Nge2 Re8 10. O-O Nf8 *';

List<String> _lines(String fen) {
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final moves = [
    for (final e in pos.legalMoves.entries)
      for (final to in e.value.squares) NormalMove(from: e.key, to: to).uci,
  ]..sort();
  const scores = [32, 24, 10, -15, -60];
  const wdl = ['wdl 180 780 40', 'wdl 150 790 60', 'wdl 110 800 90', 'wdl 60 790 150', 'wdl 30 700 270'];
  return [
    for (var i = 0; i < moves.length && i < 4; i++)
      'info depth 22 multipv ${i + 1} score cp ${scores[i]} ${wdl[i]} pv ${moves[i]} ${moves[(i + 3) % moves.length]}',
  ];
}

Future<void> _loadFonts() async {
  const dir = '/opt/flutter-sdk/flutter/bin/cache/artifacts/material_fonts';
  Future<void> load(String family, List<String> files) async {
    final loader = FontLoader(family);
    for (final f in files) {
      final bytes = File(f).readAsBytesSync();
      loader.addFont(Future.value(ByteData.sublistView(bytes)));
    }
    await loader.load();
  }

  await load('Roboto', ['$dir/Roboto-Regular.ttf', '$dir/Roboto-Medium.ttf', '$dir/Roboto-Bold.ttf', '$dir/Roboto-Italic.ttf']);
  await load('MaterialIcons', ['$dir/MaterialIcons-Regular.otf']);
}

void main() {
  final out = Platform.environment['SCREENSHOT_DIR'];

  testWidgets('main screen', (tester) async {
    await tester.runAsync(_loadFonts);
    final view = tester.view;
    view.physicalSize = const Size(412 * 2, 915 * 2);
    view.devicePixelRatio = 2;
    addTearDown(view.reset);

    final settings = AppSettings(store: MemoryKvStore(), cores: 4);
    final keys = MemoryKeyStore('k');
    final models = ModelManager(ModelDownloader(directory: () async => Directory.systemTemp));
    final llm = LlmRegistry(
      settings: settings,
      keyStore: keys,
      models: models,
      geminiFactory: (_) => FakeLlmProvider(jsonResponse: '{"matches":[]}'),
      localFactory: (_) => FakeLlmProvider(jsonResponse: '{"matches":[]}'),
    );
    final controller = AnalysisController(
      engine: StockfishService(FakeUciTransport(infoLinesFor: _lines)),
      settings: settings,
      llm: llm,
      runner: inlineRunner,
      openings: OpeningBook.parse(File('assets/openings.tsv').readAsStringSync()),
    );
    final boundary = GlobalKey();
    await tester.pumpWidget(RepaintBoundary(
      key: boundary,
      child: ChessLensApp(
        settings: settings,
        keyStore: keys,
        models: models,
        llm: llm,
        controller: controller,
        voice: const NoVoiceInput(),
      ),
    ));
    controller.loadPgn(_carlsbad);
    controller.toEnd();
    for (var i = 0; i < 40; i++) {
      await tester.pump(const Duration(milliseconds: 50));
    }

    Future<void> shot(String name) async {
      if (out == null) return;
      // Piece images decode off the fake clock.
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 400)));
      await tester.pump(const Duration(milliseconds: 50));
      final ro = boundary.currentContext!.findRenderObject()! as RenderRepaintBoundary;
      await tester.runAsync(() async {
        final img = await ro.toImage(pixelRatio: 1);
        final png = await img.toByteData(format: ui.ImageByteFormat.png);
        Directory(out).createSync(recursive: true);
        File('$out/$name.png').writeAsBytesSync(png!.buffer.asUint8List());
      });
    }

    await shot('main');
    expect(find.byKey(const Key('info-panel')), findsOneWidget);
    expect(find.byKey(const Key('structure')), findsOneWidget);
    expect(find.byKey(const Key('open-search')), findsNothing);
    expect(tester.takeException(), isNull);

    await tester.drag(find.byKey(const Key('content')), const Offset(0, 200));
    for (var i = 0; i < 12; i++) {
      await tester.pump(const Duration(milliseconds: 50));
    }
    await shot('search');
    await tester.tap(find.byKey(const Key('close-search')));
    for (var i = 0; i < 12; i++) {
      await tester.pump(const Duration(milliseconds: 50));
    }

    // Results of a targeted search, then a card opened on the board.
    await settings.setLlmMode(LlmMode.off);
    controller.loadFen('r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4');
    for (var i = 0; i < 10; i++) {
      await tester.pump(const Duration(milliseconds: 50));
    }
    final done = controller.search('жертва фигуры');
    for (var i = 0; i < 3; i++) {
      await tester.pump(const Duration(milliseconds: 1));
    }
    await shot('progress');
    await tester.runAsync(() => done);
    for (var i = 0; i < 20; i++) {
      await tester.pump(const Duration(milliseconds: 50));
    }
    await shot('results');
    final first = controller.outcome!.matches.first.lineId;
    await tester.tap(find.byKey(Key('match-$first')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 160));
    await shot('flight');
    for (var i = 0; i < 12; i++) {
      await tester.pump(const Duration(milliseconds: 50));
    }
    await shot('preview');
    expect(tester.takeException(), isNull);
    controller.dispose();
  });
}
