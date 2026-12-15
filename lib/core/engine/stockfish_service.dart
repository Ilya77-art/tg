import 'dart:async';

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import 'engine_models.dart';
import 'position_cache.dart';
import 'uci_parser.dart';
import 'uci_transport.dart';

export '../cancel_token.dart';

class EngineException implements Exception {
  const EngineException(this.message);
  final String message;
  @override
  String toString() => 'EngineException: $message';
}

/// High-level UCI session on top of a [UciTransport].
///
/// * performs the `uci`/`isready` handshake;
/// * applies `Threads`, `Hash` and `MultiPV` only when they change;
/// * serializes searches: a new [analyse] call stops the running search,
///   waits for its `bestmove` and only then starts the next one, so `info`
///   lines of two searches can never be mixed up;
/// * keeps, for every MultiPV slot, the deepest *exact* score.
class StockfishService {
  StockfishService(
    this._transport, {
    this.handshakeTimeout = const Duration(seconds: 20),
    this.searchSafetyMargin = const Duration(seconds: 20),
    this.maxDepthSearchTime = const Duration(minutes: 3),
    this.cache,
  });

  /// Finished searches by position: a position seen again is answered from
  /// here when a remembered search is deep and wide enough.
  final PositionCache? cache;

  final UciTransport _transport;
  final Duration handshakeTimeout;
  final Duration searchSafetyMargin;
  final Duration maxDepthSearchTime;

  final _lines = StreamController<String>.broadcast();
  StreamSubscription<String>? _sub;
  bool _handshakeDone = false;
  Future<void>? _initializing;
  EngineConfig? _appliedOptions;
  _ActiveSearch? _active;
  Future<void> _tail = Future.value();
  bool _disposed = false;

  String? engineName;

  /// Raw engine output (for a debug console).
  Stream<String> get rawOutput => _lines.stream;

  bool get isSearching => _active != null;

  Future<void> ensureReady() {
    if (_disposed) throw const EngineException('Движок остановлен');
    if (_handshakeDone && _transport.isRunning) return Future.value();
    return _initializing ??= _init().whenComplete(() => _initializing = null);
  }

  Future<void> _init() async {
    _handshakeDone = false;
    _appliedOptions = null;
    try {
      await _transport.start();
    } catch (e) {
      throw EngineException('Не удалось запустить Stockfish: $e');
    }
    _sub ??= _transport.output.listen(
      _onLine,
      onError: (Object error) {
        _handshakeDone = false;
        final failure = EngineException('Прервалась связь со Stockfish. $error');
        _active?.fail(failure);
        if (!_lines.isClosed && _waiting) _lines.addError(failure);
      },
      onDone: () {
        _handshakeDone = false;
        _active?.fail(const EngineException('Stockfish неожиданно завершился'));
      },
    );
    final uciok = _waitFor((l) => l == 'uciok', handshakeTimeout);
    _transport.send('uci');
    await uciok;
    // Win/draw/loss chances next to the score (ignored by engines that
    // do not know the option).
    _transport.send('setoption name UCI_ShowWDL value true');
    await _isReady();
    _handshakeDone = true;
  }

  void _onLine(String raw) {
    final line = raw.trim();
    if (line.isEmpty) return;
    if (line.startsWith('id name ')) engineName = line.substring(8);
    _lines.add(line);
    _active?.handle(line);
  }

  bool _waiting = false;
  Future<String> _waitFor(bool Function(String) test, Duration timeout) async {
    _waiting = true;
    try {
      return await _lines.stream.firstWhere(test).timeout(
        timeout,
        onTimeout: () => throw const EngineException('Stockfish не отвечает'),
      );
    } finally {
      _waiting = false;
    }
  }

  Future<void> _isReady() async {
    final ok = _waitFor((l) => l == 'readyok', handshakeTimeout);
    _transport.send('isready');
    await ok;
  }

  Future<void> _applyOptions(EngineConfig config) async {
    final prev = _appliedOptions;
    var changed = false;
    if (prev?.threads != config.threads) {
      _transport.send('setoption name Threads value ${config.threads}');
      changed = true;
    }
    if (prev?.hashMb != config.hashMb) {
      _transport.send('setoption name Hash value ${config.hashMb}');
      changed = true;
    }
    if (prev?.multiPv != config.multiPv) {
      _transport.send('setoption name MultiPV value ${config.multiPv}');
      changed = true;
    }
    if (changed) await _isReady();
    _appliedOptions = config;
  }

  Future<T> _enqueue<T>(Future<T> Function() task) {
    final result = _tail.then((_) => task());
    _tail = result.then((_) {}, onError: (_) {});
    return result;
  }

  /// Runs a MultiPV search on [fen].
  ///
  /// Calling [analyse] again (or cancelling [cancel]) stops this search;
  /// the future then completes with the lines found so far and
  /// `cancelled == true`.
  ///
  /// With [fresh] the remembered searches are not asked: the position is
  /// searched anew (and the new search is remembered instead).
  Future<AnalysisResult> analyse(
    String fen,
    EngineConfig config, {
    void Function(AnalysisProgress progress)? onProgress,
    CancelToken? cancel,
    bool fresh = false,
  }) {
    _active?.requestStop();
    final hit = fresh ? null : cache?.lookup(fen, config);
    if (hit != null) {
      onProgress?.call(AnalysisProgress(fen: fen, depth: hit.depth, targetDepth: config.depth, lines: hit.lines));
      return Future.value(hit);
    }
    return _enqueue(() => _search(fen, config, onProgress, cancel)).then((r) {
      cache?.store(r);
      return r;
    });
  }

  /// Stops the running search, if any.
  void stop() => _active?.requestStop();

