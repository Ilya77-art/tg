import 'dart:io';

import 'package:flutter/foundation.dart';

import '../core/cancel_token.dart';
import '../core/llm/model_downloader.dart';
import '../core/llm/qwen_model_catalog.dart';

class ModelState {
  const ModelState({this.installedPath, this.partialBytes = 0, this.progress, this.error});

  final String? installedPath;
  final int partialBytes;

  /// Non-null while a download is running.
  final DownloadProgress? progress;
  final String? error;

  bool get installed => installedPath != null;
  bool get downloading => progress != null;
}

/// Observable download state of the local Qwen models.
class ModelManager extends ChangeNotifier {
  ModelManager(this._downloader);

  final ModelDownloader _downloader;
  final Map<QwenModelSpec, ModelState> _states = {};
  final Map<QwenModelSpec, CancelToken> _tokens = {};

  ModelState stateOf(QwenModelSpec spec) => _states[spec] ?? const ModelState();

  Future<String?> installedPath(QwenModelSpec spec) => _downloader.installedPath(spec);

  Future<void> refresh() async {
    try {
      await _downloader.removeOrphans();
    } on FileSystemException {
      // Best effort: a stale file only costs storage.
    }
    for (final spec in QwenModelSpec.values) {
      if (stateOf(spec).downloading) continue;
      _states[spec] = ModelState(
        installedPath: await _downloader.installedPath(spec),
        partialBytes: await _downloader.partialBytes(spec),
      );
    }
    notifyListeners();
  }

  Future<void> download(QwenModelSpec spec) async {
    if (stateOf(spec).downloading) return;
    final token = CancelToken();
    _tokens[spec] = token;
    _states[spec] = ModelState(progress: DownloadProgress(stateOf(spec).partialBytes, spec.sizeBytes));
    notifyListeners();
    var lastNotify = DateTime.fromMillisecondsSinceEpoch(0);
    try {
      final path = await _downloader.download(
        spec,
        cancel: token,
        onProgress: (p) {
          _states[spec] = ModelState(progress: p);
          final now = DateTime.now();
          if (p.verifying || now.difference(lastNotify) > const Duration(milliseconds: 200)) {
            lastNotify = now;
            notifyListeners();
          }
        },
      );
      _states[spec] = ModelState(installedPath: path);
    } on ModelDownloadException catch (e) {
      _states[spec] = ModelState(error: e.message, partialBytes: await _downloader.partialBytes(spec));
    } catch (e) {
      _states[spec] = ModelState(error: 'Ошибка загрузки: $e', partialBytes: await _downloader.partialBytes(spec));
    } finally {
      _tokens.remove(spec);
      notifyListeners();
    }
  }

  void cancel(QwenModelSpec spec) => _tokens[spec]?.cancel();

  Future<void> delete(QwenModelSpec spec) async {
    cancel(spec);
    await _downloader.delete(spec);
    _states[spec] = const ModelState();
    notifyListeners();
  }
}
