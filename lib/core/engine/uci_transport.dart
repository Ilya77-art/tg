import 'dart:async';

/// Raw line-based connection to a UCI engine.
///
/// The production implementation wraps the native Stockfish build
/// ([StockfishFfiTransport]); tests use a scripted fake.
abstract interface class UciTransport {
  /// Starts the engine process/thread. Idempotent.
  Future<void> start();

  /// Every line printed by the engine.
  Stream<String> get output;

  /// Sends one command line to the engine's stdin.
  void send(String command);

  /// Whether the engine is running and accepts commands.
  bool get isRunning;

  Future<void> dispose();
}
