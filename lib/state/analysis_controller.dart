import 'dart:async';
import 'dart:convert';
import 'dart:isolate';
import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';
import 'package:flutter/foundation.dart';

import '../core/agent/chess_agent.dart';
import '../core/agent/rule_router.dart';
import '../core/chess/desktop_book.dart';
import '../core/chess/game_tree.dart';
import '../core/chess/line_validator.dart';
import '../core/chess/openings.dart';
import '../core/engine/engine_models.dart';
import '../core/engine/stockfish_service.dart';
import '../core/engine/win_rate.dart';
import '../core/features/position_delta.dart';
import '../core/features/pawn_structures.dart';
import '../core/features/position_feature_extractor.dart';
import '../core/features/position_features.dart';
import '../core/lichess/lichess_services.dart';
import '../core/llm/llm_provider.dart';
import '../core/masters/lichess_masters.dart';
import '../core/matching/game_search.dart';
import '../core/matching/match_models.dart';
import '../core/matching/query_intents.dart';
import '../core/matching/result_filters.dart';
import '../core/matching/scenario_matcher_service.dart';
import '../core/search/search_plan.dart';
import '../core/search/targeted_search.dart';
import '../core/novelty/novelty_hunter.dart';
import '../core/plans/plan_comparer.dart';
import '../core/review/game_review.dart';
import '../core/review/training.dart';
import '../core/review/playing_style.dart';
import '../core/plans/strategy_lab.dart';
import '../core/search/why_not.dart';
import '../core/settings/app_settings.dart';
import '../core/settings/kv_store.dart';
import '../core/neural/maia.dart';
import 'llm_registry.dart';
import 'study_log.dart';
import 'maia_manager.dart';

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
  _CachedAnalysis(this.result, this.lines, {this.cloudDepth});
  final AnalysisResult result;
  List<ValidatedLine> lines;
  List<LineProfile>? profiles;
  PositionContext? context;

  /// Set when the lines come from the lichess cloud evaluation.
  final int? cloudDepth;
}

