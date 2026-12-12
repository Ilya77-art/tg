import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chess_lens/core/engine/uci_transport.dart';

/// Runs a desktop Stockfish binary as a child process. Used only by the
/// end-to-end tests on the host; the app itself uses [StockfishFfiTransport].
class ProcessUciTransport implements UciTransport {
  ProcessUciTransport(this.executable);

  final String executable;
  Process? _process;
  final _out = StreamController<String>.broadcast();

  @override
  Future<void> start() async {
    if (_process != null) return;
    final p = await Process.start(executable, const []);
    _process = p;
    p.stdout.transform(utf8.decoder).transform(const LineSplitter()).listen(_out.add);
    p.stderr.drain<void>();
  }

  @override
  Stream<String> get output => _out.stream;

  @override
  bool get isRunning => _process != null;

  @override
  void send(String command) => _process?.stdin.writeln(command);

  @override
  Future<void> dispose() async {
    final p = _process;
    _process = null;
    if (p == null) return;
    p.stdin.writeln('quit');
    await p.exitCode.timeout(const Duration(seconds: 3), onTimeout: () {
      p.kill();
      return -1;
    });
    await _out.close();
  }
}