  /// A new game: stops the running search and clears Stockfish's hash
  /// (`ucinewgame`), so that nothing of the previous game steers the next
  /// searches. Queued like a search.
  Future<void> newGame() {
    _active?.requestStop();
    return _enqueue(() async {
      if (_disposed) return;
      await ensureReady();
      _transport.send('ucinewgame');
      await _isReady();
    });
  }

  Future<AnalysisResult> _search(
    String fen,
    EngineConfig config,
    void Function(AnalysisProgress progress)? onProgress,
    CancelToken? cancel,
  ) async {
    final Position position;
    try {
      position = Chess.fromSetup(Setup.parseFen(fen));
    } catch (e) {
      throw EngineException('Некорректная позиция (FEN): $e');
    }
    if (!position.hasSomeLegalMoves) {
      return AnalysisResult(
        fen: fen,
        lines: const [],
        config: config,
        terminal: position.isCheckmate ? 'checkmate' : 'stalemate',
      );
    }
    if (cancel?.isCancelled ?? false) {
      return AnalysisResult(fen: fen, lines: const [], config: config, cancelled: true);
    }

    await ensureReady();
    await _applyOptions(config);

    final search = _ActiveSearch(
      fen: fen,
      whiteToMove: position.turn == Side.white,
      config: config,
      onProgress: onProgress,
      sendStop: () {
        if (_transport.isRunning) _transport.send('stop');
      },
    );
    _active = search;
    cancel?.onCancel(() => search.requestStop());

    final limit = config.movetimeMs != null
        ? Duration(milliseconds: config.movetimeMs!) + searchSafetyMargin
        : maxDepthSearchTime;
    final safety = Timer(limit, () => search.requestStop(timedOut: true));
    // Last resort if the engine never answers `stop` with `bestmove`.
    final watchdog = Timer(limit + searchSafetyMargin, () {
      search.fail(const EngineException('Stockfish не завершил расчёт вовремя'));
    });

    try {
      _transport.send('position fen $fen');
      _transport.send(config.goCommand);
      final bestMove = await search.done;
      return AnalysisResult(
        fen: fen,
        lines: search.sortedLines(),
        config: config,
        bestMove: bestMove,
        cancelled: search.stopRequested && !search.timedOut,
        bestSince: search.bestSince(),
      );
    } finally {
      safety.cancel();
      watchdog.cancel();
      _active = null;
    }
  }

  Future<void> dispose() async {
    _disposed = true;
    _active?.requestStop();
    await _sub?.cancel();
    await _transport.dispose();
    await _lines.close();
  }
}

class _ActiveSearch {
  _ActiveSearch({
    required this.fen,
    required this.whiteToMove,
    required this.config,
    required this.onProgress,
    required this.sendStop,
  });

  final String fen;
  final bool whiteToMove;
  final EngineConfig config;
  final void Function(AnalysisProgress)? onProgress;
  final void Function() sendStop;

  final _completer = Completer<String?>();
  final Map<int, EngineLine> _byPv = {};

  /// The best (MultiPV 1) first move at every depth.
  final Map<int, String> _bestAt = {};
  bool stopRequested = false;
  bool timedOut = false;
  int _lastDepth = 0;
  DateTime _lastEmit = DateTime.fromMillisecondsSinceEpoch(0);
  int? _nps;

  Future<String?> get done => _completer.future;

  void requestStop({bool timedOut = false}) {
    if (stopRequested || _completer.isCompleted) return;
    stopRequested = true;
    this.timedOut = timedOut;
    sendStop();
  }

  void fail(Object error) {
    if (!_completer.isCompleted) _completer.completeError(error);
  }

  void handle(String line) {
    if (_completer.isCompleted) return;
    if (line.startsWith('bestmove')) {
      final bm = UciParser.parseBestMove(line);
      _emit(force: true);
      _completer.complete(bm?.move);
      return;
    }
    if (!line.startsWith('info')) return;
    final info = UciParser.parseInfo(line, whiteToMove: whiteToMove);
    if (info == null) return;
    if (info.nps != null) _nps = info.nps;
    if (!info.hasLine || info.multipv > config.multiPv) return;

    final existing = _byPv[info.multipv];
    final accept = info.bound == ScoreBound.exact
        ? existing == null || info.depth! >= existing.depth
        : existing == null;
    if (!accept) return;
    _byPv[info.multipv] = info.toLine();
    if (info.multipv == 1 && info.bound == ScoreBound.exact) _bestAt[info.depth!] = info.pv.first;

    final depthChanged = info.depth! > _lastDepth;
    if (depthChanged) _lastDepth = info.depth!;
    _emit(force: depthChanged);
  }

  void _emit({bool force = false}) {
    final cb = onProgress;
    if (cb == null || _byPv.isEmpty) return;
    final now = DateTime.now();
    if (!force && now.difference(_lastEmit) < const Duration(milliseconds: 250)) return;
    _lastEmit = now;
    cb(AnalysisProgress(
      fen: fen,
      depth: _lastDepth,
      targetDepth: config.depth,
      lines: sortedLines(),
      nps: _nps,
    ));
  }

  /// The smallest depth from which the final best move was the best at
  /// every depth reported.
  int? bestSince() {
    final lines = sortedLines();
    if (lines.isEmpty || lines.first.pvUci.isEmpty || _bestAt.isEmpty) return null;
    final best = lines.first.pvUci.first;
    final depths = _bestAt.keys.toList()..sort();
    int? since;
    for (final d in depths.reversed) {
      if (_bestAt[d] != best) break;
      since = d;
    }
    return since;
  }

  List<EngineLine> sortedLines() {
    final keys = _byPv.keys.toList()..sort();
    return [for (final k in keys) _byPv[k]!];
  }
}
