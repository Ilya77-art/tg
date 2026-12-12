import 'dart:async';

import 'package:chess_lens/core/engine/uci_transport.dart';

/// Scripted UCI engine used by tests.
///
/// Responds to the handshake, and to `go` with [infoLinesFor] followed by a
/// `bestmove`. A `go … searchmoves m1 m2` keeps the scripted lines that start
/// with those moves and makes up a line for each other searched move (or
/// asks [searchLinesFor]). When [holdSearch] is true the search keeps
/// "thinking" until a `stop` arrives (to test cancellation).
class FakeUciTransport implements UciTransport {
  FakeUciTransport({required this.infoLinesFor, this.searchLinesFor, this.holdSearch = false});

  /// Info lines to emit for a `go` on the given FEN.
  final List<String> Function(String fen) infoLinesFor;

  /// Info lines for a `go` restricted to [moves], if the test scripts them
  /// (`null`: as without it).
  final List<String>? Function(String fen, List<String> moves)? searchLinesFor;
  bool holdSearch;

  /// The `searchmoves` of every restricted search, in order.
  final searched = <List<String>>[];

  static final _pv = RegExp(r' pv (\S+)');
  static final _multipv = RegExp(r'multipv \d+');

  List<String> _linesFor(String go) {
    final i = go.indexOf(' searchmoves ');
    if (i == -1) return infoLinesFor(_fen);
    final moves = go.substring(i + ' searchmoves '.length).trim().split(RegExp(r'\s+'));
    searched.add(moves);
    final custom = searchLinesFor?.call(_fen, moves);
    if (custom != null) return custom;
    final scripted = {
      for (final l in infoLinesFor(_fen)) ?_pv.firstMatch(l)?.group(1): l,
    };
    var k = 0;
    return [
      for (final m in moves)
        (scripted[m] ?? 'info depth 12 multipv 1 score cp ${-40 - 15 * k} pv $m').replaceFirst(_multipv, 'multipv ${++k}'),
    ];
  }

  final sent = <String>[];
  final _out = StreamController<String>.broadcast();
  bool _running = false;
  String _fen = '';
  bool _searching = false;
  List<String> _lastLines = const [];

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
      final lines = _lastLines = _linesFor(command);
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
        _emit('bestmove ${_firstMove(_lastLines)}');
      }
    }
  }

  /// Ends a held search as if Stockfish had reached its depth.
  void finish() {
    if (!_searching) return;
    _searching = false;
    _emit('bestmove ${_firstMove(_lastLines)}');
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
