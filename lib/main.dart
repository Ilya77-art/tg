import 'dart:io';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:path_provider/path_provider.dart';

import 'app.dart';
import 'ui/screens/quick_start.dart';
import 'core/chess/openings.dart';
import 'core/engine/position_cache.dart';
import 'core/engine/process_uci_transport.dart';
import 'core/engine/stockfish_ffi_transport.dart';
import 'core/engine/stockfish_service.dart';
import 'core/lichess/lichess_services.dart';
import 'core/llm/model_downloader.dart';
import 'core/masters/lichess_masters.dart';
import 'core/neural/maia.dart';
import 'core/settings/app_settings.dart';
import 'core/settings/kv_store.dart';
import 'core/settings/secure_key_store.dart';
import 'state/analysis_controller.dart';
import 'state/llm_registry.dart';
import 'state/maia_manager.dart';
import 'state/model_manager.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();

  final settings = AppSettings();
  await settings.load();

  final keyStore = SecureKeyStore();
  final models = ModelManager(ModelDownloader(directory: getApplicationSupportDirectory));
  await models.refresh();

  final llm = LlmRegistry(
    settings: settings,
    keyStore: keyStore,
    models: models,
    // The on-device model keeps what it has read of its long instructions
    // here (removed when the model is unloaded).
    prefixDir: getTemporaryDirectory,
  );
  final maia = MaiaManager(store: MaiaStore(directory: getApplicationSupportDirectory), settings: settings);
  await maia.refresh();
  // Positions searched before (in any mode, before a restart) are not
  // searched again.
  final cache = PositionCache(
    file: () async => File('${(await getApplicationSupportDirectory()).path}/position_cache.json'),
  );
  await cache.load();
  final engine = StockfishService(
    Platform.isWindows ? ProcessUciTransport.bundled() : StockfishFfiTransport(),
    cache: cache,
  );
  final controller = AnalysisController(
    engine: engine,
    settings: settings,
    llm: llm,
    masters: LichessMastersClient(token: keyStore.readLichessToken),
    lichess: LichessServices(token: keyStore.readLichessToken),
    session: PrefsKvStore(),
    human: maia,
  );
  // The game of the previous launch comes back before the first analysis.
  await controller.restoreSession();
  final quick = await QuickStart.preferred(controller.session);
  controller.start();
  // Opening names are not needed for the first frame.
  rootBundle.loadString('assets/openings.tsv').then(
    (tsv) => controller.openings = OpeningBook.parse(tsv),
    onError: (Object _) {},
  );

  runApp(ChessLensApp(
    quickStart: quick,
    settings: settings,
    keyStore: keyStore,
    models: models,
    llm: llm,
    controller: controller,
    maia: maia,
    onDispose: engine.dispose,
  ));
}
