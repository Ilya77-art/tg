import 'dart:async';

import 'package:flutter/foundation.dart';

import '../core/cancel_token.dart';
import '../core/neural/maia.dart';
import '../core/settings/app_settings.dart';

/// Where the analysis asks what people of the chosen rating would play.
abstract interface class HumanMoveSource implements Listenable {
  bool get enabled;
  MaiaLevel get level;

  /// [fens]: the game from its first position to the one to predict. Null
  /// when the feature is off or the network cannot be had (no network, a
  /// broken file); the reason is in the source's own state.
  Future<HumanMoves?> predict(List<String> fens);
}

/// Downloads Maia weights for the chosen rating on first use and keeps one
/// network running in a background isolate.
class MaiaManager extends ChangeNotifier implements HumanMoveSource {
  MaiaManager({
    required this.store,
    required this.settings,
    Future<HumanMovePredictor> Function(MaiaLevel level, String path)? spawn,
  }) : _spawn = spawn ?? MaiaWorker.spawn {
    _lastLevel = level;
    _lastEnabled = enabled;
    settings.addListener(_onSettings);
  }

  final MaiaStore store;
  final AppSettings settings;
  final Future<HumanMovePredictor> Function(MaiaLevel, String) _spawn;

  final Set<MaiaLevel> _installed = {};
  MaiaLevel? _downloading;
  double _progress = 0;
  CancelToken? _downloadToken;
  String? _error;
  HumanMovePredictor? _worker;
  Future<HumanMovePredictor?>? _loading;
  late MaiaLevel _lastLevel;
  late bool _lastEnabled;

  @override
  bool get enabled => settings.humanMoves;

  @override
  MaiaLevel get level => MaiaLevel.nearest(settings.maiaRating);

  bool isInstalled(MaiaLevel l) => _installed.contains(l);
  MaiaLevel? get downloading => _downloading;
  double get progress => _progress;
  String? get error => _error;

  /// The network is loaded and answers.
  bool get ready => _worker != null && _worker!.level == level;

  Future<void> refresh() async {
    for (final l in MaiaLevel.values) {
      if (await store.installedPath(l) != null) {
        _installed.add(l);
      } else {
        _installed.remove(l);
      }
    }
    notifyListeners();
  }

  void _onSettings() {
    if (level == _lastLevel && enabled == _lastEnabled) return;
    _lastLevel = level;
    _lastEnabled = enabled;
    _error = null;
    if (_worker != null && (_worker!.level != level || !enabled)) {
      unawaited(_worker!.dispose());
      _worker = null;
      _loading = null;
    }
    notifyListeners();
  }

  /// Downloads [l] now (from the settings screen).
  Future<bool> download(MaiaLevel l) async {
    if (_downloading == l) return false;
    _downloadToken?.cancel();
    final token = CancelToken();
    _downloadToken = token;
    _downloading = l;
    _progress = 0;
    _error = null;
    notifyListeners();
    var last = DateTime.fromMillisecondsSinceEpoch(0);
    try {
      await store.download(
        l,
        cancel: token,
        onProgress: (p) {
          _progress = p;
          final now = DateTime.now();
          if (now.difference(last) > const Duration(milliseconds: 150)) {
            last = now;
            notifyListeners();
          }
        },
      );
      _installed.add(l);
      return true;
    } on MaiaException catch (e) {
      if (!token.isCancelled) _error = e.message;
      return false;
    } catch (e) {
      _error = 'Ошибка загрузки Maia: $e';
      return false;
    } finally {
      if (identical(_downloadToken, token)) {
        _downloadToken = null;
        _downloading = null;
      }
      notifyListeners();
    }
  }

  void cancelDownload() => _downloadToken?.cancel();

  Future<void> delete(MaiaLevel l) async {
    if (_worker?.level == l) {
      await _worker!.dispose();
      _worker = null;
      _loading = null;
    }
    await store.delete(l);
    _installed.remove(l);
    notifyListeners();
  }

  Future<HumanMovePredictor?> _ensure() {
    final w = _worker;
    if (w != null && w.level == level) return Future.value(w);
    return _loading ??= _load(level).whenComplete(() => _loading = null);
  }

  Future<HumanMovePredictor?> _load(MaiaLevel l) async {
    var path = await store.installedPath(l);
    if (path == null) {
      if (_error != null && _downloading == null) return null; // do not retry a failed download on every move
      if (!await download(l)) return null;
      path = await store.installedPath(l);
      if (path == null) return null;
    }
    try {
      final w = await _spawn(l, path);
      if (l != level || !enabled) {
        await w.dispose();
        return null;
      }
      await _worker?.dispose();
      _worker = w;
      notifyListeners();
      return w;
    } on MaiaException catch (e) {
      _error = e.message;
      notifyListeners();
      return null;
    }
  }

  @override
  Future<HumanMoves?> predict(List<String> fens) async {
    if (!enabled || fens.isEmpty) return null;
    final w = await _ensure();
    if (w == null || w.level != level) return null;
    try {
      return await w.predict(fens);
    } on MaiaException {
      return null;
    }
  }

  @override
  void dispose() {
    settings.removeListener(_onSettings);
    _downloadToken?.cancel();
    unawaited(_worker?.dispose());
    super.dispose();
  }
}
