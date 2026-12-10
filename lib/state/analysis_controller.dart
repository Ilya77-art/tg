import 'dart:async';
import 'dart:isolate';

import 'package:dartchess/dartchess.dart';
import 'package:flutter/foundation.dart';

import '../core/chess/line_validator.dart';
import '../core/engine/engine_models.dart';
import '../core/engine/stockfish_service.dart';
import '../core/features/position_feature_extractor.dart';
import '../core/features/position_features.dart';
import '../core/llm/llm_provider.dart';
import '../core/matching/match_models.dart';
import '../core/matching/scenario_matcher_service.dart';
import '../core/settings/app_settings.dart';
import 'llm_registry.dart';

/// Runs CPU-heavy work off the UI isolate (default: [Isolate.run]).
typedef BackgroundRunner = Future<R> Function<R>(R Function() task);

Future<R> isolateRunner<R>(R Function() task) => Isolate.run(task);
Future<R> inlineRunner<R>(R Function() task) async => task();

class GamePly {
  const GamePly({required this.uci, required this.san, required this.fenAfter});
  final String uci;
  final String san;
  final String fenAfter;
}

enum SearchPhase { idle, analysing, extracting, ranking, done, error }

class ExplanationState {
  const ExplanationState({this.loading = false, this.text, this.fromLlm = false, this.unverified = const []});
  final bool loading;
  final String? text;
  final bool fromLlm;
  final List<String> unverified;
}

class _CachedAnalysis {
  _CachedAnalysis(this.result, this.lines);
  final AnalysisResult result;
  final List<ValidatedLine> lines;
  List<LineProfile>? profiles;
  PositionContext? context;
}

/// Application state of the analysis screen.
///
/// Owns the move history, drives Stockfish, runs the deterministic feature
/// extraction in a background isolate and the semantic matcher, and keeps
/// the line preview shown on the board.
class AnalysisController extends ChangeNotifier {
  AnalysisController({
    required this.engine,
    required this.settings,
    required this.llm,
    this.extractor = const PositionFeatureExtractor(),
    BackgroundRunner? runner,
  }) : _runner = runner ?? isolateRunner;

  final StockfishService engine;
  final AppSettings settings;
  final LlmRegistry llm;
  final PositionFeatureExtractor extractor;
  final BackgroundRunner _runner;

  // ------------------------------------------------------------------ game

  String _rootFen = kInitialFEN;
  final List<GamePly> _plies = [];
  int _cursor = 0;
  bool _flipped = false;
  bool _autoAnalyse = false;

  String get rootFen => _rootFen;
  List<GamePly> get plies => List.unmodifiable(_plies);
  int get cursor => _cursor;
  String get fen => _cursor == 0 ? _rootFen : _plies[_cursor - 1].fenAfter;
  Position get position => Chess.fromSetup(Setup.parseFen(fen));
  bool get flipped => _flipped;
  bool get autoAnalyse => _autoAnalyse;
  bool get canBack => _cursor > 0;
  bool get canForward => _cursor < _plies.length;
  String? get lastMoveUci => _cursor == 0 ? null : _plies[_cursor - 1].uci;

  void flip() {
    _flipped = !_flipped;
    notifyListeners();
  }

  void setAutoAnalyse(bool v) {
    _autoAnalyse = v;
    notifyListeners();
    if (v) unawaited(analyse());
  }

  /// Plays [move] from the current position (truncating any "future" moves).
  bool playMove(Move move) {
    final pos = position;
    if (!pos.isLegal(move)) return false;
    final (next, san) = pos.makeSan(move);
    _plies.removeRange(_cursor, _plies.length);
    _plies.add(GamePly(uci: move.uci, san: san, fenAfter: next.fen));
    _cursor = _plies.length;
    _onPositionChanged();
    return true;
  }

  void goTo(int cursor) {
    final c = cursor.clamp(0, _plies.length);
    if (c == _cursor) return;
    _cursor = c;
    _onPositionChanged();
  }

  void back() => goTo(_cursor - 1);
  void forward() => goTo(_cursor + 1);
  void toStart() => goTo(0);
  void toEnd() => goTo(_plies.length);

