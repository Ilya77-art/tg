import 'dart:async';
import 'dart:isolate';
import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';
import 'package:flutter/foundation.dart';

import '../core/chess/game_tree.dart';
import '../core/chess/line_validator.dart';
import '../core/chess/openings.dart';
import '../core/engine/engine_models.dart';
import '../core/engine/stockfish_service.dart';
import '../core/features/position_feature_extractor.dart';
import '../core/features/position_features.dart';
import '../core/llm/llm_provider.dart';
import '../core/masters/lichess_masters.dart';
import '../core/matching/game_search.dart';
import '../core/matching/match_models.dart';
import '../core/matching/query_intents.dart';
import '../core/matching/result_filters.dart';
import '../core/matching/scenario_matcher_service.dart';
import '../core/settings/app_settings.dart';
import 'llm_registry.dart';

/// Runs CPU-heavy work off the UI isolate (default: [Isolate.run]).
typedef BackgroundRunner = Future<R> Function<R>(R Function() task);

Future<R> isolateRunner<R>(R Function() task) => Isolate.run(task);
Future<R> inlineRunner<R>(R Function() task) async => task();

/// Where a query is looked for.
enum SearchScope {
  /// Stockfish lines of the current position.
  engine,

  /// Every position of the main line of the game.
  game,

  /// Master games that reached the current position (lichess database).
  masters,
}

enum SearchPhase { idle, analysing, extracting, ranking, fetching, scanning, done, error }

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
  List<ValidatedLine> lines;
  List<LineProfile>? profiles;
  PositionContext? context;
}

/// Application state of the analysis screen.
///
/// Owns the game tree, drives Stockfish, runs the deterministic feature
/// extraction in a background isolate and the semantic matcher (on engine
/// lines, on the whole game or on master games), and keeps the line preview
/// shown on the board.
class AnalysisController extends ChangeNotifier {
  AnalysisController({
    required this.engine,
    required this.settings,
    required this.llm,
    this.extractor = const PositionFeatureExtractor(),
    BackgroundRunner? runner,
    OpeningBook? openings,
    this.masters,
  })  : _runner = runner ?? isolateRunner,
        _openings = openings ?? OpeningBook.empty;

  final StockfishService engine;
  final AppSettings settings;
  final LlmRegistry llm;
  final PositionFeatureExtractor extractor;
  final BackgroundRunner _runner;
  OpeningBook _openings;

  /// Opening names by position (loaded from an asset after start-up).
  OpeningBook get openings => _openings;
  set openings(OpeningBook b) {
    _openings = b;
    notifyListeners();
  }
  final LichessMastersClient? masters;

  /// Starts engine analysis of the initial position if the engine is on.
  void start() {
    if (engineOn) unawaited(analyse());
  }

  // ------------------------------------------------------------------ game

  GameTree _tree = GameTree();
  late MoveNode _node = _tree.root;
  bool _flipped = false;

  GameTree get tree => _tree;
  MoveNode get current => _node;
  String get rootFen => _tree.rootFen;
  String get fen => _node.fen;
  Position get position => Chess.fromSetup(Setup.parseFen(fen));
  bool get flipped => _flipped;
  bool get canBack => !_node.isRoot;
  bool get canForward => _node.children.isNotEmpty;
  String? get lastMoveUci => _node.isRoot ? null : _node.uci;
  bool get hasMoves => _tree.root.children.isNotEmpty;

  /// Opening of the current position (deepest named position on the path).
  OpeningName? get opening => openings.at(_node);

  bool get engineOn => settings.engineEnabled;

  void setEngineOn(bool v) {
    unawaited(settings.setEngineEnabled(v));
    if (v) {
      unawaited(analyse());
    } else {
      stopAnalysis();
      _liveLines = const [];
    }
    notifyListeners();
  }

  void flip() {
    _flipped = !_flipped;
    notifyListeners();
  }

