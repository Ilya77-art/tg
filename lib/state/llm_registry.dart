import 'package:flutter/foundation.dart';

import '../core/llm/gemini_provider.dart';
import '../core/llm/llm_provider.dart';
import '../core/llm/local_qwen_provider.dart';
import '../core/llm/qwen_model_catalog.dart';
import '../core/settings/app_settings.dart';
import '../core/settings/secure_key_store.dart';
import 'model_manager.dart';

/// Builds and caches the [LlmProvider] matching the current settings and
/// releases the on-device model when it is no longer selected (a 1.5–3B
/// model holds 1–2.5 GB of RAM).
class LlmRegistry extends ChangeNotifier {
  LlmRegistry({
    required this.settings,
    required this.keyStore,
    required this.models,
    LlmProvider Function(QwenModelSpec spec)? localFactory,
    LlmProvider Function(String model)? geminiFactory,
  }) {
    _localFactory = localFactory ??
        (spec) => LocalQwenProvider(spec: spec, modelPath: () => models.installedPath(spec));
    _geminiFactory = geminiFactory ?? (model) => GeminiProvider(apiKey: keyStore.readGeminiKey, model: model);
    settings.addListener(_onSettings);
  }

  final AppSettings settings;
  final ApiKeyStore keyStore;
  final ModelManager models;
  late final LlmProvider Function(QwenModelSpec spec) _localFactory;
  late final LlmProvider Function(String model) _geminiFactory;

  LlmProvider? _local;
  QwenModelSpec? _localSpec;
  LlmProvider? _gemini;
  String? _geminiModel;

  /// Provider for the selected mode, or `null` in [LlmMode.off].
  LlmProvider? get current {
    switch (settings.llmMode) {
      case LlmMode.off:
        return null;
      case LlmMode.localQwen:
        final spec = settings.qwenModel;
        if (_local == null || _localSpec != spec) {
          _local?.dispose();
          _local = _localFactory(spec);
          _localSpec = spec;
        }
        return _local;
      case LlmMode.gemini:
        final model = settings.geminiModel;
        if (_gemini == null || _geminiModel != model) {
          _gemini?.dispose();
          _gemini = _geminiFactory(model);
          _geminiModel = model;
        }
        return _gemini;
    }
  }

  Future<LlmStatus> status() async {
    final p = current;
    if (p == null) return const LlmStatus(LlmReadiness.ready, 'LLM отключена');
    return p.status();
  }

  void _onSettings() {
    // Free the on-device model's memory as soon as another mode is chosen.
    if (settings.llmMode != LlmMode.localQwen && _local != null) {
      _local!.dispose();
      _local = null;
      _localSpec = null;
    }
    notifyListeners();
  }

  /// Re-evaluates provider readiness (e.g. after the API key changed).
  void refresh() => notifyListeners();

  /// Unloads the local model (e.g. when the app goes to background).
  Future<void> releaseMemory() async {
    final l = _local;
    if (l is LocalQwenProvider) await l.unload();
  }

  @override
  void dispose() {
    settings.removeListener(_onSettings);
    _local?.dispose();
    _gemini?.dispose();
    super.dispose();
  }
}
