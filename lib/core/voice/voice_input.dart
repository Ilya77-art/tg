import 'dart:async';

import 'package:speech_to_text/speech_recognition_result.dart';
import 'package:speech_to_text/speech_to_text.dart';

/// Speech-to-text for the search query.
abstract interface class VoiceInput {
  /// Asks for microphone/speech permission on first use.
  Future<bool> initialize();

  /// Starts listening; [onText] gets partial and final transcripts.
  Future<void> listen({required void Function(String text, bool isFinal) onText, void Function()? onDone});

  Future<void> stop();
}

/// Platform speech recognition (Android SpeechRecognizer / iOS Speech).
class SpeechVoiceInput implements VoiceInput {
  SpeechVoiceInput([SpeechToText? speech]) : _speech = speech ?? SpeechToText();

  final SpeechToText _speech;
  bool? _ready;
  void Function()? _onDone;

  /// Words the recognizer should expect (biasing, where supported).
  static const chessPhrases = [
    'жертва пешки',
    'жертва качества',
    'атака на короля',
    'размен ферзей',
    'эндшпиль',
    'гамбит',
    'вскрыть центр',
    'вертикаль',
    'проходная',
    'форпост',
    'вечный шах',
    'атака меньшинства',
    'профилактика',
    'разноцветные слоны',
  ];

  @override
  Future<bool> initialize() async {
    // A refusal is not cached: the user may grant the permission later.
    if (_ready == true) return true;
    try {
      _ready = await _init();
    } catch (_) {
      _ready = false;
    }
    return _ready!;
  }

  Future<bool> _init() => _speech.initialize(
      onStatus: (s) {
        if (s == SpeechToText.doneStatus || s == SpeechToText.notListeningStatus) {
          final cb = _onDone;
          _onDone = null;
          cb?.call();
        }
      },
      onError: (_) {
        final cb = _onDone;
        _onDone = null;
        cb?.call();
      },
    );

  @override
  Future<void> listen({required void Function(String text, bool isFinal) onText, void Function()? onDone}) async {
    if (!await initialize()) {
      onDone?.call();
      return;
    }
    _onDone = onDone;
    await _speech.listen(
      onResult: (SpeechRecognitionResult r) => onText(r.recognizedWords, r.finalResult),
      listenOptions: SpeechListenOptions(
        localeId: 'ru_RU',
        partialResults: true,
        cancelOnError: true,
        listenMode: ListenMode.search,
        pauseFor: const Duration(seconds: 3),
        listenFor: const Duration(seconds: 20),
        contextualPhrases: chessPhrases,
      ),
    );
  }

  @override
  Future<void> stop() => _speech.stop();
}

/// Used where speech recognition is not available (tests, desktop).
class NoVoiceInput implements VoiceInput {
  const NoVoiceInput();

  @override
  Future<bool> initialize() async => false;

  @override
  Future<void> listen({required void Function(String text, bool isFinal) onText, void Function()? onDone}) async =>
      onDone?.call();

  @override
  Future<void> stop() async {}
}
