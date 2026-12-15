import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'uci_transport.dart';

/// On Windows the engine lives next to the application, independent of
/// the user's current directory or PATH. The same transport runs desktop E2E tests.
class ProcessUciTransport implements UciTransport {
  ProcessUciTransport(this.executable);

  factory ProcessUciTransport.bundled() => ProcessUciTransport(
    File.fromUri(File(Platform.resolvedExecutable).uri.resolve('engine/stockfish.exe')).path,
  );

  final String executable;
  final _out = StreamController<String>.broadcast();
  Process? _process;
  Future<void>? _starting;
  bool _closed = false;

  @override
  Stream<String> get output => _out.stream;

  @override
  bool get isRunning => !_closed && _process != null;

  @override
  Future<void> start() {
    if (_closed) throw StateError('Движок закрыт');
    if (isRunning) return Future.value();
    return _starting ??= _launch().whenComplete(() => _starting = null);
  }

  Future<void> _launch() async {
    final binary = File(executable).absolute;
    if (!await binary.exists()) {
      throw const FileSystemException('Не найден Stockfish. Распакуйте архив приложения целиком.');
    }
    final p = await Process.start(binary.path, const [], workingDirectory: binary.parent.path);
    _process = p;
    void failed(Object error) {
      if (_closed || _process != p) return;
      _process = null;
      p.kill();
      _out.addError(error);
    }

    p.stdin.done.catchError(failed);
    p.stderr.drain<void>().catchError(failed);
    p.stdout.transform(const Utf8Decoder(allowMalformed: true)).transform(const LineSplitter()).listen(
      (line) {
        if (!_closed && _process == p) _out.add(line);
      },
      onError: failed,
      onDone: () => failed(StateError('Stockfish завершился')),
    );
  }

  @override
  void send(String command) {
    final p = _process;
    if (p == null || _closed) throw StateError('Движок не запущен');
    p.stdin.writeln(command);
  }

  @override
  Future<void> dispose() async {
    if (_closed) return;
    _closed = true;
    try {
      await _starting;
    } catch (_) {
      // The caller of start receives the launch error.
    }
    final p = _process;
    _process = null;
    if (p != null) {
      try {
        p.stdin.writeln('quit');
        await p.stdin.close().timeout(const Duration(seconds: 1));
      } catch (_) {
        p.kill();
      }
      await p.exitCode.timeout(const Duration(seconds: 3), onTimeout: () {
        p.kill();
        return -1;
      });
    }
    await _out.close();
  }
}
