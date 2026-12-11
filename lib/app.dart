import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import 'core/settings/app_settings.dart';
import 'core/settings/secure_key_store.dart';
import 'core/voice/voice_input.dart';
import 'state/analysis_controller.dart';
import 'state/llm_registry.dart';
import 'state/maia_manager.dart';
import 'state/model_manager.dart';
import 'ui/screens/analysis_screen.dart';
import 'ui/theme.dart';

class ChessLensApp extends StatefulWidget {
  const ChessLensApp({
    super.key,
    required this.settings,
    required this.keyStore,
    required this.models,
    required this.llm,
    required this.controller,
    this.voice = const NoVoiceInput(),
    this.maia,
    this.onDispose,
  });

  final AppSettings settings;
  final ApiKeyStore keyStore;
  final ModelManager models;
  final LlmRegistry llm;
  final AnalysisController controller;
  final VoiceInput voice;

  /// Downloads and runs the Maia network (null in most tests).
  final MaiaManager? maia;
  final Future<void> Function()? onDispose;

  @override
  State<ChessLensApp> createState() => _ChessLensAppState();
}

class _ChessLensAppState extends State<ChessLensApp> {
  late final AppLifecycleListener _lifecycle;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(
      // Do not burn battery in the background.
      onHide: () {
        widget.controller.stopAnalysis();
        unawaited(widget.controller.engine.cache?.flush().catchError((Object _) {}));
      },
      onDetach: () => widget.onDispose?.call(),
    );
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return MultiProvider(
      providers: [
        ChangeNotifierProvider.value(value: widget.settings),
        Provider<ApiKeyStore>.value(value: widget.keyStore),
        Provider<VoiceInput>.value(value: widget.voice),
        ChangeNotifierProvider.value(value: widget.models),
        ChangeNotifierProvider.value(value: widget.llm),
        ChangeNotifierProvider.value(value: widget.controller),
        ChangeNotifierProvider<MaiaManager?>.value(value: widget.maia),
      ],
      child: MaterialApp(
        title: 'ChessLens',
        debugShowCheckedModeBanner: false,
        theme: AppTheme.light(),
        home: const AnalysisScreen(),
      ),
    );
  }
}
