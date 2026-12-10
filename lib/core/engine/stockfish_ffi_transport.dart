import 'dart:async';

import 'package:multistockfish/multistockfish.dart';

import 'uci_transport.dart';

/// [UciTransport] backed by the native Stockfish 19 build shipped by the
/// `multistockfish` plugin (C++ compiled for Android/iOS, called via FFI).
///
/// The engine search runs on its own native threads and stdout is pumped by
/// a dedicated native reader thread, so the Flutter UI isolate only receives
/// short text lines and is never blocked by the search itself.
class StockfishFfiTransport implements UciTransport {
  StockfishFfiTransport({this.flavor = StockfishFlavor.light});

  final StockfishFlavor flavor;

  Stockfish? _engine;
  Future<void>? _starting;
  final _out = StreamController<String>.broadcast();

  @override
  Stream<String> get output => _out.stream;

  @override
  bool get isRunning => _engine?.state.value == StockfishState.ready;

  @override
  Future<void> start() {
    if (isRunning) return Future.value();
    return _starting ??= _doStart().whenComplete(() => _starting = null);
  }

  Future<void> _doStart() async {
    final engine = await Stockfish.create(flavor: flavor, onStdout: _out.add);
    _engine = engine;
  }

  @override
  void send(String command) {
    final engine = _engine;
    if (engine == null || engine.state.value != StockfishState.ready) {
      throw StateError('Stockfish is not running');
    }
    engine.stdin = command;
  }

  @override
  Future<void> dispose() async {
    final engine = _engine;
    _engine = null;
    if (engine != null) await engine.dispose();
    await _out.close();
  }
}