/// A state of the game to go back to (after deleting a branch or loading
/// another game).
class _Undo {
  const _Undo(this.pgn, this.path, this.label);
  final String pgn;
  final List<int> path;
  final String label;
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
    this.lichess,
    this.session,
    this.human,
  }) : _runner = runner ?? isolateRunner,
       _openings = openings ?? OpeningBook.empty {
    human?.addListener(_onHumanSource);
  }

  final StockfishService engine;
  final AppSettings settings;
  final LlmRegistry llm;
  final PositionFeatureExtractor extractor;
  final BackgroundRunner _runner;

  Future<DesktopBook> loadMasterGames() => _runner(DesktopBook.masters);
  OpeningBook _openings;

  /// Opening names by position (loaded from an asset after start-up).
  OpeningBook get openings => _openings;
  set openings(OpeningBook b) {
    _openings = b;
    notifyListeners();
  }

  final LichessMastersClient? masters;

  /// Tablebase and cloud-evaluation lookups (optional).
  final LichessServices? lichess;

  /// Where the game and the last results are kept between launches.
  final KvStore? session;

  /// What people of the chosen rating would play (Maia); optional.
  final HumanMoveSource? human;

  /// Starts engine analysis of the initial position if the engine is on.
  void start() {
    if (engineOn) unawaited(analyse());
    _lookupHuman();
  }

  // ------------------------------------------------------------ human moves

  HumanMoves? _humanNow;
  int _humanSeq = 0;
  (bool, MaiaLevel)? _humanKey;

  /// Moves people of the chosen rating play in the current position.
  HumanMoves? get humanMoves {
    final h = _humanNow;
    final src = human;
    if (h == null || src == null || !src.enabled || h.fen != fen || h.level != src.level) return null;
    return h;
  }

  /// The game from its first position to the current one.
  List<String> get historyFens => [_tree.rootFen, for (final n in _tree.pathTo(_node)) n.fen];

  void _onHumanSource() {
    final src = human!;
    final key = (src.enabled, src.level);
    if (key == _humanKey) return;
    _humanKey = key;
    _humanNow = null;
    notifyListeners();
    _lookupHuman();
  }

  /// Asks the network about the current position once the user stops on it.
  void _lookupHuman() {
    final src = human;
    if (src == null || !src.enabled) return;
    _humanKey ??= (src.enabled, src.level);
    final seq = ++_humanSeq;
    final target = fen;
    final fens = historyFens;
    Timer(const Duration(milliseconds: 120), () async {
      if (seq != _humanSeq || fen != target) return;
      final r = await src.predict(fens);
      if (seq != _humanSeq || fen != target || r == null) return;
      _humanNow = r;
      notifyListeners();
    });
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

  /// `Каспаров – Ананд · Linares 1995` from the PGN tags, if known.
  String? get gameLabel {
    final h = _tree.headers;
    String? clean(String? v) => v == null || v.isEmpty || v == '?' ? null : v;
    final w = clean(h['White']), b = clean(h['Black']);
    if (w == null && b == null) return null;
    final year = clean(h['Date'])?.split('.').first;
    final event = clean(h['Event']) ?? clean(h['Site']);
    final tail = [?event, if (year != null && !year.contains('?')) year].join(' ');
    final res = clean(h['Result']);
    return '${w ?? '?'} – ${b ?? '?'}${tail.isEmpty ? '' : ' · $tail'}${res == null || res == '*' ? '' : ' · $res'}';
  }

  String? _structureFen;
  PawnStructure? _structure;

  /// Classical pawn structure of the current position with typical plans.
  PawnStructure? get pawnStructure {
    if (_structureFen != fen) {
      _structureFen = fen;
      _structure = PawnStructureClassifier.classify(position.board);
    }
    return _structure;
  }

  TablebaseVerdict? _tb;

  /// Exact tablebase verdict for the current position (≤ 7 pieces).
  TablebaseVerdict? get tablebase => _tb?.fen == fen ? _tb : null;

  /// White's win/draw/loss chances from the best engine line; when the
  /// line has none (the lichess cloud, an old cache entry) they are worked
  /// out from its evaluation with Stockfish's own model.
  Wdl? get wdl {
    if (_liveLines.isEmpty) return null;
    final best = _liveLines.first;
    return best.wdl ?? WinRateModel.ofFen(best.score, best.startFen);
  }

  /// The chances to show next to the board. With the engine on they never
  /// disappear: while a new position waits for its first lines, the last
  /// known ones stay (dimmed, see [chancesHeld]).
  Wdl? get shownWdl {
    final line = _preview?.line;
    if (line != null) return line.wdl ?? WinRateModel.ofFen(line.score, line.startFen);
    if (gameOver case final over?) return over.wdl;
    if (!engineOn) return null;
    final now = wdl;
    if (now != null) {
      _heldWdl = now;
      _heldScore = evaluation;
    }
    return now ?? _heldWdl;
  }

  /// The evaluation for the bar, held the same way as [shownWdl].
  EngineScore? get shownEvaluation {
    final line = _preview?.line;
    if (line != null) return line.score;
    if (gameOver case final over?) return over.score;
    if (!engineOn) return null;
    final now = evaluation;
    if (now != null) _heldScore = now;
    return now ?? _heldScore;
  }

  /// The chances shown belong to the previous position (the new one has no
  /// lines yet).
  bool get chancesHeld => engineOn && _preview == null && _liveLines.isEmpty && _heldWdl != null && gameOver == null;

  Wdl? _heldWdl;
  EngineScore? _heldScore;

  /// The result when the game is over on the board — mate, stalemate or too
  /// little material for either side to mate — straight from the rules, with
  /// or without the engine. The engine has nothing to search there, and the
  /// chances of the position before must not stay on screen.
  ({Wdl wdl, EngineScore score, String text})? get gameOver {
    final f = fen;
    if (_gameOverFen != f) {
      _gameOverFen = f;
      _gameOver = gameOverOf(f);
    }
    return _gameOver;
  }

  String? _gameOverFen;
  ({Wdl wdl, EngineScore score, String text})? _gameOver;

  static ({Wdl wdl, EngineScore score, String text})? gameOverOf(String fen) {
    final Position p;
    try {
      p = Chess.fromSetup(Setup.parseFen(fen));
    } catch (_) {
      return null;
    }
    if (p.isCheckmate) {
      final whiteWon = p.turn == Side.black;
      return (
        wdl: whiteWon ? const Wdl(1000, 0, 0) : const Wdl(0, 0, 1000),
        // The bar full for the winner.
        score: EngineScore.mate(whiteWon ? 1 : -1),
        text: whiteWon ? 'Мат · белые выиграли' : 'Мат · чёрные выиграли',
      );
    }
    if (p.isStalemate) return (wdl: const Wdl(0, 1000, 0), score: const EngineScore.cp(0), text: 'Пат · ничья');
    if (p.isInsufficientMaterial) {
      return (
        wdl: const Wdl(0, 1000, 0),
        score: const EngineScore.cp(0),
        text: 'Ничья · не хватает материала для мата',
      );
    }
    return null;
  }

  /// Depth of the lichess cloud evaluation shown, if the lines come from it.
  int? get cloudDepth => _cacheFor(fen)?.cloudDepth;

  void _lookupTablebase() {
    final svc = lichess;
    final target = fen;
    if (svc == null || !settings.tablebase || LichessServices.pieceCount(target) > LichessServices.maxPieces) return;
    unawaited(
      svc.tablebase(target).then((v) {
        if (v == null || fen != target) return;
        _tb = v;
        notifyListeners();
      }),
    );
  }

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
    _changed();
  }

  /// Plays [move] from the current position; an existing continuation is
  /// followed, a new one becomes a variation.
  bool playMove(Move move) {
    // The evaluation before the move, to tell afterwards whether it was bad.
    final before = _liveLines.isNotEmpty && _liveLines.first.startFen == fen && _liveLines.first.depth >= 10
        ? _liveLines.first.score
        : null;
    final next = _tree.addMove(_node, move);
    if (next == null) return false;
    _node = next;
    _played = before == null ? null : (node: next, before: before);
    _onPositionChanged();
    return true;
  }

  /// The move just played on the board and the evaluation before it.
  ({MoveNode node, EngineScore before})? _played;

  /// When the move just played on the board is clearly worse than the
  /// engine's best (by a pawn or more, at depth 10+): the move and the
  /// loss, to offer «почему?»; with the better move and the depth from
  /// which Stockfish sees it, when the review knows them.
  ({MoveNode node, int lossCp, String? bestSan, int? bestSince})? get whyNotOffer {
    final m = _node.isRoot ? null : review?.moveOf(_node);
    final p = _played;
    if (p != null && identical(p.node, _node) && _liveLines.isNotEmpty) {
      final now = _liveLines.first;
      if (now.startFen == fen && now.depth >= 10) {
        final white = Setup.parseFen(p.node.parent!.fen).turn == Side.white;
        final loss =
            p.before.pov(white: white).sortValue.clamp(-10000, 10000) -
            now.score.pov(white: white).sortValue.clamp(-10000, 10000);
        if (loss >= 100) return (node: p.node, lossCp: loss, bestSan: m?.bestSan, bestSince: m?.bestSince);
      }
    }
    // Any move of the game the review marked as a mistake or a blunder.
    final j = m?.judgement;
    if (m != null && (j == MoveJudgement.mistake || j == MoveJudgement.blunder)) {
      return (node: _node, lossCp: m.lossCp, bestSan: m.bestSan, bestSince: m.bestSince);
    }
    return null;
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
    _changed();
  }

  void setComment(MoveNode n, String? text) {
    final t = text?.trim();
    n.comment = (t == null || t.isEmpty) ? null : t;
    _changed();
  }

  void promote(MoveNode n) {
    _tree.promote(n);
    _changed();
  }

  void _changed() {
    notifyListeners();
    _scheduleSave();
  }

  // ------------------------------------------------------------------ undo

  _Undo? _undo;

  /// What the last undoable action was ("Ветка удалена"), if any.
  String? get undoLabel => _undo?.label;

  static List<int> _pathOf(MoveNode n) {
    final path = <int>[];
    for (MoveNode? x = n; x != null && x.parent != null; x = x.parent) {
      path.insert(0, x.parent!.children.indexOf(x));
    }
    return path;
  }

  static MoveNode _follow(GameTree t, List<int> path) {
    var n = t.root;
    for (final i in path) {
      if (i < 0 || i >= n.children.length) break;
      n = n.children[i];
    }
    return n;
  }

  int _undoSerial = 0;

  /// Grows each time a new undoable action happens (the UI offers «Отменить»).
  int get undoSerial => _undoSerial;

  void _remember(String label) {
    _undo = _Undo(_tree.toPgn(), _pathOf(_node), label);
    _undoSerial++;
  }

  /// Restores the game as it was before the last delete or load.
  void undo() {
    final u = _undo;
    if (u == null) return;
    _undo = null;
    final t = GameTree.fromPgn(u.pgn);
    _scanToken?.cancel();
    _tree = t;
    _node = _follow(t, u.path);
    _moments = null;
    _gameQuery = null;
    _onPositionChanged();
  }

  /// Deletes [n] with everything after it; moves up if the current
  /// position was inside the removed branch.
  void deleteFrom(MoveNode n) {
    if (n.isRoot) return;
    var inside = false;
    for (MoveNode? x = _node; x != null; x = x.parent) {
      if (identical(x, n)) inside = true;
    }
    _remember('Ветка удалена');
    final parent = _tree.delete(n);
    if (inside) {
      _node = parent;
      _onPositionChanged();
    } else {
      _changed();
    }
  }

  /// Returns an error message, or `null` on success.
  String? loadFen(String input) {
    final f = input.trim();
    try {
      final pos = Chess.fromSetup(Setup.parseFen(f));
      if (hasMoves) _remember('Загружена позиция');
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
      if (hasMoves) _remember('Загружена партия');
      _setTree(t, atEnd: true);
      return null;
    } on FormatException catch (e) {
      return e.message;
    } catch (e) {
      return 'Не удалось прочитать PGN: $e';
    }
  }

  /// Whether [input] is a FEN rather than a PGN: its first word is a board
  /// with eight ranks.
  static bool looksLikeFen(String input) {
    final first = input.trim().split(RegExp(r'\s+')).first;
    return RegExp(r'^[1-8pnbrqkPNBRQK]+(/[1-8pnbrqkPNBRQK]+){7}$').hasMatch(first);
  }

  /// A completely new analysis of a pasted FEN or PGN: nothing of the
  /// previous one stays — results, the query, the review of the previous
  /// game, remembered lines, the chances on screen, Stockfish's hash — and
  /// the engine searches the new position afresh instead of answering from
  /// its memory. The previous game can still be brought back with
  /// «Отменить». Returns an error message, or `null`.
  String? startNewAnalysis(String input) {
    final text = input.trim();
    if (text.isEmpty) return 'Вставьте FEN или PGN';
    final GameTree t;
    try {
      if (looksLikeFen(text)) {
        t = GameTree(Chess.fromSetup(Setup.parseFen(text.split(RegExp(r'[\r\n]')).first.trim())).fen);
      } else {
        t = GameTree.fromPgn(text, strict: true);
      }
    } on PositionSetupException catch (e) {
      return 'Некорректный FEN: ${e.cause.name}';
    } on FormatException catch (e) {
      return e.message;
    } catch (e) {
      return looksLikeFen(text) ? 'Некорректный FEN: $e' : 'Не удалось прочитать PGN: $e';
    }
    if (hasMoves) _remember('Начат новый анализ');

    // Everything that belongs to the previous analysis.
    _analysisToken?.cancel();
    _reviewToken?.cancel();
    _reviewToken = null;
    _cache.clear();
    _cacheOrder.clear();
    _reviewEvals.clear();
    _reviewTried.clear();
    _reviewVersion++;
    _heldWdl = null;
    _heldScore = null;
    _played = null;
    _tb = null;
    _humanNow = null;
    _query = '';
    _scope = SearchScope.engine;
    _filters = ResultFilters.none;
    // A game opens at its end, as with «Загрузить».
    final atEnd = t.root.children.isNotEmpty;
    _freshFens
      ..clear()
      ..add(atEnd ? t.endOfLine(t.root).fen : t.rootFen);
    unawaited(engine.newGame());
    _setTree(t, atEnd: atEnd);
    return null;
  }

  /// Positions the next search must compute anew (see [startNewAnalysis]).
  final Set<String> _freshFens = {};

  void _setTree(GameTree t, {bool atEnd = false}) {
    _scanToken?.cancel();
    _tree = t;
    _node = atEnd ? t.endOfLine(t.root) : t.root;
    _moments = null;
    _gameQuery = null;
    _onPositionChanged();
  }

  /// Switch between in-memory desktop documents without flattening the
  /// variation path, comments, or changes made in other tabs.
  void activateGame(GameTree game, MoveNode cursor) {
    assert(identical(game.pathTo(cursor).firstOrNull?.parent ?? cursor, game.root));
    _scanToken?.cancel();
    _undo = null;
    _played = null;
    _moments = null;
    _gameQuery = null;
    _tree = game;
    _node = cursor;
    _onPositionChanged();
  }

  /// The whole game with variations and comments.
  String get pgn => _tree.toPgn();

  /// Main line moves, `1. e4 e5 2. Nf3`.
  String get mainlineMoves => SanFormatter.format(rootFen, [for (final n in _tree.mainline()) n.san]);

  void _onPositionChanged() {
    _practiceToken?.cancel();
    _searchToken?.cancel();
    _searchToken = null;
    if (_scope != SearchScope.game || _moments == null) {
      if (!scanning) _phase = SearchPhase.idle;
      _searchError = null;
    }
    _outcome = null;
    _whyNot = null;
    _whyNotHuman = null;
    _plans = null;
    _novelty = null;
    _resetAgent();
    _resultLines.clear();
    _fragments.clear();
    _mastersInfo = null;
    _explanations.clear();
    _preview = null;
    _stopAutoplay();
    _progress = null;
    _liveLines = _cacheFor(fen)?.lines ?? _reviewLinesFor(fen) ?? const [];
    _engineError = null;
    notifyListeners();
    _scheduleSave();
    _lookupTablebase();
    _lookupHuman();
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

  /// The lines shown were remembered from an earlier search of this
  /// position (the Zobrist cache), not searched now.
  bool get linesFromCache => _cacheFor(fen)?.result.fromCache ?? false;

  /// Best evaluation for the eval bar (White POV).
  EngineScore? get evaluation => _liveLines.isEmpty ? null : _liveLines.first.score;

  String _key(String fen, EngineConfig c) => '$fen|$c';

  _CachedAnalysis? _cacheFor(String fen) => _cache[_key(fen, settings.engineConfig)];

  _CachedAnalysis _store(AnalysisResult r, {int? cloudDepth}) {
    final lines = LineValidator.validateAll(startFen: r.fen, lines: r.lines);
    final entry = _CachedAnalysis(r, lines, cloudDepth: cloudDepth);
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
    // The review's deeper lines stay until the search gets as deep.
    final shown = _liveLines;
    final keep = shown.isNotEmpty && shown.first.startFen == p.fen && shown.first.depth > p.depth && p.lines.isNotEmpty;
    if (!keep) _liveLines = LineValidator.validateAll(startFen: p.fen, lines: p.lines);
    notifyListeners();
  }

  /// Runs a MultiPV search on the current position (if not cached).
  Future<void> analyse() => _analyse();

  /// The analysis under way: a search in the same position with the same
  /// settings waits for it instead of starting Stockfish over.
  ({String key, CancelToken token, Future<_CachedAnalysis?> future, List<void Function(double)> fractions})?
  _inflight;

  Future<_CachedAnalysis?> _analyse({CancelToken? token, void Function(double)? onFraction}) {
    final target = fen;
    final config = settings.engineConfig;
    final key = _key(target, config);
    final fresh = _freshFens.remove(target);
    final cached = fresh ? null : _cache[key];
    if (cached != null && !cached.result.cancelled) {
      _liveLines = cached.lines;
      notifyListeners();
      return Future.value(cached);
    }
    final running = _inflight;
    if (!fresh && running != null && running.key == key && !running.token.isCancelled) {
      if (onFraction != null) running.fractions.add(onFraction);
      return token == null ? running.future : _until(running.future, token);
    }
    _analysisToken?.cancel();
    _reviewToken?.cancel();
    final t = token ?? CancelToken();
    final fractions = [?onFraction];
    final future = _runAnalysis(target, config, t, fresh, fractions);
    _inflight = (key: key, token: t, future: future, fractions: fractions);
    return future;
  }

  /// [future], or null as soon as [token] is cancelled: the caller stops
  /// waiting, the analysis it joined goes on.
  static Future<T?> _until<T>(Future<T?> future, CancelToken token) {
    final done = Completer<T?>();
    token.onCancel(() {
      if (!done.isCompleted) done.complete(null);
    });
    future.then(
      (v) {
        if (!done.isCompleted) done.complete(v);
      },
      onError: (Object e, StackTrace st) {
        if (!done.isCompleted) done.completeError(e, st);
      },
    );
    return done.future;
  }

  Future<_CachedAnalysis?> _runAnalysis(
    String target,
    EngineConfig config,
    CancelToken t,
    bool fresh,
    List<void Function(double)> fractions,
  ) async {
    _analysisToken = t;
    _analysing = true;
    _engineError = null;
    notifyListeners();
    // The lichess cloud is asked in parallel; a deep enough answer stops
    // the local search (saves the battery) and is used instead.
    CloudEval? cloud;
    final svc = lichess;
    if (svc != null && settings.cloudEval) {
      unawaited(
        svc.cloudEval(target, multiPv: config.multiPv).then((c) {
          if (c == null || t.isCancelled || !_deepEnough(c, config)) return;
          cloud = c;
          t.cancel();
        }),
      );
    }
    try {
      final r = await engine.analyse(
        target,
        config,
        onProgress: (p) {
          _onProgress(p);
          final d = p.targetDepth;
          if (d != null && d > 0) {
            for (final f in List.of(fractions)) {
              f(p.depth / d);
            }
          }
        },
        cancel: t,
        fresh: fresh,
      );
      final c = cloud;
      if (c != null) {
        final entry = _store(
          AnalysisResult(fen: target, lines: c.lines, config: config, bestMove: c.lines.first.pvUci.first),
          cloudDepth: c.depth,
        );
        if (fen == target) _liveLines = entry.lines;
        _recordReview(entry.result);
        for (final f in List.of(fractions)) {
          f(1);
        }
        return entry;
      }
      if (r.terminal != null) {
        _engineError = r.terminal == 'checkmate' ? 'Мат' : 'Пат';
        return null;
      }
      if (r.cancelled) return null;
      final entry = _store(r);
      if (fen == target) _liveLines = entry.lines;
      _recordReview(r);
      return entry;
    } on EngineException catch (e) {
      _engineError = e.message;
      return null;
    } finally {
      if (identical(_analysisToken, t)) {
        _analysing = false;
        _analysisToken = null;
      }
      if (identical(_inflight?.token, t)) _inflight = null;
      notifyListeners();
    }
  }

  /// A cloud evaluation replaces the local search if it is at least as
  /// deep as the settings ask for and has enough lines.
  static bool _deepEnough(CloudEval c, EngineConfig config) {
    final want = config.depth ?? 22;
    return c.depth >= want && c.lines.length >= math.min(config.multiPv, 3);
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
    _liveLines = _cacheFor(fen)?.lines ?? _reviewLinesFor(fen) ?? const [];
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

  // ---------------------------------------------------------------- review

  /// Positions of the game analysed by the background review (and by the
  /// live analysis when it went deep enough), by [GameReview.keyOf].
  final Map<String, ReviewEval> _reviewEvals = {};
  final Set<String> _reviewTried = {};
  CancelToken? _reviewToken;
  bool _reviewScheduled = false;
  bool _disposed = false;

  /// Grows with every change of [_reviewEvals].
  int _reviewVersion = 0;
  (int, int)? _reviewMemoKey;
  GameReview? _reviewMemo;

  /// The search the review runs on each position of the main line: three
  /// lines (what the game search asks for) at depth 16 at most.
  EngineConfig get reviewConfig {
    final c = settings.engineConfig;
    return EngineConfig(threads: c.threads, hashMb: c.hashMb, multiPv: 3, depth: (c.depth ?? 16).clamp(10, 16));
  }

  /// The main line reviewed so far: evaluation graph, marks, accuracy.
  GameReview? get review {
    if (!hasMoves) return null;
    final line = _tree.mainline();
    final key = (Object.hashAll([_tree.root, ...line]), _reviewVersion);
    if (_reviewMemoKey != key) {
      _reviewMemoKey = key;
      _reviewMemo = GameReview.build(
        rootFen: _tree.root.fen,
        mainline: line,
        evalOf: (f) => _reviewEvals[GameReview.keyOf(f)],
      );
    }
    return _reviewMemo;
  }

  /// The background review is searching a position now.
  bool get reviewing => _reviewToken != null;

  late final style = PlayingStyle(session ?? PrefsKvStore());

  /// Own the engine only for the duration of a lab request. Never swap
  /// the game tree or publish lab results to the main board.
  Future<T> inStrategy<T>(CancelToken token, Future<T> Function(StrategyLab) run) async {
    if (_practiceToken != null || searching || refining) throw StateError('Дождитесь окончания поиска.');
    _practiceToken = token;
    final target = fen;
    _reviewToken?.cancel();
    stopAnalysis();
    try {
      final result = await run(StrategyLab(
        analyse: (f, cfg, {onProgress, cancel}) async {
          if (token.isCancelled || _disposed || fen != target) throw StateError('Позиция изменилась.');
          final r = await engine.analyse(f, cfg, cancel: token, onProgress: onProgress);
          if (token.isCancelled || r.cancelled || r.fen != f) throw StateError('Расчёт прерван.');
          return r;
        },
        config: settings.engineConfig, provider: llm.current, cancel: token,
        extract: (lines, best) => _extractWithBest(_runner, lines, best),
      ));
      if (token.isCancelled || _disposed || target != fen) throw StateError('Позиция изменилась.');
      return result;
    } finally {
      _practiceToken = null;
      if (!_disposed && engineOn && target == fen) unawaited(analyse());
    }
  }

  CancelToken? _practiceToken;
  void cancelPractice() => _practiceToken?.cancel();

  /// Fill only missing evaluations, even when automatic review is off.
  /// The current game tree and the user's engine settings are not changed.
  Future<List<Lesson>?> prepareLessons(bool white, void Function(int, int) progress) async =>
      (await _prepareTraining(_tree, white, progress))?.tasks;

  // Imported training games must never replace a document in the editor.
  Future<List<Lesson>?> trainGame(GameTree game, bool white, TrainingBook book,
      void Function(int, int) progress) async {
    final result = await _prepareTraining(game, white, progress);
    if (result == null) return null;
    final report = result.review;
    if (!report.complete || !report.moves.any((m) => m.white == white)) {
      throw StateError('Нет полного разбора за этот цвет.');
    }
    final title = identical(game, _tree) ? gameLabel : null;
    await book.add(result.tasks, game: CoachGame.review(game, white, title, report, result.tasks));
    style.observe(report, white);
    await style.save();
    return result.tasks;
  }

  Future<({GameReview review, List<Lesson> tasks})?> _prepareTraining(
      GameTree tree, bool white, void Function(int, int) progress) async {
    if (_practiceToken != null || searching) throw StateError('Дождитесь окончания поиска.');
    final document = _tree;
    final nodes = tree.mainline();
    if (nodes.isEmpty) return null;
    final token = _practiceToken = CancelToken();
    _reviewToken?.cancel();
    stopAnalysis();
    final config = reviewConfig.copyWith(depth: math.min(14, reviewConfig.depth!));
    final positions = <String>{tree.rootFen, for (final n in nodes) n.fen}.toList();
    bool stale() => token.isCancelled || _disposed || document != _tree;
    try {
      for (final (i, f) in positions.indexed) {
        if (stale()) return null;
        progress(i, positions.length);
        if (_reviewEvals.containsKey(GameReview.keyOf(f))) continue;
        final r = await engine.analyse(f, config, cancel: token);
        if (stale() || r.cancelled) return null;
        if (r.terminal == null && r.lines.isEmpty) throw StateError('Движок не закончил оценку позиции.');
        _recordReview(r, own: true);
      }
      if (stale()) return null;
      progress(positions.length, positions.length);
      ReviewEval? at(String fen) => _reviewEvals[GameReview.keyOf(fen)];
      final report = GameReview.build(rootFen: tree.rootFen, mainline: nodes, evalOf: at);
      return (review: report, tasks: ExerciseBuilder.fromReview(report, white, at));
    } finally {
      _practiceToken = null;
      if (!_disposed) {
        notifyListeners();
        if (engineOn && document == _tree) unawaited(analyse());
      }
    }
  }

  /// Lines of [fen] from the review, to show at once.
  List<ValidatedLine>? _reviewLinesFor(String fen) {
    final e = _reviewEvals[GameReview.keyOf(fen)];
    if (e == null || e.terminal != null) return null;
    // The same position reached with other move counters: renumber.
    return e.result.fen == fen ? e.lines : LineValidator.validateAll(startFen: fen, lines: e.result.lines);
  }

  /// Keeps a finished search of a main line position deep enough for the
  /// review.
  void _recordReview(AnalysisResult r, {bool own = false}) {
    if (r.cancelled || (r.lines.isEmpty && r.terminal == null)) return;
    // The review's own search counts whatever depth the engine reached.
    if (!own && r.terminal == null && r.depth < reviewConfig.depth!) return;
    final k = GameReview.keyOf(r.fen);
    final old = _reviewEvals[k];
    if (old != null && old.depth >= r.depth && old.result.lines.length >= r.lines.length) return;
    if (_reviewEvals.length > 1500) {
      _reviewEvals.clear();
      _reviewTried.clear();
    }
    _reviewEvals[k] = ReviewEval.of(r);
    _reviewVersion++;
  }

  @override
  void notifyListeners() {
    // A search that finishes after the controller is gone has no one to
    // tell.
    if (_disposed) return;
    super.notifyListeners();
    _scheduleReview();
  }

  void _scheduleReview() {
    if (_reviewScheduled || _disposed) return;
    _reviewScheduled = true;
    scheduleMicrotask(() {
      _reviewScheduled = false;
      _reviewStep();
    });
  }

  /// Searches the next position of the main line the review has not seen,
  /// when the engine is free: the live analysis has finished and no search
  /// runs. Anything else that needs the engine stops it.
  void _reviewStep() {
    if (_disposed || !engineOn || !settings.gameReview || !hasMoves) return;
    if (_practiceToken != null || _reviewToken != null || _analysing || searching) return;
    final next = _nextForReview();
    if (next == null) return;
    final token = _reviewToken = CancelToken();
    engine
        .analyse(next, reviewConfig, cancel: token)
        .then(
          (r) {
            if (identical(_reviewToken, token)) _reviewToken = null;
            if (_disposed) return;
            if (!r.cancelled) {
              _recordReview(r, own: true);
              // Never ask twice for a position the engine had nothing on.
              _reviewTried.add(GameReview.keyOf(r.fen));
              // A position the board shows: its lines at once.
              if (r.fen == fen && _liveLines.isEmpty) _liveLines = _reviewLinesFor(fen) ?? const [];
            }
            notifyListeners();
          },
          onError: (Object _) {
            // The engine failed: the live analysis reports it.
            if (identical(_reviewToken, token)) _reviewToken = null;
            _reviewTried.add(GameReview.keyOf(next));
          },
        );
  }

  /// The first main line position without a review, from the current move
  /// on, then from the start.
  String? _nextForReview() {
    final fens = [_tree.root.fen, for (final n in _tree.mainline()) n.fen];
    final at = fens.indexOf(fen);
    final order = at < 0 ? fens : [...fens.skip(at), ...fens.take(at)];
    for (final f in order) {
      final k = GameReview.keyOf(f);
      if (!_reviewEvals.containsKey(k) && !_reviewTried.contains(k)) return f;
    }
    return null;
  }

  static int _legalMoves(String fen) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    return pos.legalMoves.values.fold(0, (a, s) => a + s.size);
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

  // progress of a running search, 0..1, and what is being done
  double? _percent;
  String? _stage;

  // whole-game search
  List<GameMoment>? _moments;
  String? _gameQuery;
  CancelToken? _scanToken;
  (int, int)? _scan;
  final Set<int> _scanFound = {};

  /// Moments of the running game search as they are found, before the
  /// neighbours are merged.
  final List<GameMoment> _liveMoments = [];

  // live details of a running search
  int? _step;
  List<String> _examining = const [];
  String? _reading;
  bool _readingByModel = false;

  // the orchestrator
  AgentRoute? _route;
  AgentAnswer? _answer;
  CancelToken? _answerToken;

  /// Which tool answered the request and who chose it (rules or model).
  AgentRoute? get agentRoute => _route;

  /// The reasoning model's short answer over the cards.
  AgentAnswer? get agentAnswer => _answer;

  /// The reasoning model is writing the answer.
  bool get answering => _answerToken != null;

  void _resetAgent() {
    _route = null;
    _answer = null;
    _answerToken?.cancel();
    _answerToken = null;
  }

  /// Steps of a search in the current position, for the progress cells.
  static const engineSteps = [
    'План',
    'Лучшие ходы',
    'Ходы под запрос',
    'Проверка',
    'Глубже',
    'Модель: ещё ходы',
    'Ещё ходы',
    'Объяснение',
  ];

  /// Steps of the plan comparison.
  static const planSteps = ['Кандидаты', 'Ветки', 'Признаки', 'Планы'];

  /// Steps of «почему нельзя …?».
  static const whyNotSteps = ['Лучший ход', 'Опровержение', 'Ответы', 'Объяснение'];
  List<String> _steps = engineSteps;

  /// The steps of the running search, for the progress cells.
  List<String> get searchSteps => _steps;

  /// Index into [searchSteps] of the running step.
  int? get searchStep => searching ? _step : null;

  /// Moves Stockfish is examining because of the query right now.
  List<String> get examining => searching ? _examining : const [];

  /// How the query was understood: the model's restatement or the themes
  /// recognised by the rules (with the side for a whole-game search).
  String? get reading => _reading;
  bool get readingByModel => _readingByModel;

  /// Positions (indices among the scanned ones) where the idea was found so
  /// far in a running whole-game search.
  Set<int> get scanFound => _scanFound;

  SearchScope get scope => _scope;
  SearchPhase get phase => _phase;
  String get query => _scope == SearchScope.game ? (_gameQuery ?? _query) : _query;
  MatchOutcome? get outcome => _outcome;
  String? get searchError => _searchError;
  List<LineProfile> get profiles => _profiles;
  MastersPosition? get mastersInfo => _mastersInfo;
  ResultFilters get filters => _filters;
  List<GameMoment>? get moments => _moments;

  /// What the running game search has found so far.
  List<GameMoment> get liveMoments => List.unmodifiable(_liveMoments);

  /// `(done, total)` positions of a running whole-game search.
  (int, int)? get scanProgress => _scan;

  /// Progress of the running search in percent (0–100), `null` if idle.
  int? get searchPercent => searching && _percent != null ? (_percent! * 100).floor().clamp(0, 99) : null;

  /// What the running search is doing now.
  String? get searchStage => searching ? _stage : null;

  void _setProgress(double fraction, String stage) {
    final f = fraction.clamp(0.0, 1.0);
    // Never go backwards: a stage that restarts its own count should not
    // make the bar jump back.
    if (_percent != null && f < _percent! && stage == _stage) return;
    _percent = math.max(_percent ?? 0, f);
    _stage = stage;
    notifyListeners();
  }

  bool get scanning => _phase == SearchPhase.scanning;
  bool get searching =>
      _phase == SearchPhase.analysing ||
      _phase == SearchPhase.extracting ||
      _phase == SearchPhase.ranking ||
      _phase == SearchPhase.fetching ||
      _phase == SearchPhase.scanning;

  /// Whether the results area should be shown instead of the engine lines.
  bool get showsResults =>
      searching ||
      _searchError != null ||
      _outcome != null ||
      _moments != null ||
      _whyNot != null ||
      _plans != null ||
      _novelty != null;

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
    return _filters.any
        ? [
            for (final x in m)
              if (_filters.passes(x.profile)) x,
          ]
        : m;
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
    _whyNot = null;
    _whyNotHuman = null;
    _plans = null;
    _novelty = null;
    _resetAgent();
    _gameQuery = null;
    _searchError = null;
    _scan = null;
    _phase = SearchPhase.idle;
    _preview = null;
    _stopAutoplay();
    notifyListeners();
    _scheduleSave();
    if (engineOn) unawaited(analyse());
  }

  late final journal=StudyLog(session);
  void setDetail(Detail value) {
    journal.detail=value;
    unawaited(journal.save());
    notifyListeners();
  }

  StudyNote remember(String title,{String answer='',List<ValidatedLine> lines=const [],int ply=0,bool pinned=false}) =>
    journal.record(tree,current,title,answer:answer,lines:lines,ply:ply,pinned:pinned);

  void resumeNote(StudyNote note,{ValidatedLine? line}) {
    final game=GameTree.fromPgn(note.pgn,strict:true);
    final node=_follow(game,note.path);
    if(node.fen!=note.fen) throw const FormatException('Позиция не совпадает с записью.');
    final selected=line??note.lines.firstOrNull;
    final target=selected?.startFen;
    final cursor=target==null || target==node.fen ? node :
        [game.root,...game.mainline()].where((m)=>m.fen==target).firstOrNull;
    if(cursor==null) throw const FormatException('Не удалось восстановить начало варианта.');
    final previous=hasMoves ? _Undo(_tree.toPgn(),_pathOf(_node),'Открыто исследование') : null;
    activateGame(game,cursor);
    if(previous!=null) {
      _undo=previous;
      _undoSerial++;
      notifyListeners();
    }
    if(selected!=null) previewStudy(selected,note.ply.clamp(0,selected.uci.length));
    unawaited(saveSession());
  }

  int _requestNumber=0;
  Future<void> search(String query, {SearchScope? scope,String? forcedMove}) async {
    if(query.trim().isEmpty) return;
    final note=remember(query.trim());
    final number=++_requestNumber;
    try {
      await _searchRequest(query,scope:scope,forcedMove:forcedMove);
    } finally {
      if(number==_requestNumber && fen==note.fen && !_disposed) {
        final w=_whyNot, plans=_plans, matches=_outcome?.matches;
        note.answer=[
          if(_searchError!=null) _searchError!,
          if(_answer?.text case final text?) text,
          if(w!=null) ...[w.headline,for(final r in w.reasons) r.text],
          if(plans!=null) ...[plans.recommendation,for(final p in plans.plans) '${p.title} · ${p.idea}'],
          if(matches!=null) for(final m in matches) '${m.title} · ${m.explanation}',
          if(_novelty!=null) for(final n in _novelty!.novelties) n.title,
          if(_moments!=null) for(final m in _moments!) m.title,
        ].join('\n');
        note.lines=[
          if(w!=null) ...[w.line,if(!w.isBest)w.best],
          if(plans!=null) for(final p in plans.plans) p.line,
          if(matches!=null) for(final m in matches) if(lineFor(m.lineId) case final l?) l,
          if(_novelty!=null) for(final n in _novelty!.novelties) n.line,
          if(_moments!=null) for(final m in _moments!) m.line,
        ];
        unawaited(journal.save());
      }
    }
  }

  Future<void> _searchRequest(String query, {SearchScope? scope,String? forcedMove}) async {
    final q = query.trim();
    if (q.isEmpty) return;
    if (scope != null) _scope = scope;
    unawaited(settings.markSearchTried());
    final target = fen;
    final agent = ChessAgent(router: llm.router, writer: llm.writer);
    // «Почему нельзя Nxe5?», «какие здесь планы?», «найди новинку»: the
    // rules know at once; otherwise the fast model picks the tool.
    var route = forcedMove==null ? ChessAgent.byRules(q, target) : AgentRoute(AgentTool.whyNot,move:forcedMove);
    if (route == null && _scope == SearchScope.engine && agent.router != null) {
      final token = _beginPositionSearch(q);
      _steps = const ['Инструмент'];
      _phase = SearchPhase.ranking;
      _setProgress(0.02, 'Модель выбирает инструмент');
      // Stockfish starts on the position while the (cloud) model picks the
      // tool: the search for lines then takes this analysis over.
      unawaited(_analyse());
      try {
        route = await agent.route(q, _agentContext(q, target), cancel: token);
      } on LlmException {
        return;
      }
      if (token.isCancelled || fen != target) return;
    }
    if (route == null && _scope == SearchScope.engine) route = const AgentRoute(AgentTool.findLines);
    final Future<void> run;
    if (route == null) {
      run = switch (_scope) {
        SearchScope.engine => _searchEngine(q),
        SearchScope.masters => _searchMasters(q),
        SearchScope.game => _searchGame(q),
      };
    } else {
      // The search resets the state synchronously, before its first await.
      run = _run(route, q, target);
      _route = route;
      notifyListeners();
    }
    await run;
    if (route != null && fen == target && _phase == SearchPhase.done && _searchError == null) {
      await _writeAnswer(agent, q, target, route);
    }
  }

  Future<void> _run(AgentRoute route, String q, String target) {
    switch (route.tool) {
      case AgentTool.findLines:
        return _searchEngine(q);
      case AgentTool.whyNot:
        return _searchWhyNot(q, target, route.move!);
      case AgentTool.comparePlans:
        return _searchPlans(q, target);
      case AgentTool.huntNovelty:
        return _searchNovelty(q, target);
      case AgentTool.mastersGames:
        _scope = SearchScope.masters;
        return _searchMasters(q);
      case AgentTool.gameMoments:
        _scope = SearchScope.game;
        return _searchGame(q);
    }
  }

  AgentContext _agentContext(String q, String target) {
    final o = opening;
    return AgentContext(
      fen: target,
      opening: o == null ? null : '${o.eco} ${o.name}',
      mastersAvailable: masters != null,
      gamePlies: tree.mainline().length,
      gameIdea: QueryIntentParser.parse(q).isNotEmpty,
    );
  }

  /// The reasoning model's answer from the tool's result.
  Future<void> _writeAnswer(ChessAgent agent, String q, String target, AgentRoute route) async {
    final writer = agent.writer;
    if (writer == null) return;
    final facts = _factsFor(route.tool);
    if (facts == null) return;
    final token = CancelToken();
    _answerToken = token;
    notifyListeners();
    try {
      final a = await agent.answer(q, target, facts, cancel: token);
      if (identical(_answerToken, token)) _answer = a;
    } on LlmException catch (e) {
      if (e.kind != LlmErrorKind.cancelled && identical(_answerToken, token)) {
        _answer = AgentAnswer(model: writer.name, issues: [e.message]);
      }
    } finally {
      if (identical(_answerToken, token)) {
        _answerToken = null;
        notifyListeners();
      }
    }
  }

  /// What the tool found, as the answer's model reads it.
  AgentFacts? _factsFor(AgentTool tool) {
    switch (tool) {
      case AgentTool.findLines:
        final out = _outcome;
        if (out == null || out.matches.isEmpty) return null;
        final shown = out.matches.take(4).toList();
        final lines = <String>[];
        final items = <Map<String, Object?>>[];
        for (final m in shown) {
          final l = _resultLines[m.lineId];
          if (l == null) continue;
          final moves = SanFormatter.format(l.startFen, l.san);
          lines.add(moves);
          items.add({
            'title': m.title,
            'moves': moves,
            'eval': l.score.format(),
            'relevance': m.relevanceScore,
            'explanation': m.explanation,
          });
        }
        final ids = {for (final m in shown) m.lineId};
        return AgentFacts(
          tool: tool,
          json: {'exact_match': out.exact != false, 'lines': items},
          lines: lines,
          profiles: [
            for (final p in _profiles)
              if (ids.contains(p.lineId)) p,
          ],
        );
      case AgentTool.whyNot:
        final r = _whyNot;
        if (r == null) return null;
        return AgentFacts(
          tool: tool,
          json: {...r.toJson(), if (_whyNotHuman != null) 'people': _whyNotHuman!.toJson()},
        );
      case AgentTool.comparePlans:
        final p = _plans;
        return p == null ? null : AgentFacts(tool: tool, json: {
          ...p.toJson(),
          if (PlanRisk.requested(_query) case final style?) 'requested_style': style.name,
        });
      case AgentTool.huntNovelty:
        final n = _novelty;
        return n == null || n.novelties.isEmpty ? null : AgentFacts(tool: tool, json: n.toJson());
      case AgentTool.mastersGames || AgentTool.gameMoments:
        return null;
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
    _whyNot = null;
    _whyNotHuman = null;
    _plans = null;
    _novelty = null;
    _resetAgent();
    _gameQuery = null;
    _searchError = null;
    _explanations.clear();
    _resultLines.clear();
    _fragments.clear();
    _mastersInfo = null;
    _preview = null;
    _percent = 0;
    _stage = null;
    _step = 0;
    _steps = engineSteps;
    _examining = const [];
    _reading = null;
    _readingByModel = false;
    return token;
  }

  ScenarioMatcherService get _matcher => ScenarioMatcherService(
    options: MatcherOptions(maxResults: settings.maxResults, localCandidateLimit: settings.localCandidates),
  );

  /// Ranks the lines that contain every asked-for theme. A line can contain
  /// them and still be a poor way to play for them (a "pawn sacrifice" that
  /// also drops a piece): when none of the exact lines is good enough to
  /// show, the closest of all lines are shown instead, marked as not exact,
  /// rather than nothing.
  ///
  /// With a language model, [onDraft] first gets the deterministic ranking,
  /// which takes milliseconds, so the cards can be shown while the model
  /// (a minute or more on a phone's CPU) writes titles and explanations.
  Future<(MatchOutcome, bool?)> _matchExactFirst({
    required String query,
    required PositionContext context,
    required Set<int>? exact,
    required List<LineProfile> all,
    required CancelToken token,
    List<QueryIntent>? intents,
    void Function(MatchOutcome out, bool? exact)? onDraft,
  }) async {
    final matcher = _matcher;
    Future<(MatchOutcome, bool?)> pass(LlmProvider? provider) async {
      Future<MatchOutcome> run(List<LineProfile> pool) => matcher.match(
        query: query,
        context: context,
        profiles: pool,
        provider: provider,
        cancel: token,
        intents: intents,
      );
      if (exact == null || exact.isEmpty) return (await run(all), exact == null ? null : false);
      final out = await run([
        for (final p in all)
          if (exact.contains(p.lineId)) p,
      ]);
      if (out.matches.isNotEmpty || token.isCancelled) return (out, true);
      return (await run(all), false);
    }

    final provider = llm.current;
    if (provider != null && onDraft != null) {
      final draft = await pass(null);
      if (token.isCancelled) return draft;
      onDraft(draft.$1, draft.$2);
    }
    return pass(provider);
  }

  /// The search whose cards are shown while the model is still writing
  /// their titles and explanations.
  CancelToken? _refineToken;

  /// Whether the cards shown are the quick ranking and the model's text is
  /// on its way.
  bool get refining => _refineToken != null && identical(_refineToken, _searchToken);

  /// Shows [out] as the result of the search [token] while the model
  /// refines it.
  void _showDraft(CancelToken token, MatchOutcome out) {
    _outcome = out;
    _phase = SearchPhase.done;
    _refineToken = token;
    notifyListeners();
  }

  Future<void> _searchEngine(String q) async {
    final token = _beginPositionSearch(q);
    final target = fen;
    _phase = SearchPhase.analysing;
    notifyListeners();
    bool stale() => token.isCancelled || fen != target;

    try {
      final ctx = extractor.context(target);
      final runner = _runner;
      final search = TargetedSearch(
        analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
        extract: (lines, best) => _extractWithBest(runner, lines, best),
        config: settings.engineConfig,
      );
      final r = await search.run(
        query: q,
        fen: target,
        context: ctx,
        baseline: (onFraction) async {
          final entry = await _analyse(token: token, onFraction: onFraction);
          if (entry == null) throw EngineException(_engineError ?? 'Анализ остановлен');
          return entry.lines;
        },
        provider: llm.current,
        cancel: token,
        onProgress: (f, stage) {
          if (stale()) return;
          _phase = switch (stage) {
            TargetedStage.plan || TargetedStage.rethink => SearchPhase.ranking,
            TargetedStage.verify => SearchPhase.extracting,
            _ => SearchPhase.analysing,
          };
          _step = stage.index;
          final stageText = stage == TargetedStage.root && _examining.isNotEmpty
              ? '${stage.label}: ${_examining.take(4).join(', ')}'
              : stage.label;
          _setProgress(f, stageText);
        },
        onPlan: (plan) {
          if (stale()) return;
          final meaning = plan.meaning;
          // A model's free-text summary can omit alternatives or prohibitions.
          final structured = plan.intents.any((i) => i.negated || i.alternative != null || i.arg != null);
          _readingByModel = !structured && meaning != null && meaning.isNotEmpty;
          _reading = _readingByModel ? meaning : QueryIntent.describe(plan.intents.where((i) => i.weight > 0.5));
          if (_reading!.isEmpty) _reading = null;
          notifyListeners();
        },
        onExamine: (san) {
          if (stale()) return;
          _examining = san;
        },
      );
      if (stale()) return;

      // Only lines that really contain the asked-for themes are shown; if
      // there are none, the closest ones are, marked as such.
      final exact = r.exactIds;
      _profiles = r.profiles;
      _context = ctx;
      _bestScore = r.best;
      for (final l in r.lines) {
        _resultLines[l.lineId] = l;
      }

      _phase = SearchPhase.ranking;
      _step = engineSteps.length - 1;
      _setProgress(0.95, 'Модель объясняет варианты');
      MatchOutcome finish(MatchOutcome out, bool? isExact) => out.withSearch(
        exact: isExact,
        examined: r.examined,
        plannedByModel: r.plan.fromLlm,
        planNote: r.plan.llmError,
        planMeaning: r.plan.meaning,
        rethought: r.rethought,
      );
      final (out, isExact) = await _matchExactFirst(
        query: q,
        context: ctx,
        exact: exact,
        all: r.profiles,
        token: token,
        intents: r.plan.intents,
        onDraft: (o, e) {
          if (!stale()) _showDraft(token, finish(o, e));
        },
      );
      if (stale()) return;
      _outcome = finish(out, isExact);
      _phase = SearchPhase.done;
    } on SearchCancelled {
      return;
    } on EngineUnavailable {
      if (!stale()) _fail('Движок не вернул ни одного варианта');
    } on EngineException catch (e) {
      if (!stale()) _fail(e.message);
    } on LlmException catch (e) {
      if (e.kind != LlmErrorKind.cancelled && !stale()) _fail(e.message);
    } catch (e) {
      if (!stale()) _fail('Ошибка: $e');
    } finally {
      if (identical(_searchToken, token)) _searchToken = null;
      notifyListeners();
      _scheduleSave();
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
    _setProgress(0.02, 'Запрос к базе мастеров');
    bool stale() => token.isCancelled || fen != target;

    try {
      final info = await client.position(target);
      if (stale()) return;
      _mastersInfo = info;
      final frags = <MasterFragment>[];
      final refs = info.topGames.take(12).toList();
      for (final ref in refs) {
        if (stale()) return;
        _setProgress(0.05 + 0.35 * frags.length / math.max(1, refs.length), 'Загрузка партий мастеров');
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
        _setProgress(0.4 + 0.45 * lines.length / frags.length, 'Stockfish оценивает партии');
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
      _setProgress(0.86, 'Проверка признаков');
      final moverWhite = Setup.parseFen(target).turn == Side.white;
      final best = lines.reduce((a, b) {
        int pov(ValidatedLine l) => moverWhite ? scoreToCp(l.score) : -scoreToCp(l.score);
        return pov(a) >= pov(b) ? a : b;
      }).score;
      final profiles = await _extractWithBest(_runner, lines, best);
      if (stale()) return;
      _profiles = [for (final p in profiles) p.copyWith(origin: _fragments[p.lineId]?.label)];
      _context = extractor.context(target);
      _bestScore = best;
      for (final l in lines) {
        _resultLines[l.lineId] = l;
      }

      // Strict check: only fragments that contain the asked-for themes.
      final hard = SearchPlan(intents: QueryIntentParser.parse(q)).hard;
      final exact = hard.isEmpty
          ? null
          : {
              for (final p in _profiles)
                if (TargetedSearch.isExact(hard, p)) p.lineId,
            };

      _phase = SearchPhase.ranking;
      _setProgress(0.92, 'Модель объясняет партии');
      final (out, isExact) = await _matchExactFirst(
        query: q,
        context: _context!,
        exact: exact,
        all: _profiles,
        token: token,
        onDraft: (o, e) {
          if (!stale()) _showDraft(token, o.withSearch(exact: e));
        },
      );
      if (stale()) return;
      _outcome = out.withSearch(exact: isExact);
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
      _scheduleSave();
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
    _scanFound.clear();
    _liveMoments.clear();
    _percent = 0;
    _stage = null;
    _step = null;
    _examining = const [];
    _readingByModel = false;
    _reading =
        '${QueryIntent.describe(intents)} · '
        'сторона: ${side == Side.white ? 'белые' : 'чёрные'}';
    notifyListeners();
    engine.stop();
    final quick = _quickConfig(multiPv: math.min(3, settings.engineConfig.multiPv));
    try {
      final found = await const GameSearchService().run(
        tree: _tree,
        intents: intents,
        side: side,
        analyse: (f) async {
          // The background review has most positions already, deeper.
          final known = _reviewEvals[GameReview.keyOf(f)];
          if (known != null && known.terminal == null && known.depth >= quick.depth!) {
            final r = known.result;
            if (r.lines.length >= quick.multiPv || r.lines.length >= _legalMoves(f)) {
              return AnalysisResult(
                fen: f,
                lines: r.lines.take(quick.multiPv).toList(),
                config: quick,
                fromCache: true,
              );
            }
          }
          final r = await engine.analyse(f, quick, cancel: token);
          return r.terminal != null ? null : r;
        },
        // Moves that fit the query are searched directly (searchmoves),
        // not only the engine's best lines.
        examine: (f, uci) => engine.analyse(
          f,
          quick.copyWith(multiPv: uci.length, searchMoves: uci),
          cancel: token,
        ),
        onProgress: (done, total) {
          if (token.isCancelled) return;
          _scan = (done, total);
          _examining = const [];
          _setProgress(done / math.max(1, total), 'Stockfish проверяет позиции партии');
        },
        onExamine: (san) {
          if (token.isCancelled || san.isEmpty) return;
          _examining = san;
          _stage = 'Stockfish проверяет ходы под запрос: ${san.join(', ')}';
          notifyListeners();
        },
        onFound: (i, m) {
          if (token.isCancelled) return;
          _scanFound.add(i);
          _liveMoments.add(m);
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
  static Future<List<LineProfile>> _extractWithBest(
    BackgroundRunner run,
    List<ValidatedLine> lines,
    EngineScore best,
  ) => run(
    () => [
      for (var i = 0; i < lines.length; i++)
        const PositionFeatureExtractor().extract(lines[i], bestScore: best, rank: i + 1),
    ],
  );

  // ----------------------------------------------------------------- plans

  PlanComparison? _plans;
  final _planStyles = <int, PlanRisk>{};

  PlanRoute selectedRoute(int index) {
    final routes = _plans!.plans[index].routes;
    final choice = _planStyles[index] ?? _plans!.preference;
    if (choice != null) {
      final proposed = routes[choice.index];
      final explicit = _planStyles.containsKey(index) || PlanRisk.requested(_query) != null;
      if (explicit || (proposed.matchesStyle && (proposed.cost ?? 0) <= 35 &&
          _plans!.sharpness?.onlyMove != true && !_plans!.plans[index].line.score.isMate)) return proposed;
    }
    return routes.where((r) => r.cost == 0).firstOrNull ?? routes[PlanRisk.medium.index];
  }

  void selectPlanRisk(int index, PlanRisk style) {
    if (_plans == null || index < 0 || index >= _plans!.plans.length) return;
    _planStyles[index] = style;
    final plan=_plans!.plans[index];
    final route=selectedRoute(index);
    remember('${plan.title} · ${style.label}',answer:'${route.goal} ${route.watch}',lines:[route.line]);
    notifyListeners();
  }

  /// Plans А/Б/В of the position, when that was the last search.
  PlanComparison? get plansResult => _plans;

  /// «Какие здесь планы?», «сравни планы», «что делать?».
  static bool isPlansQuery(String query) => RuleRouter.isPlans(query);

  /// Compares the plans of the current position.
  Future<void> comparePlans() => search('какие здесь планы?');

  Future<void> _searchPlans(String q, String target) async {
    final token = _beginPositionSearch(q);
    _steps = planSteps;
    final terminal = gameOverOf(target);
    if (terminal != null) {
      _searchToken = null;
      _fail(terminal.text);
      notifyListeners();
      return;
    }
    _phase = SearchPhase.analysing;
    _reading = 'сравнить планы ${Setup.parseFen(target).turn == Side.white ? 'белых' : 'чёрных'}';
    _setProgress(0.03, 'Stockfish ищет лучшие ходы');
    try {
      final live = _liveLines.length >= 3 && _liveLines.first.startFen == target && _liveLines.first.depth >= 16
          ? [
              for (final l in _liveLines)
                EngineLine(multipv: l.lineId, depth: l.depth, score: l.score, pvUci: l.uci, wdl: l.wdl),
            ]
          : null;
      final src = human;
      final people = src != null && src.enabled ? src : null;
      var preference = PlanRisk.requested(q);
      if (preference == null && !RegExp(r'три|все|сравни|3 уровня').hasMatch(q.toLowerCase())) {
        try {
          await style.read();
          preference = style.preference;
        } catch (_) {
          // A damaged optional profile must not prevent a search.
        }
      }
      if (token.isCancelled || fen != target) return;
      final r =
          await PlanComparer(
            analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
            config: settings.engineConfig,
            extractor: extractor,
            human: people?.predict,
          ).compare(
            target,
            lines: live,
            preference: preference,
            history: historyFens,
            cancel: token,
            onProgress: (at, stage) {
              _step = stage.startsWith('Продлеваю')
                  ? 1
                  : stage.startsWith('Читаю')
                  ? 2
                  : stage.startsWith('Называю') || stage.startsWith('Считаю')
                  ? 3
                  : 0;
              _setProgress(at, stage);
            },
          );
      if (token.isCancelled || fen != target) return;
      _planStyles.clear();
      _plans = r;
      _step = planSteps.length - 1;
      _phase = SearchPhase.done;
      _setProgress(1, 'Готово');
    } on EngineException catch (e) {
      if (!token.isCancelled) _fail(e.message);
    } catch (e) {
      if (!token.isCancelled) _fail('Ошибка: $e');
    } finally {
      if (identical(_searchToken, token)) _searchToken = null;
      notifyListeners();
      if (engineOn && !token.isCancelled) unawaited(analyse());
    }
  }

  /// Shows plan [index] on the board: at its start, with its arrows.
  void openPlan(int index) {
    final r = _plans;
    if (r == null || r.fen != fen || index >= r.plans.length) return;
    _preview = (lineId: null, line: selectedRoute(index).line);
    _previewPly = 0;
    notifyListeners();
  }

  /// The plan whose line is on the board, if any.
  Plan? get previewPlan {
    final line = previewLine;
    final r = _plans;
    if (line == null || r == null) return null;
    return r.plans.where((p) => identical(p.line, line) ||
        p.continuations.any((route) => identical(route.line, line))).firstOrNull;
  }

  /// At the start of a plan: its moves as arrows, to see the idea at once.
  List<String> get previewPlanArrows {
    final plan = previewPlan;
    if (_previewPly != 0 || plan == null) return const [];
    return plan.continuations.where((r) => identical(r.line, previewLine)).firstOrNull?.arrows ?? plan.arrows;
  }

  // --------------------------------------------------------------- novelty

  NoveltyHunt? _novelty;

  /// Opening novelties of the position, when that was the last search.
  NoveltyHunt? get noveltyResult => _novelty;

  static const noveltySteps = NoveltyHunter.steps;

  /// «Найди новинку», «есть ли здесь редкий ход?», «сюрприз для соперника».
  static bool isNoveltyQuery(String query) => RuleRouter.isNovelty(query);

  /// Rating groups of the lichess explorer around the people's level, and
  /// their label: 1500 → [1400, 1600], «1400–1800».
  static (List<int>, String) explorerBand(int rating) {
    const groups = [1000, 1200, 1400, 1600, 1800, 2000, 2200, 2500];
    final lower = groups.lastWhere((g) => g <= rating, orElse: () => groups.first);
    final i = groups.indexOf(lower);
    final next = groups[math.min(i + 1, groups.length - 1)];
    final top = next == 2500 ? 'выше' : '${next + 200}';
    return ([lower, next], next == 2500 ? '$lower и $top' : '$lower–$top');
  }

  /// Looks for novelties in the current position.
  Future<void> huntNovelty() => search('найди новинку');

  Future<void> _searchNovelty(String q, String target) async {
    final token = _beginPositionSearch(q);
    _steps = noveltySteps;
    _phase = SearchPhase.analysing;
    _reading = 'найти новинку за ${Setup.parseFen(target).turn == Side.white ? 'белых' : 'чёрных'}';
    _setProgress(0.03, 'Stockfish ищет корректные ходы');
    try {
      final live = _liveLines.length >= 4 && _liveLines.first.startFen == target && _liveLines.first.depth >= 16
          ? [
              for (final l in _liveLines)
                EngineLine(multipv: l.lineId, depth: l.depth, score: l.score, pvUci: l.uci, wdl: l.wdl),
            ]
          : null;
      final src = human;
      final people = src != null && src.enabled ? src : null;
      final (ratings, band) = explorerBand(people?.level.rating ?? 1500);
      final db = masters;
      final r =
          await NoveltyHunter(
            analyse: (f, c, {onProgress, cancel}) => engine.analyse(f, c, onProgress: onProgress, cancel: cancel),
            config: settings.engineConfig,
            extractor: extractor,
            masters: db?.position,
            lichess: db == null ? null : (f) => db.lichessGames(f, ratings: ratings),
            lichessRatings: band,
            human: people?.predict,
          ).hunt(
            target,
            history: historyFens,
            lines: live,
            cancel: token,
            onProgress: (at, stage) {
              _step = stage.startsWith('Смотрю')
                  ? 1
                  : stage.startsWith('Проверяю')
                  ? 2
                  : stage.startsWith('Выбираю')
                  ? 3
                  : 0;
              _setProgress(at, stage);
            },
          );
      if (token.isCancelled || fen != target) return;
      _novelty = r;
      _step = noveltySteps.length - 1;
      _phase = SearchPhase.done;
      _setProgress(1, 'Готово');
    } on EngineException catch (e) {
      if (!token.isCancelled) _fail(e.message);
    } catch (e) {
      if (!token.isCancelled) _fail('Ошибка: $e');
    } finally {
      if (identical(_searchToken, token)) _searchToken = null;
      notifyListeners();
      if (engineOn && !token.isCancelled) unawaited(analyse());
    }
  }

  /// Shows novelty [index] on the board, from its first move.
  void openNovelty(int index) {
    final r = _novelty;
    if (r == null || r.fen != fen || index >= r.novelties.length) return;
    _preview = (lineId: null, line: r.novelties[index].line);
    _previewPly = 0;
    notifyListeners();
  }

  // --------------------------------------------------------------- why not

  WhyNotResult? _whyNot;

  /// The answer to «почему нельзя …?», when that was the last search.
  WhyNotResult? get whyNotResult => _whyNot;

  WhyNotHuman? _whyNotHuman;

  /// How people treat the move asked about and its refutation (Maia).
  WhyNotHuman? get whyNotHuman => _whyNot == null ? null : _whyNotHuman;

  Future<void> _lookupWhyNotHuman(WhyNotResult r) async {
    final src = human;
    if (src == null || !src.enabled || r.line.fens.isEmpty) return;
    final fens = historyFens;
    if (fens.last != r.fen) return;
    final before = humanMoves ?? await src.predict(fens);
    final after = r.isBest ? null : await src.predict([...fens, r.line.fens.first]);
    if (!identical(_whyNot, r)) return;
    _whyNotHuman = WhyNotHuman.from(r, before, after);
    if (_whyNotHuman != null) notifyListeners();
  }

  /// The move (UCI) that a query like «почему нельзя Nxe5?» or «а если
  /// Кf6» asks about, if it is legal in [fen].
  static String? whyNotMoveIn(String query, String fen) => RuleRouter.whyNotMove(query, fen);

  /// Explains why the move of [node] is worse than the engine's best:
  /// goes to the position before it and refutes it there.
  Future<void> whyNotNode(MoveNode node) async {
    final parent = node.parent;
    if (parent == null) return;
    goTo(parent);
    final label = SanFormatter.moveLabel(parent.fen, 0);
    await _searchWhyNot('почему не $label ${node.san}?', fen, node.uci);
  }

  Future<void> _searchWhyNot(String q, String target, String uci) async {
    final token = _beginPositionSearch(q);
    _steps = whyNotSteps;
    _phase = SearchPhase.analysing;
    _reading = 'опровергнуть ход ${SanFormatter.moveLabel(target, 0)} ${_sanOf(target, uci)}';
    _setProgress(0.05, 'Stockfish считает лучший ход');
    try {
      final cfg = settings.engineConfig;
      final service = WhyNotService(
        analyse: (f, c, {onProgress, cancel}) {
          final (step, at, stage) = c.searchMoves.isNotEmpty
              ? (1, 0.4, 'Stockfish ищет опровержение хода')
              : f != target
              ? (2, 0.75, 'Проверяю, единственное ли опровержение')
              : (0, 0.1, 'Stockfish считает лучший ход');
          _step = step;
          _setProgress(at, stage);
          return engine.analyse(f, c, onProgress: onProgress, cancel: cancel);
        },
        config: cfg.copyWith(multiPv: 1, depth: cfg.depth == null ? null : math.min(cfg.depth!, 18)),
        extractor: extractor,
      );
      final live = _liveLines.isNotEmpty && _liveLines.first.startFen == target && _liveLines.first.depth >= 14
          ? [
              for (final l in _liveLines)
                EngineLine(multipv: l.lineId, depth: l.depth, score: l.score, pvUci: l.uci, wdl: l.wdl),
            ]
          : null;
      final r = await service.explain(target, uci, bestLines: live, cancel: token);
      if (token.isCancelled || fen != target) return;
      _step = whyNotSteps.length - 1;
      _whyNot = r;
      unawaited(_lookupWhyNotHuman(r));
      _phase = SearchPhase.done;
      _setProgress(1, 'Готово');
    } on EngineException catch (e) {
      if (!token.isCancelled) _fail(e.message);
    } catch (e) {
      if (!token.isCancelled) _fail('Ошибка: $e');
    } finally {
      if (identical(_searchToken, token)) _searchToken = null;
      notifyListeners();
      if (engineOn && !token.isCancelled) unawaited(analyse());
    }
  }

  static String _sanOf(String fen, String uci) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final m = Move.parse(uci);
    return m == null || !pos.isLegal(m) ? uci : pos.makeSan(m).$2;
  }

  /// Shows the refutation (or, with [best], the engine's line) on the board.
  void openWhyNot({bool best = false}) {
    final r = _whyNot;
    if (r == null || r.fen != fen) return;
    final line = best ? r.best : r.line;
    _preview = (lineId: null, line: line);
    _previewPly = best ? 0 : math.min(1, line.san.length);
    notifyListeners();
  }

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
      _phase = (_outcome == null && _moments == null && _whyNot == null && _plans == null && _novelty == null)
          ? SearchPhase.idle
          : SearchPhase.done;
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

  /// At the end of the previewed line: the squares the line changed —
  /// outposts won, weaknesses and passed pawns created — to mark on the
  /// board.
  List<KeySquare> get previewKeySquares {
    final line = previewLine;
    // The refutation of «почему нельзя …?»: the squares the reasons name
    // (the piece left under attack), until the blow lands.
    final w = _whyNot;
    if (line != null && w != null && identical(line, w.line) && _previewPly <= 1) {
      final white = w.fen.split(' ')[1] == 'w';
      return [
        for (final r in w.reasons)
          for (final sq in r.squares) KeySquare(sq, 'target', white: white),
      ];
    }
    final plan = previewPlan;
    if (plan != null && _previewPly == 0) return plan.keySquares;
    if (line == null || line.san.isEmpty || _previewPly < line.san.length) return const [];
    return (_deltas[line] ??= PositionDelta.compute(line.startFen, line.endFen)).keySquares;
  }

  final _deltas = Expando<PositionDelta>();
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

  void previewStudy(ValidatedLine line, int ply) {
    if (line.startFen != fen || line.san.isEmpty) return;
    _stopAutoplay();
    _preview = (lineId: null, line: line);
    _previewPly = ply.clamp(0, line.san.length);
    notifyListeners();
  }

  /// Previews an engine line as shown on screen (the engine may have
  /// renumbered its lines since).
  void openPreviewOf(ValidatedLine l) {
    if (l.startFen != fen) return;
    final current = _liveLines.where((x) => x.uci.first == l.uci.first).firstOrNull;
    final line = current ?? l;
    _preview = (lineId: line.lineId, line: line);
    _previewPly = 0;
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

  // --------------------------------------------------------------- session

  static const _sessionKey = 'session_v1';
  Timer? _saveTimer;

  void _scheduleSave() {
    if (session == null) return;
    _saveTimer?.cancel();
    _saveTimer = Timer(const Duration(milliseconds: 600), () => unawaited(saveSession()));
  }

  /// Writes the game, the current position and the shown results.
  Future<void> saveSession() async {
    final store = session;
    if (store == null) return;
    final o = _outcome;
    Map<String, Object?>? results;
    if (o != null && !searching && _moments == null) {
      final ordered = [
        for (final p in _profiles)
          if (_resultLines[p.lineId] case final l?) (p, l),
      ];
      final shown = {for (final m in o.matches) m.lineId};
      final keep = [
        for (final e in ordered)
          if (shown.contains(e.$1.lineId)) e,
      ];
      if (keep.isNotEmpty && keep.first.$2.startFen == fen) {
        results = {
          'fen': fen,
          'scope': _scope.name,
          'query': _query,
          'outcome': o.toStorage(),
          'lines': [for (final e in keep) e.$2.toStorage()],
          'origins': {
            for (final e in keep)
              if (e.$1.origin != null) '${e.$1.lineId}': e.$1.origin,
          },
          if (_bestScore != null) 'best': _bestScore!.toJson(),
        };
      }
    }
    final data = {'pgn': _tree.toPgn(), 'path': _pathOf(_node), 'flipped': _flipped, 'results': ?results};
    try {
      await store.setString(_sessionKey, jsonEncode(data));
    } catch (_) {
      // Storage full or unavailable: the session is simply not kept.
    }
  }

  /// Restores the game, position and results of the previous launch.
  Future<void> restoreSession() async {
    await journal.ready;
    final store = session;
    if (store == null) return;
    try {
      final raw = await store.getString(_sessionKey);
      if (raw == null) return;
      final j = jsonDecode(raw) as Map<String, Object?>;
      final t = GameTree.fromPgn(j['pgn']! as String);
      _tree = t;
      _node = _follow(t, (j['path'] as List?)?.cast<int>() ?? const []);
      _flipped = j['flipped'] == true;
      final r = j['results'];
      if (r is Map<String, Object?> && r['fen'] == fen) {
        final lines = [for (final l in r['lines']! as List) ValidatedLine.fromJson(l as Map<String, Object?>)];
        final b = r['best'] as Map<String, Object?>?;
        final best = b == null
            ? lines.first.score
            : (b['mate_in'] != null ? EngineScore.mate(b['mate_in']! as int) : EngineScore.cp(b['eval_cp']! as int));
        final origins = (r['origins'] as Map?)?.cast<String, String>() ?? const {};
        final profiles = await _extractWithBest(_runner, lines, best);
        _profiles = [for (final p in profiles) p.copyWith(origin: origins['${p.lineId}'])];
        for (final l in lines) {
          _resultLines[l.lineId] = l;
        }
        _scope = SearchScope.values.where((v) => v.name == r['scope']).firstOrNull ?? SearchScope.engine;
        _query = r['query'] as String? ?? '';
        _outcome = MatchOutcome.fromStorage(r['outcome']! as Map<String, Object?>);
        _context = extractor.context(fen);
        _bestScore = best;
        _phase = SearchPhase.done;
      }
    } catch (_) {
      // A damaged or old session is ignored.
      _tree = GameTree();
      _node = _tree.root;
    }
    notifyListeners();
    _lookupTablebase();
  }

  @override
  void dispose() {
    _disposed = true;
    _practiceToken?.cancel();
    _reviewToken?.cancel();
    human?.removeListener(_onHumanSource);
    _humanSeq++;
    _saveTimer?.cancel();
    _searchToken?.cancel();
    _scanToken?.cancel();
    _analysisToken?.cancel();
    _stopAutoplay();
    masters?.close();
    lichess?.close();
    super.dispose();
  }
}