  /// Plays [move] from the current position; an existing continuation is
  /// followed, a new one becomes a variation.
  bool playMove(Move move) {
    final next = _tree.addMove(_node, move);
    if (next == null) return false;
    _node = next;
    _onPositionChanged();
    return true;
  }

  void goTo(MoveNode node) {
    if (identical(node, _node)) return;
    _node = node;
    _onPositionChanged();
  }

  void back() {
    final p = _node.parent;
    if (p != null) goTo(p);
  }

  void forward() {
    final n = _node.next;
    if (n != null) goTo(n);
  }

  void toStart() => goTo(_tree.root);
  void toEnd() => goTo(_tree.endOfLine(_node));

  // ------------------------------------------------------------ tree edit

  void setNag(MoveNode n, int? nag) {
    _tree.setNag(n, nag);
    notifyListeners();
  }

  void setComment(MoveNode n, String? text) {
    final t = text?.trim();
    n.comment = (t == null || t.isEmpty) ? null : t;
    notifyListeners();
  }

  void promote(MoveNode n) {
    _tree.promote(n);
    notifyListeners();
  }

  /// Deletes [n] with everything after it; moves up if the current
  /// position was inside the removed branch.
  void deleteFrom(MoveNode n) {
    if (n.isRoot) return;
    var inside = false;
    for (MoveNode? x = _node; x != null; x = x.parent) {
      if (identical(x, n)) inside = true;
    }
    final parent = _tree.delete(n);
    if (inside) {
      _node = parent;
      _onPositionChanged();
    } else {
      notifyListeners();
    }
  }

  /// Returns an error message, or `null` on success.
  String? loadFen(String input) {
    final f = input.trim();
    try {
      final pos = Chess.fromSetup(Setup.parseFen(f));
      _setTree(GameTree(pos.fen));
    } catch (e) {
      return 'Некорректный FEN: ${e is PositionSetupException ? e.cause.name : e}';
    }
    return null;
  }

  /// Loads a PGN with its variations and comments; returns an error
  /// message or `null`.
  String? loadPgn(String pgn) {
    try {
      final t = GameTree.fromPgn(pgn);
      _setTree(t, atEnd: true);
      return null;
    } on FormatException catch (e) {
      return e.message;
    } catch (e) {
      return 'Не удалось прочитать PGN: $e';
    }
  }

  void _setTree(GameTree t, {bool atEnd = false}) {
    _scanToken?.cancel();
    _tree = t;
    _node = atEnd ? t.endOfLine(t.root) : t.root;
    _moments = null;
    _gameQuery = null;
    _onPositionChanged();
  }

  /// The whole game with variations and comments.
  String get pgn => _tree.toPgn();

  /// Main line moves, `1. e4 e5 2. Nf3`.
  String get mainlineMoves => SanFormatter.format(rootFen, [for (final n in _tree.mainline()) n.san]);

