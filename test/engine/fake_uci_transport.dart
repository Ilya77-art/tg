import 'dart:async';

import 'package:chess_lens/core/engine/uci_transport.dart';

/// Scripted UCI engine used by tests.
///
/// Responds to the handshake, and to `go` with [infoLinesFor] followed by a
/// `bestmove`. When [holdSearch] is true the search keeps "thinking" until a
/// `stop` arrives (to test cancellation).
class FakeUciTransport implements UciTransport {
  FakeUciTransport({required this.infoLinesFor, this.holdSearch = false});

  /// Info lines to emit for a `go` on the given FEN.
  final List<String> Function(String fen) infoLinesFor;
  bool holdSearch;

  final sent = <String>[];
  final _out = StreamController<String>.broadcast();
  bool _running = false;
  String _fen = '';
  bool _searching = false;

  @override
  Stream<String> get output => _out.stream;

  @override
  bool get isRunning => _running;

  @override
  Future<void> start() async => _running = true;

  void _emit(String l) => scheduleMicrotask(() => _out.add(l));

  @override
  void send(String command) {
    sent.add(command);
    if (command == 'uci') {
      _emit('id name FakeFish 1');
      _emit('option name MultiPV type spin default 1 min 1 max 500');
      _emit('uciok');
    } else if (command == 'isready') {
      _emit('readyok');
    } else if (command.startsWith('position fen ')) {
      _fen = command.substring('position fen '.length);
    } else if (command.startsWith('go')) {
      _searching = true;
      final lines = infoLinesFor(_fen);
      for (final l in lines) {
        _emit(l);
      }
      if (!holdSearch) {
        _searching = false;
        _emit('bestmove ${_firstMove(lines)}');
      }
    } else if (command == 'stop') {
      if (_searching) {
        _searching = false;
        _emit('bestmove ${_firstMove(infoLinesFor(_fen))}');
      }
    }
  }

  String _firstMove(List<String> lines) {
    for (final l in lines) {
      final i = l.indexOf(' pv ');
      if (i != -1) return l.substring(i + 4).split(' ').first;
    }
    return '(none)';
  }

  @override
  Future<void> dispose() async {
    _running = false;
    await _out.close();
  }
}