  /// Returns an error message, or `null` on success.
  String? loadFen(String input) {
    final f = input.trim();
    try {
      final pos = Chess.fromSetup(Setup.parseFen(f));
      _rootFen = pos.fen;
    } catch (e) {
      return 'Некорректный FEN: ${e is PositionSetupException ? e.cause.name : e}';
    }
    _plies.clear();
    _cursor = 0;
    _onPositionChanged();
    return null;
  }

  /// Loads the mainline of a PGN; returns an error message or `null`.
  String? loadPgn(String pgn) {
    try {
      final game = PgnGame.parsePgn(pgn);
      Position pos = PgnGame.startingPosition(game.headers);
      final root = pos.fen;
      final plies = <GamePly>[];
      for (final node in game.moves.mainline()) {
        final move = pos.parseSan(node.san);
        if (move == null) {
          if (plies.isEmpty) return 'Не удалось разобрать ход «${node.san}»';
          break;
        }
        final (next, san) = pos.makeSan(move);
        plies.add(GamePly(uci: move.uci, san: san, fenAfter: next.fen));
        pos = next;
      }
      _rootFen = root;
      _plies
        ..clear()
        ..addAll(plies);
      _cursor = _plies.length;
      _onPositionChanged();
      return null;
    } catch (e) {
      return 'Не удалось прочитать PGN: $e';
    }
  }

  String get pgnMoves => SanFormatter.format(_rootFen, [for (final p in _plies) p.san]);

  void _onPositionChanged() {
    _searchToken?.cancel();
    _searchToken = null;
    _phase = SearchPhase.idle;
    _outcome = null;
    _searchError = null;
    _explanations.clear();
    _preview = null;
    _stopAutoplay();
    _progress = null;
    _liveLines = _cacheFor(fen)?.lines ?? const [];
    _engineError = null;
    notifyListeners();
    if (_autoAnalyse) {
      unawaited(analyse());
    } else {
      engine.stop();
    }
  }

  // ---------------------------------------------------------------- engine

  final Map<String, _CachedAnalysis> _cache = {};
  final List<String> _cacheOrder = [];
  bool _analysing = false;
  AnalysisProgress? _progress;
  List<ValidatedLine> _liveLines = const [];
  String? _engineError;
  CancelToken? _analysisToken;

  bool get analysing => _analysing;
  AnalysisProgress? get progress => _progress;
  List<ValidatedLine> get engineLines => _liveLines;
  String? get engineError => _engineError;

  /// Best evaluation for the eval bar (White POV).
  EngineScore? get evaluation => _liveLines.isEmpty ? null : _liveLines.first.score;

  String _key(String fen, EngineConfig c) => '$fen|$c';

  _CachedAnalysis? _cacheFor(String fen) {
    final c = _cache[_key(fen, settings.engineConfig)];
    return c;
  }

  _CachedAnalysis _store(AnalysisResult r) {
    final lines = LineValidator.validateAll(startFen: r.fen, lines: r.lines);
    final entry = _CachedAnalysis(r, lines);
    final k = _key(r.fen, r.config);
    _cache[k] = entry;
    _cacheOrder
      ..remove(k)
      ..add(k);
    while (_cacheOrder.length > 12) {
      _cache.remove(_cacheOrder.removeAt(0));
    }
    return entry;
  }

  void _onProgress(AnalysisProgress p) {
    if (p.fen != fen) return;
    _progress = p;
    _liveLines = LineValidator.validateAll(startFen: p.fen, lines: p.lines);
    notifyListeners();
  }

  /// Runs a MultiPV search on the current position (if not cached).
  Future<void> analyse() => _analyse();