  void _onPositionChanged() {
    _searchToken?.cancel();
    _searchToken = null;
    if (_scope != SearchScope.game || _moments == null) {
      if (!scanning) _phase = SearchPhase.idle;
      _searchError = null;
    }
    _outcome = null;
    _resultLines.clear();
    _fragments.clear();
    _mastersInfo = null;
    _explanations.clear();
    _preview = null;
    _stopAutoplay();
    _progress = null;
    _liveLines = _cacheFor(fen)?.lines ?? const [];
    _engineError = null;
    notifyListeners();
    if (engineOn && !scanning) {
      unawaited(analyse());
    } else if (!scanning) {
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

  _CachedAnalysis? _cacheFor(String fen) => _cache[_key(fen, settings.engineConfig)];

  _CachedAnalysis _store(AnalysisResult r) {
    final lines = LineValidator.validateAll(startFen: r.fen, lines: r.lines);
    final entry = _CachedAnalysis(r, lines);
    final k = _key(r.fen, r.config);
    _cache[k] = entry;
    _cacheOrder
      ..remove(k)
      ..add(k);
    while (_cacheOrder.length > 24) {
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
        _engineError = r.terminal == 'checkmate' ? 'Мат' : 'Пат';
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

  /// Re-runs the analysis with the current engine settings (after they
  /// were changed).
  void restartAnalysis() {
    if (!engineOn || searching) return;
    stopAnalysis();
    _liveLines = _cacheFor(fen)?.lines ?? const [];
    _progress = null;
    unawaited(analyse());
  }

  /// A cheap config for scanning many positions.
  EngineConfig _quickConfig({required int multiPv}) {
    final c = settings.engineConfig;
    return EngineConfig(
      threads: c.threads,
      hashMb: c.hashMb,
      multiPv: multiPv.clamp(1, 6),
      depth: math.min(c.depth ?? 12, 12),
    );
  }

  // ---------------------------------------------------------------- search

  SearchScope _scope = SearchScope.engine;
  SearchPhase _phase = SearchPhase.idle;
  String _query = '';
  MatchOutcome? _outcome;
  String? _searchError;
  CancelToken? _searchToken;
  List<LineProfile> _profiles = const [];
  PositionContext? _context;
  EngineScore? _bestScore;
  final Map<int, ValidatedLine> _resultLines = {};
  final Map<int, MasterFragment> _fragments = {};
  MastersPosition? _mastersInfo;
  ResultFilters _filters = ResultFilters.none;

  // whole-game search
  List<GameMoment>? _moments;
  String? _gameQuery;
  CancelToken? _scanToken;
  (int, int)? _scan;

  SearchScope get scope => _scope;
  SearchPhase get phase => _phase;
  String get query => _scope == SearchScope.game ? (_gameQuery ?? _query) : _query;
  MatchOutcome? get outcome => _outcome;
  String? get searchError => _searchError;
  List<LineProfile> get profiles => _profiles;
  MastersPosition? get mastersInfo => _mastersInfo;
  ResultFilters get filters => _filters;
  List<GameMoment>? get moments => _moments;

  /// `(done, total)` positions of a running whole-game search.
  (int, int)? get scanProgress => _scan;

  bool get scanning => _phase == SearchPhase.scanning;
  bool get searching =>
      _phase == SearchPhase.analysing ||
      _phase == SearchPhase.extracting ||
      _phase == SearchPhase.ranking ||
      _phase == SearchPhase.fetching ||
      _phase == SearchPhase.scanning;

  /// Whether the results area should be shown instead of the engine lines.
  bool get showsResults => searching || _searchError != null || _outcome != null || _moments != null;

  LineProfile? profileFor(int lineId) => _profiles.where((p) => p.lineId == lineId).firstOrNull;
  MasterFragment? fragmentFor(int lineId) => _fragments[lineId];
  ValidatedLine? lineFor(int lineId) => _findLine(lineId);

  /// Matches that pass the active [filters].
  List<ScenarioMatch> get visibleMatches {
    final o = _outcome;
    if (o == null) return const [];
    if (!_filters.any) return o.matches;
    return [
      for (final m in o.matches)
        if (profileFor(m.lineId) case final p? when _filters.passes(p)) m,
    ];
  }

  List<GameMoment> get visibleMoments {
    final m = _moments ?? const <GameMoment>[];
    return _filters.any ? [for (final x in m) if (_filters.passes(x.profile)) x] : m;
  }

  void setScope(SearchScope s) {
    if (_scope == s) return;
    _scope = s;
    notifyListeners();
  }

  void setFilters(ResultFilters f) {
    _filters = f;
    notifyListeners();
  }

  /// Hides the results and goes back to the engine lines.
  void closeResults() {
    _searchToken?.cancel();
    _searchToken = null;
    _scanToken?.cancel();
    _scanToken = null;
    _outcome = null;
    _moments = null;
    _gameQuery = null;
    _searchError = null;
    _scan = null;
    _phase = SearchPhase.idle;
    _preview = null;
    _stopAutoplay();
    notifyListeners();
    if (engineOn) unawaited(analyse());
  }

  Future<void> search(String query, {SearchScope? scope}) async {
    final q = query.trim();
    if (q.isEmpty) return;
    if (scope != null) _scope = scope;
    switch (_scope) {
      case SearchScope.engine:
        return _searchEngine(q);
      case SearchScope.masters:
        return _searchMasters(q);
      case SearchScope.game:
        return _searchGame(q);
    }
  }

  CancelToken _beginPositionSearch(String q) {
    _searchToken?.cancel();
    _scanToken?.cancel();
    _scanToken = null;
    final token = CancelToken();
    _searchToken = token;
    _query = q;
    _outcome = null;
    _moments = null;
    _gameQuery = null;
    _searchError = null;
    _explanations.clear();
    _resultLines.clear();
    _fragments.clear();
    _mastersInfo = null;
    _preview = null;
    return token;
  }

  ScenarioMatcherService get _matcher => ScenarioMatcherService(
        options: MatcherOptions(
          maxResults: settings.maxResults,
          localCandidateLimit: settings.localCandidates,
        ),
      );

  Future<void> _searchEngine(String q) async {
    final token = _beginPositionSearch(q);
    final target = fen;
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
      _bestScore = entry.lines.first.score;
      for (final l in entry.lines) {
        _resultLines[l.lineId] = l;
      }

      _phase = SearchPhase.ranking;
      notifyListeners();
      final out = await _matcher.match(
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

  Future<void> _searchMasters(String q) async {
    final client = masters;
    final token = _beginPositionSearch(q);
    final target = fen;
    if (client == null) {
      _fail('База мастеров недоступна');
      notifyListeners();
      return;
    }
    _phase = SearchPhase.fetching;
    notifyListeners();
    bool stale() => token.isCancelled || fen != target;

    try {
      final info = await client.position(target);
      if (stale()) return;
      _mastersInfo = info;
      final frags = <MasterFragment>[];
      for (final ref in info.topGames.take(12)) {
        if (stale()) return;
        final String pgn;
        try {
          pgn = await client.gamePgn(ref.id);
        } on MastersException catch (e) {
          if (e.kind == MastersErrorKind.notFound) continue;
          rethrow;
        }
        final f = MasterFragment.fromPgn(pgn, target, lineId: frags.length + 1);
        if (f != null) frags.add(f);
      }
      if (stale()) return;
      if (frags.isEmpty) {
        _outcome = MatchOutcome(
          query: q,
          matches: const [],
          intents: QueryIntentParser.parse(q),
          providerName: 'lichess masters',
          usedFallback: true,
          elapsed: Duration.zero,
        );
        _phase = SearchPhase.done;
        return;
      }

      // Evaluate where each fragment ends.
      _phase = SearchPhase.analysing;
      notifyListeners();
      engine.stop();
      final quick = _quickConfig(multiPv: 1);
      final lines = <ValidatedLine>[];
      for (final f in frags) {
        if (stale()) return;
        final r = await engine.analyse(f.line.endFen, quick, cancel: token);
        final endWhite = Setup.parseFen(f.line.endFen).turn == Side.white;
        final EngineScore score = switch (r.terminal) {
          'checkmate' => EngineScore.cp(endWhite ? -9999 : 9999),
          'stalemate' => const EngineScore.cp(0),
          _ => r.lines.isEmpty ? const EngineScore.cp(0) : r.lines.first.score,
        };
        lines.add(f.line.copyWith(score: score, depth: r.depth));
        _fragments[f.line.lineId] = f;
      }
      if (stale()) return;

      _phase = SearchPhase.extracting;
      notifyListeners();
      final moverWhite = Setup.parseFen(target).turn == Side.white;
      final best = lines.reduce((a, b) {
        int pov(ValidatedLine l) => moverWhite ? scoreToCp(l.score) : -scoreToCp(l.score);
        return pov(a) >= pov(b) ? a : b;
      }).score;
      final profiles = await _extractWithBest(_runner, lines, best);
      if (stale()) return;
      _profiles = [
        for (final p in profiles) p.copyWith(origin: _fragments[p.lineId]?.label),
      ];
      _context = extractor.context(target);
      _bestScore = best;
      for (final l in lines) {
        _resultLines[l.lineId] = l;
      }

      _phase = SearchPhase.ranking;
      notifyListeners();
      final out = await _matcher.match(
        query: q,
        context: _context!,
        profiles: _profiles,
        provider: llm.current,
        cancel: token,
      );
      if (stale()) return;
      _outcome = out;
      _phase = SearchPhase.done;
    } on MastersException catch (e) {
      if (!stale()) _fail(e.message);
    } on LlmException catch (e) {
      if (e.kind != LlmErrorKind.cancelled && !stale()) _fail(e.message);
    } catch (e) {
      if (!stale()) _fail('Ошибка: $e');
    } finally {
      if (identical(_searchToken, token)) _searchToken = null;
      notifyListeners();
      if (!stale() && engineOn) unawaited(analyse());
    }
  }

  Future<void> _searchGame(String q) async {
    _searchToken?.cancel();
    _searchToken = null;
    _scanToken?.cancel();
    final token = CancelToken();
    _scanToken = token;
    _query = q;
    _gameQuery = q;
    _outcome = null;
    _moments = null;
    _searchError = null;
    _preview = null;
    final intents = QueryIntentParser.parse(q);
    if (intents.isEmpty) {
      _fail('Опишите идею, например «жертва за атаку на короля» или «вилка»');
      notifyListeners();
      return;
    }
    final side = GameSearchService.sideFromQuery(q) ?? (_flipped ? Side.black : Side.white);
    _phase = SearchPhase.scanning;
    _scan = (0, 1);
    notifyListeners();
    engine.stop();
    final quick = _quickConfig(multiPv: math.min(3, settings.engineConfig.multiPv));
    try {
      final found = await const GameSearchService().run(
        tree: _tree,
        intents: intents,
        side: side,
        analyse: (f) async {
          final r = await engine.analyse(f, quick, cancel: token);
          return r.terminal != null ? null : r;
        },
        onProgress: (done, total) {
          if (token.isCancelled) return;
          _scan = (done, total);
          notifyListeners();
        },
        cancel: token,
      );
      if (token.isCancelled) return;
      _moments = found;
      _phase = SearchPhase.done;
    } on EngineException catch (e) {
      if (!token.isCancelled) _fail(e.message);
    } catch (e) {
      if (!token.isCancelled) _fail('Ошибка: $e');
    } finally {
      if (identical(_scanToken, token)) {
        _scanToken = null;
        _scan = null;
      }
      notifyListeners();
      if (!token.isCancelled && engineOn) unawaited(analyse());
    }
  }

  // Static so the closure sent to the isolate captures only its arguments.
  static Future<List<LineProfile>> _extractInBackground(BackgroundRunner run, List<ValidatedLine> lines) =>
      run(() => const PositionFeatureExtractor().extractAll(lines));

  static Future<List<LineProfile>> _extractWithBest(BackgroundRunner run, List<ValidatedLine> lines, EngineScore best) =>
      run(() => [
            for (var i = 0; i < lines.length; i++)
              const PositionFeatureExtractor().extract(lines[i], bestScore: best, rank: i + 1),
          ]);

  void _fail(String message) {
    _searchError = message;
    _phase = SearchPhase.error;
  }

  void cancelSearch() {
    _searchToken?.cancel();
    _searchToken = null;
    _scanToken?.cancel();
    _scanToken = null;
    _scan = null;
    if (searching) {
      _phase = (_outcome == null && _moments == null) ? SearchPhase.idle : SearchPhase.done;
    }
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
        provider: llm.current,
      );
      _explanations[lineId] = ExplanationState(text: r.text, fromLlm: r.fromLlm, unverified: r.unverified);
    } catch (e) {
      _explanations[lineId] = ExplanationState(text: 'Не удалось получить объяснение: $e');
    }
    notifyListeners();
  }

  // --------------------------------------------------------- extend a line

  final Set<int> _extending = {};
  bool isExtending(int lineId) => _extending.contains(lineId);

  /// Lets Stockfish continue a line from its last position and appends
  /// the result (the profile and the preview follow).
  Future<void> extendLine(int lineId, {int maxPlies = 12}) async {
    final line = _findLine(lineId);
    if (line == null || _extending.contains(lineId)) return;
    final startFen = fen;
    _extending.add(lineId);
    notifyListeners();
    try {
      _analysisToken?.cancel();
      final r = await engine.analyse(line.endFen, settings.engineConfig.copyWith(multiPv: 1));
      if (fen != startFen || r.lines.isEmpty) return;
      final tail = LineValidator.validate(startFen: line.endFen, line: r.lines.first, maxPlies: maxPlies);
      if (tail.isEmpty) return;
      final ext = line.extendedBy(tail);
      _replaceLine(ext);
      final old = profileFor(lineId);
      if (old != null) {
        final p = extractor
            .extract(ext, bestScore: _bestScore ?? ext.score, rank: old.rank)
            .copyWith(origin: old.origin);
        _profiles = [for (final x in _profiles) x.lineId == lineId ? p : x];
        final entry = _cacheFor(startFen);
        if (entry?.profiles != null && entry!.lines.any((l) => l.lineId == lineId && identical(l, ext))) {
          entry.profiles = [for (final x in entry.profiles!) x.lineId == lineId ? p : x];
        }
      }
    } on EngineException catch (e) {
      _engineError = e.message;
    } finally {
      _extending.remove(lineId);
      notifyListeners();
      if (fen == startFen && engineOn && !searching) unawaited(analyse());
    }
  }

  void _replaceLine(ValidatedLine ext) {
    final id = ext.lineId;
    if (_resultLines.containsKey(id)) _resultLines[id] = ext;
    final entry = _cacheFor(fen);
    if (entry != null && _fragments.isEmpty) {
      entry.lines = [for (final l in entry.lines) l.lineId == id ? ext : l];
    }
    if (_fragments.isEmpty) {
      _liveLines = [for (final l in _liveLines) l.lineId == id ? ext : l];
    }
    final pv = _preview;
    if (pv != null && pv.lineId == id) _preview = (lineId: id, line: ext);
  }

  // --------------------------------------------------------------- preview

  ({int? lineId, ValidatedLine line})? _preview;
  int _previewPly = 0;
  Timer? _autoplay;

  ValidatedLine? get previewLine => _preview?.line;
  int? get previewLineId => _preview?.lineId;
  int get previewPly => _previewPly;
  bool get autoplaying => _autoplay != null;

  ValidatedLine? _findLine(int lineId) {
    final fromResults = _resultLines[lineId];
    if (fromResults != null) return fromResults;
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

  /// Jumps to the position of a whole-game search result and previews the
  /// line found there.
  void openMoment(GameMoment m) {
    goTo(m.position);
    _preview = (lineId: null, line: m.line);
    _previewPly = 0;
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

  /// Adds the previewed moves (up to the shown ply, at least one) to the
  /// game as a variation; an identical continuation is reused.
  void applyPreview() {
    final line = _preview?.line;
    if (line == null || line.startFen != fen) return;
    final upTo = _previewPly == 0 ? line.uci.length : _previewPly;
    _node = _tree.addLine(_node, line.uci.take(upTo));
    _onPositionChanged();
  }

  /// Adds the rest of a master game (from the current position) as a
  /// variation, labelled with the game, and goes to its first move.
  void applyMasterGame(int lineId) {
    final f = _fragments[lineId];
    if (f == null || f.line.startFen != fen) return;
    final end = _tree.addLine(_node, f.restUci);
    if (identical(end, _node)) return;
    var first = end;
    while (!identical(first.parent, _node)) {
      first = first.parent!;
    }
    first.comment ??= f.label;
    _node = first;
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
    _scanToken?.cancel();
    _analysisToken?.cancel();
    _stopAutoplay();
    masters?.close();
    super.dispose();
  }
}
