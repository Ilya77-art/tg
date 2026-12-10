import 'package:material_ui/material_ui.dart';
import 'package:path_provider/path_provider.dart';

import 'app.dart';
import 'core/engine/stockfish_ffi_transport.dart';
import 'core/engine/stockfish_service.dart';
import 'core/llm/model_downloader.dart';
import 'core/settings/app_settings.dart';
import 'core/settings/secure_key_store.dart';
import 'state/analysis_controller.dart';
import 'state/llm_registry.dart';
import 'state/model_manager.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();

  final settings = AppSettings();
  await settings.load();

  final keyStore = SecureKeyStore();
  final models = ModelManager(ModelDownloader(directory: getApplicationSupportDirectory));
  await models.refresh();

  final llm = LlmRegistry(settings: settings, keyStore: keyStore, models: models);
  final engine = StockfishService(StockfishFfiTransport());
  final controller = AnalysisController(engine: engine, settings: settings, llm: llm);

  runApp(ChessLensApp(
    settings: settings,
    keyStore: keyStore,
    models: models,
    llm: llm,
    controller: controller,
    onDispose: engine.dispose,
  ));
}