  Future<_CachedAnalysis?> _analyse({CancelToken? token}) async {
    final target = fen;
    final config = settings.engineConfig;
    final cached = _cache[_key(target, config)];
    if (cached != null && !cached.result.cancelled) {
      _liveLines = cached.lines;
      notifyListeners();
      return cached;
    }
    _analysisToken?.cancel();
    final t = token ?? CancelToken();
    _analysisToken = t;
    _analysing = true;
    _engineError = null;
    notifyListeners();
    try {
      final r = await engine.analyse(target, config, onProgress: _onProgress, cancel: t);
      if (r.terminal != null) {
        _engineError = r.terminal == 'checkmate' ? 'Мат — ходов нет' : 'Пат — ходов нет';
        return null;
      }
      if (r.cancelled) return null;
      final entry = _store(r);
      if (fen == target) _liveLines = entry.lines;
      return entry;
    } on EngineException catch (e) {
      _engineError = e.message;
      return null;
    } finally {
      if (identical(_analysisToken, t)) {
        _analysing = false;
        _analysisToken = null;
      }
      notifyListeners();
    }
  }

  void stopAnalysis() {
    _analysisToken?.cancel();
    engine.stop();
  }

  // ---------------------------------------------------------------- search

  SearchPhase _phase = SearchPhase.idle;
  String _query = '';
  MatchOutcome? _outcome;
  String? _searchError;
  CancelToken? _searchToken;
  List<LineProfile> _profiles = const [];
  PositionContext? _context;

  SearchPhase get phase => _phase;
  String get query => _query;
  MatchOutcome? get outcome => _outcome;
  String? get searchError => _searchError;
  List<LineProfile> get profiles => _profiles;
  bool get searching =>
      _phase == SearchPhase.analysing || _phase == SearchPhase.extracting || _phase == SearchPhase.ranking;

  LineProfile? profileFor(int lineId) => _profiles.where((p) => p.lineId == lineId).firstOrNull;

  Future<void> search(String query) async {
    final q = query.trim();
    if (q.isEmpty) return;
    _searchToken?.cancel();
    final token = CancelToken();
    _searchToken = token;
    final target = fen;
    _query = q;
    _outcome = null;
    _searchError = null;
    _explanations.clear();
    _phase = SearchPhase.analysing;
    notifyListeners();

    bool stale() => token.isCancelled || fen != target;

    try {
      final entry = await _analyse(token: token);
      if (stale()) return;
      if (entry == null) {
        _fail(_engineError ?? 'Анализ остановлен');
        return;
      }
      if (entry.lines.isEmpty) {
        _fail('Движок не вернул ни одного варианта');
        return;
      }

      _phase = SearchPhase.extracting;
      notifyListeners();
      entry.profiles ??= await _extractInBackground(_runner, entry.lines);
      entry.context ??= extractor.context(target);
      if (stale()) return;
      _profiles = entry.profiles!;
      _context = entry.context;

      _phase = SearchPhase.ranking;
      notifyListeners();
      final matcher = ScenarioMatcherService(
        options: MatcherOptions(
          maxResults: settings.maxResults,
          localCandidateLimit: settings.localCandidates,
        ),
      );
      final out = await matcher.match(
        query: q,
        context: entry.context!,
        profiles: entry.profiles!,
        provider: llm.current,
        cancel: token,
      );
      if (stale()) return;
      _outcome = out;
      _phase = SearchPhase.done;
    } on LlmException catch (e) {
      if (e.kind != LlmErrorKind.cancelled && !stale()) _fail(e.message);
    } catch (e) {
      if (!stale()) _fail('Ошибка: $e');
    } finally {
      if (identical(_searchToken, token)) _searchToken = null;
      notifyListeners();
    }
  }

  // Static so the closure sent to the isolate captures only `lines`.
  static Future<List<LineProfile>> _extractInBackground(BackgroundRunner run, List<ValidatedLine> lines) =>
      run(() => const PositionFeatureExtractor().extractAll(lines));

  void _fail(String message) {
    _searchError = message;
    _phase = SearchPhase.error;
  }

  void cancelSearch() {
    _searchToken?.cancel();
    _searchToken = null;
    if (searching) _phase = _outcome == null ? SearchPhase.idle : SearchPhase.done;
    notifyListeners();
  }

  // ---------------------------------------------------------- explanations

  final Map<int, ExplanationState> _explanations = {};
  ExplanationState explanationOf(int lineId) => _explanations[lineId] ?? const ExplanationState();

