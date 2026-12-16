import 'dart:async';
import 'dart:io' show Platform;
import 'dart:ui' show AppExitResponse;

import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import 'core/settings/app_settings.dart';
import 'core/settings/secure_key_store.dart';
import 'state/analysis_controller.dart';
import 'state/llm_registry.dart';
import 'state/maia_manager.dart';
import 'state/model_manager.dart';
import 'ui/screens/analysis_screen.dart';
import 'ui/theme.dart';
import 'ui/screens/quick_start.dart';

class ChessLensApp extends StatefulWidget {
  const ChessLensApp({
    super.key,
    required this.settings,
    required this.keyStore,
    required this.models,
    required this.llm,
    required this.controller,
    this.maia,
    this.onDispose,
    this.quickStart = true,
  });

  final bool quickStart;
  final AppSettings settings;
  final ApiKeyStore keyStore;
  final ModelManager models;
  final LlmRegistry llm;
  final AnalysisController controller;

  /// Downloads and runs the Maia network (null in most tests).
  final MaiaManager? maia;
  final Future<void> Function()? onDispose;

  @override
  State<ChessLensApp> createState() => _ChessLensAppState();
}

class _ChessLensAppState extends State<ChessLensApp> {
  late final AppLifecycleListener _lifecycle;
  Future<void>? _closing;
  bool _resumeAnalysis = false;

  Future<void> _closeDesktop() async {
    widget.controller.stopAnalysis();
    try {
      await widget.controller.saveSession();
      await widget.controller.engine.cache?.flush();
    } finally {
      await widget.onDispose?.call();
    }
  }

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(
      // Do not burn battery in the background.
      onHide: () {
        _resumeAnalysis = Platform.isWindows && widget.controller.analysing;
        widget.controller.stopAnalysis();
        unawaited(widget.controller.engine.cache?.flush().catchError((Object _) {}));
      },
      onShow: () {
        if (_resumeAnalysis && _closing == null) widget.controller.restartAnalysis();
        _resumeAnalysis = false;
      },
      onExitRequested: !Platform.isWindows ? null : () async {
        try {
          await (_closing ??= _closeDesktop()).timeout(const Duration(seconds: 6));
        } catch (_) {
          // A storage failure must not trap the user in a closing window.
        }
        return AppExitResponse.exit;
      },
      onDetach: () {
        if (_closing == null) widget.onDispose?.call();
      },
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
        initialRoute: widget.quickStart ? QuickStart.route : '/',
        routes: {QuickStart.route: (_) => const QuickStart()},
      ),
    );
  }
}