  Future<void> explain(int lineId) async {
    final p = profileFor(lineId);
    final ctx = _context;
    if (p == null || ctx == null || explanationOf(lineId).loading) return;
    _explanations[lineId] = const ExplanationState(loading: true);
    notifyListeners();
    try {
      final r = await const ScenarioMatcherService().explain(
        query: _query,
        context: ctx,
        line: p,
        knownSan: {for (final x in _profiles) ...x.sanList},
        provider: llm.current,
      );
      _explanations[lineId] = ExplanationState(text: r.text, fromLlm: r.fromLlm, unverified: r.unverified);
    } catch (e) {
      _explanations[lineId] = ExplanationState(text: 'Не удалось получить объяснение: $e');
    }
    notifyListeners();
  }

  // --------------------------------------------------------------- preview

  ({int lineId, ValidatedLine line})? _preview;
  int _previewPly = 0;
  Timer? _autoplay;

  ValidatedLine? get previewLine => _preview?.line;
  int? get previewLineId => _preview?.lineId;
  int get previewPly => _previewPly;
  bool get autoplaying => _autoplay != null;

  ValidatedLine? _findLine(int lineId) {
    final cached = _cacheFor(fen)?.lines ?? _liveLines;
    return cached.where((l) => l.lineId == lineId).firstOrNull ??
        _liveLines.where((l) => l.lineId == lineId).firstOrNull;
  }

  void openPreview(int lineId, {int ply = 0}) {
    final line = _findLine(lineId);
    if (line == null) return;
    _preview = (lineId: lineId, line: line);
    _previewPly = ply.clamp(0, line.san.length);
    notifyListeners();
  }

  void previewStep(int delta) {
    final line = _preview?.line;
    if (line == null) return;
    _previewPly = (_previewPly + delta).clamp(0, line.san.length);
    notifyListeners();
  }

  void previewGoTo(int ply) {
    final line = _preview?.line;
    if (line == null) return;
    _previewPly = ply.clamp(0, line.san.length);
    notifyListeners();
  }

  void toggleAutoplay() {
    if (_autoplay != null) {
      _stopAutoplay();
      notifyListeners();
      return;
    }
    final line = _preview?.line;
    if (line == null) return;
    if (_previewPly >= line.san.length) _previewPly = 0;
    _autoplay = Timer.periodic(const Duration(milliseconds: 900), (_) {
      final l = _preview?.line;
      if (l == null || _previewPly >= l.san.length) {
        _stopAutoplay();
      } else {
        _previewPly++;
      }
      notifyListeners();
    });
    notifyListeners();
  }

  void _stopAutoplay() {
    _autoplay?.cancel();
    _autoplay = null;
  }

  void closePreview() {
    _preview = null;
    _stopAutoplay();
    notifyListeners();
  }

  /// Adds the previewed moves (up to the shown ply, at least one) to the game.
  void applyPreview() {
    final line = _preview?.line;
    if (line == null) return;
    final upTo = _previewPly == 0 ? line.uci.length : _previewPly;
    _plies.removeRange(_cursor, _plies.length);
    for (var i = 0; i < upTo; i++) {
      _plies.add(GamePly(uci: line.uci[i], san: line.san[i], fenAfter: line.fens[i]));
    }
    _cursor = _plies.length;
    _onPositionChanged();
  }

  /// FEN shown on the board (preview position or the game position).
  String get boardFen {
    final line = _preview?.line;
    if (line == null || _previewPly == 0) return fen;
    return line.fens[_previewPly - 1];
  }

  /// Last move shown on the board.
  String? get boardLastMove {
    final line = _preview?.line;
    if (line == null) return lastMoveUci;
    return _previewPly == 0 ? lastMoveUci : line.uci[_previewPly - 1];
  }

  /// Next move of the preview (drawn as an arrow).
  String? get previewNextMove {
    final line = _preview?.line;
    if (line == null || _previewPly >= line.uci.length) return null;
    return line.uci[_previewPly];
  }

  @override
  void dispose() {
    _searchToken?.cancel();
    _analysisToken?.cancel();
    _stopAutoplay();
    super.dispose();
  }
}
