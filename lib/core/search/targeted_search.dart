import 'dart:async';
import 'dart:io' show Platform;
import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/position_features.dart';
import '../llm/llm_provider.dart';
import '../matching/heuristic_ranker.dart';
import '../matching/query_intents.dart';
import 'candidate_selector.dart';
import 'move_facts.dart';
import 'rethink.dart';
import 'search_plan.dart';

typedef EngineAnalyse = Future<AnalysisResult> Function(
  String fen,
  EngineConfig config, {
  void Function(AnalysisProgress progress)? onProgress,
  CancelToken? cancel,
});

/// Profiles lines sorted best first (rank = index + 1) against [best].
typedef ProfileExtractor = Future<List<LineProfile>> Function(
  List<ValidatedLine> lines,
  EngineScore best,
);

typedef _SearchAt =
    Future<List<ValidatedLine>> Function(
      String startFen,
      List<String> prefix,
      List<Candidate> cands,
      TargetedStage stage,
      int depthDrop, {
      int? fixedDepth,
      (double, double) span,
      bool quiet,
    });

/// Stage of a targeted search, for the progress shown in percent.
enum TargetedStage {
  plan('Модель составляет задание'),
  baseline('Stockfish: лучшие ходы'),
  root('Stockfish проверяет ходы под запрос'),
  verify('Проверка признаков'),
  probe('Stockfish ищет идею глубже'),
  rethink('Модель разбирает проверку Stockfish'),
  widen('Stockfish проверяет ещё ходы');

  const TargetedStage(this.label);
  final String label;
}

class TargetedResult {
  const TargetedResult({
    required this.plan,
    required this.lines,
    required this.profiles,
    required this.exactIds,
    required this.examined,
    required this.best,
    this.rethought = const [],
  });

  final SearchPlan plan;

  /// Baseline lines and the lines found on request, ids unique.
  final List<ValidatedLine> lines;
  final List<LineProfile> profiles;

  /// Lines whose features satisfy every clear theme of the query; `null`
  /// when the query has no checkable theme.
  final Set<int>? exactIds;

  /// Root moves (SAN) that Stockfish examined because of the query.
  final List<String> examined;
  final EngineScore best;

  /// Moves (SAN) the model proposed after seeing Stockfish's check.
  final List<String> rethought;
}

/// The core of query-driven search: the query is turned into a plan
/// (themes + root moves), Stockfish is asked about exactly those moves
/// (`searchmoves`) and, for plans that unfold later, about the positions a
/// few moves deep in the best lines. Every resulting line is then checked
/// against the themes with the deterministic features, so only lines that
/// really contain what was asked for count as matches.
class TargetedSearch {
  const TargetedSearch({
    required this.analyse,
    required this.extract,
    required this.config,
    this.rootLimit = 8,
    this.probeLimit = 4,
    this.wantExact = 2,
    this.rethink,
    this.overlapBaseline,
    this.screenDepth = 10,
    this.speculate = true,
  });

  final EngineAnalyse analyse;
  final ProfileExtractor extract;

  /// The user's engine settings; depths of the extra searches derive
  /// from it.
  final EngineConfig config;
  final int rootLimit;
  final int probeLimit;

  /// Stop widening the search once this many exact matches are found.
  final int wantExact;

  /// Whether the model, if there is one, sees the engine's check and picks
  /// more moves when too few lines match ([Rethink]). By default only a
  /// cloud model does: measured with Qwen3-4B on the device
  /// (`test/e2e/rethink_e2e_test.dart`), the round cost about 23 s a search
  /// and none of the 16 moves it added gave a matching line.
  final bool? rethink;

  /// Whether Stockfish computes its own best lines while the model reads
  /// the query: neither needs the other. By default it does, except with
  /// an on-device model on a phone with too few cores for both (see
  /// [overlapsWith]).
  final bool? overlapBaseline;

  /// Depth of the quick look at the root candidates before the full one;
  /// `null` searches every candidate at full depth at once.
  ///
  /// Every candidate used to get the full depth, though most searches need
  /// only two matching lines and the baseline often has some already («быстрее
  /// развить фигуры»: 2. Nf3, 2. Nc3 are the best moves; 2. Na3 and 2. Nh3
  /// were searched to depth 16 for nothing). Now Stockfish first looks at
  /// all of them shallowly; the features of those lines tell which carry
  /// the idea, and only these get the full depth, as many as are still
  /// missing (and two more, as a shallow match may not hold). The rest are
  /// searched in full only if the matches do not hold.
  final int? screenDepth;

  /// Whether Stockfish, done with its best lines while the model is still
  /// reading the query, looks at the root moves the rules ask for. Only
  /// when the two run side by side at all ([overlapBaseline]).
  final bool speculate;

  /// Whether the baseline overlaps the model's reading for [provider] on
  /// a device with [cores] cores: a cloud model only waits on the network;
  /// llama.cpp takes up to four cores, and when it has to share them with
  /// Stockfish both slow down.
  static bool overlapsWith(LlmProvider? provider, {required int cores, required int engineThreads}) =>
      provider == null || !provider.isLocal || cores >= 4 + engineThreads;

  static const _weights = {
    TargetedStage.plan: (0.0, 0.10),
    TargetedStage.baseline: (0.10, 0.30),
    TargetedStage.root: (0.30, 0.62),
    TargetedStage.verify: (0.62, 0.66),
    TargetedStage.probe: (0.66, 0.80),
    TargetedStage.rethink: (0.80, 0.86),
    TargetedStage.widen: (0.86, 0.95),
  };

  EngineConfig _cfg({
    required int multiPv,
    required List<String> moves,
    required int depthDrop,
    int? fixedDepth,
  }) {
    final d = config.depth;
    return EngineConfig(
      threads: config.threads,
      hashMb: config.hashMb,
      multiPv: multiPv,
      depth: fixedDepth ?? (d == null ? null : math.max(10, math.min(18, d - depthDrop))),
      movetimeMs: fixedDepth != null || d != null
          ? null
          : math.max(
              800,
              (config.movetimeMs ?? 2000) ~/ (depthDrop >= 4 ? 2 : 1),
            ),
      searchMoves: moves,
    );
  }

  Future<TargetedResult> run({
    required String query,
    required String fen,
    required PositionContext context,
    required Future<List<ValidatedLine>> Function(
      void Function(double) onFraction,
    )
    baseline,
    LlmProvider? provider,
    CancelToken? cancel,
    void Function(double fraction, TargetedStage stage)? onProgress,
    void Function(SearchPlan plan)? onPlan,
    void Function(List<String> san)? onExamine,
    Future<SearchPlan>? plannedAhead,
  }) async {
    void report(TargetedStage s, double within) {
      final (a, b) = _weights[s]!;
      onProgress?.call(a + (b - a) * within.clamp(0.0, 1.0), s);
    }

    void checkCancel() {
      if (cancel?.isCancelled ?? false) throw const SearchCancelled();
    }

    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final moverWhite = pos.turn == Side.white;
    final facts = MoveFactsAnalyzer.all(pos);

    // 2. Baseline (started first): the engine's own best lines, usually
    // cached. It does not depend on the plan, so Stockfish works while the
    // model reads the query; its percent is shown once the plan is in.
    var planned = false;
    var baseFraction = 0.0;
    void onBase(double f) {
      baseFraction = f;
      if (planned) report(TargetedStage.baseline, f);
    }

    final overlap =
        overlapBaseline ??
        overlapsWith(provider, cores: Platform.numberOfProcessors, engineThreads: config.threads);
    final early = overlap ? baseline(onBase) : null;
    // If Stockfish fails while the model is still reading, the error comes
    // when the baseline is awaited, not as an uncaught one.
    early?.ignore();

    // Lines Stockfish found for single root moves, by position, depth and
    // move: a move asked about again (the model's plan after the rules')
    // is not searched twice.
    final memo = <String, EngineLine>{};
    String key(String startFen, EngineConfig cfg, String uci) => '$startFen|${cfg.depth}|${cfg.movetimeMs}|$uci';
    var nextId = 0;
    // Ids of lines looked at ahead and thrown away.
    var scratchId = 1000;

    ValidatedLine? validated(EngineLine l, List<String> prefix, int id) {
      final v = LineValidator.validate(
        startFen: fen,
        line: EngineLine(multipv: id, depth: l.depth, score: l.score, pvUci: [...prefix, ...l.pvUci], wdl: l.wdl),
        maxPlies: 16 + prefix.length,
      );
      return v.uci.length > prefix.length ? v : null;
    }

    Future<List<ValidatedLine>> searchAt(
      String startFen,
      List<String> prefix,
      List<Candidate> cands,
      TargetedStage stage,
      int depthDrop, {
      int? fixedDepth,
      (double, double) span = (0, 1),
      bool quiet = false,
    }) async {
      if (cands.isEmpty) return const [];
      final probe = _cfg(multiPv: 1, moves: const [], depthDrop: depthDrop, fixedDepth: fixedDepth);
      final missing = [
        for (final c in cands)
          if (!memo.containsKey(key(startFen, probe, c.uci))) c,
      ];
      if (missing.isNotEmpty) {
        final cfg = _cfg(
          multiPv: missing.length,
          moves: [for (final c in missing) c.uci],
          depthDrop: depthDrop,
          fixedDepth: fixedDepth,
        );
        final r = await analyse(
          startFen,
          cfg,
          cancel: cancel,
          onProgress: quiet
              ? null
              : (p) {
                  final target = p.targetDepth;
                  if (target != null && target > 0) {
                    report(stage, span.$1 + (span.$2 - span.$1) * p.depth / target);
                  }
                },
        );
        checkCancel();
        // A search stopped half way is not remembered.
        if (!r.cancelled) {
          for (final l in r.lines) {
            if (l.pvUci.isNotEmpty) memo[key(startFen, probe, l.pvUci.first)] = l;
          }
        }
        if (r.cancelled) {
          return [for (final l in r.lines) ?validated(l, prefix, quiet ? scratchId++ : nextId++)];
        }
      }
      return [
        for (final c in cands)
          if (memo[key(startFen, probe, c.uci)] case final l?) ?validated(l, prefix, quiet ? scratchId++ : nextId++),
      ];
    }

    // 1. Plan: rules + the model's reading of the query. The model gives no
    // progress of its own, so the percent creeps on towards the end of the
    // stage meanwhile (a local model takes tens of seconds).
    report(TargetedStage.plan, 0);
    final planClock = Stopwatch()..start();
    final expectedMs = provider == null
        ? 1000
        : (provider.isLocal ? 25000 : 4000);
    final ticker = provider == null
        ? null
        : Timer.periodic(const Duration(milliseconds: 250), (_) {
            report(
              TargetedStage.plan,
              0.9 * (1 - math.exp(-planClock.elapsedMilliseconds / expectedMs)),
            );
          });

    // While the model reads the query, Stockfish (done with its best lines)
    // looks at the root moves the rules ask for: the model's reading mostly
    // only widens the rules' one, so most of this is not searched again.
    Future<void>? ahead;
    if (early != null && provider != null && speculate) {
      final rules = SearchPlanner.plan(query: query, context: context, moves: facts);
      ahead = rules.then((rulesPlan) async {
        if (rulesPlan.hard.isEmpty && rulesPlan.alternatives.isEmpty) return;
        final base = await early;
        if (base.isEmpty || planned) return;
        await _root(fen, rulesPlan, base, facts, moverWhite, searchAt, quiet: true);
      });
      ahead.ignore();
    }

    final SearchPlan plan;
    try {
      // The model may have been asked already, while another model picked
      // this tool.
      plan =
          await (plannedAhead ??
              SearchPlanner.plan(query: query, context: context, moves: facts, provider: provider, cancel: cancel));
    } finally {
      ticker?.cancel();
    }
    checkCancel();
    onPlan?.call(plan);
    report(TargetedStage.plan, 1);

    planned = true;
    report(TargetedStage.baseline, baseFraction);
    final base = await (early ?? baseline(onBase));
    checkCancel();
    if (base.isEmpty) throw const EngineUnavailable();
    // What Stockfish looked at ahead is finished, not stopped half way.
    try {
      await ahead;
    } on SearchCancelled {
      rethrow;
    } catch (_) {
      // Only a head start: the search below asks again.
    }
    checkCancel();
    final best = base.first.score;
    final lines = <ValidatedLine>[...base];
    // Ids continue after the MultiPV indices (the answer schema of the
    // model allows ids up to 64).
    nextId = base.map((l) => l.lineId).reduce(math.max) + 1;
    final examined = <String>[];
    final baseFirst = {for (final l in base) l.uci.first};

    // 3. Root moves that fit the query, examined directly.
    final (root, found, later) = await _root(
      fen,
      plan,
      base,
      facts,
      moverWhite,
      searchAt,
      onExamine: (san) {
        examined.addAll(san);
        onExamine?.call(san);
        report(TargetedStage.root, 0);
      },
    );
    lines.addAll(found);
    report(TargetedStage.root, 1);
    final hard = plan.hard;
    final anyOf = plan.alternatives;
    final checkable = hard.isNotEmpty || anyOf.isNotEmpty;

    // 4. Verify.
    var profiles = await _profiles(lines, best, moverWhite);
    checkCancel();
    report(TargetedStage.verify, 1);
    Set<int>? exact = checkable ? _exact(hard, anyOf, profiles) : null;

    bool enough() => exact == null || exact.length >= wantExact;

    // The shallow matches did not all hold: the candidates set aside get
    // the full depth after all, before anything deeper is tried.
    if (!enough() && later.isNotEmpty) {
      lines.addAll(await searchAt(fen, const [], later, TargetedStage.verify, 2));
      profiles = await _profiles(lines, best, moverWhite);
      exact = _exact(hard, anyOf, profiles);
    }

    // 5. Plans that unfold later: probe positions a few moves deep in the
    // best lines, with candidates for the same themes.
    if (!enough() && plan.intents.any((i) => !i.negated)) {
      final probes = _probeStarts(lines, profiles, [...hard, ...anyOf]);
      var done = 0;
      for (final (line, ply) in probes) {
        checkCancel();
        final prefix = line.uci.take(ply).toList();
        final startFen = line.fens[ply - 1];
        final p = Chess.fromSetup(Setup.parseFen(startFen));
        final cands = CandidateSelector.select(
          intents: plan.intents,
          moves: MoveFactsAnalyzer.all(p),
          exclude: {if (line.uci.length > ply) line.uci[ply]},
          limit: probeLimit,
          engineSlots: 0,
        );
        final found = await searchAt(
          startFen,
          prefix,
          cands,
          TargetedStage.probe,
          4,
        );
        lines.addAll(found);
        done++;
        report(TargetedStage.probe, done / probes.length);
        if (found.isNotEmpty) {
          // Enough already: the remaining probes would only add more of
          // the same (each is a Stockfish search of its own).
          profiles = await _profiles(lines, best, moverWhite);
          exact = _exact(hard, anyOf, profiles);
          if (enough()) break;
        }
      }
    }

    // 6. Still short: the model, shown what Stockfish found in the lines
    // checked so far, proposes more root moves; the selector fills the
    // batch up with the next fitting ones.
    final rethought = <String>[];
    if (!enough()) {
      final tried = {...baseFirst, ...root.map((c) => c.uci)};
      var picks = const <String>[];
      final wanted = [
        for (final i in [...hard, ...anyOf])
          if (!i.negated) i,
      ];
      if (provider != null && (rethink ?? !provider.isLocal) && wanted.isNotEmpty) {
        report(TargetedStage.rethink, 0);
        // Meanwhile Stockfish searches the moves the selector adds whatever
        // the model picks (it fills the batch up after the model's ones).
        final sure = CandidateSelector.select(
          intents: plan.intents,
          moves: facts,
          exclude: tried,
          limit: math.max(0, rootLimit - Rethink.maxMoves),
          engineSlots: 0,
        );
        final ahead = searchAt(fen, const [], sure, TargetedStage.widen, 4, quiet: true)..ignore();
        final clock = Stopwatch()..start();
        final expected = provider.isLocal ? 20000 : 3000;
        final ticker = Timer.periodic(const Duration(milliseconds: 250), (_) {
          report(TargetedStage.rethink, 0.9 * (1 - math.exp(-clock.elapsedMilliseconds / expected)));
        });
        try {
          picks = await Rethink.ask(
            provider: provider,
            query: query,
            wanted: wanted,
            profiles: profiles,
            open: [
              for (final f in facts)
                if (!tried.contains(f.uci)) f,
            ],
            cancel: cancel,
          );
        } finally {
          ticker.cancel();
        }
        checkCancel();
        // Finished, not stopped half way by the next search.
        try {
          await ahead;
        } on SearchCancelled {
          rethrow;
        } catch (_) {
          // Only a head start.
        }
        final sanOf = {for (final f in facts) f.uci: f.san};
        rethought.addAll([for (final u in picks) sanOf[u]!]);
        report(TargetedStage.rethink, 1);
      }
      final more = CandidateSelector.select(
        intents: plan.intents,
        moves: facts,
        llmUci: picks,
        exclude: tried,
        limit: rootLimit,
        engineSlots: 0,
      );
      if (more.isNotEmpty) {
        examined.addAll(more.map((c) => c.san));
        onExamine?.call([for (final c in more) c.san]);
        report(TargetedStage.widen, 0);
        lines.addAll(
          await searchAt(fen, const [], more, TargetedStage.widen, 4),
        );
        profiles = await _profiles(lines, best, moverWhite);
        exact = _exact(hard, anyOf, profiles);
      }
    }
    report(TargetedStage.widen, 1);

    return TargetedResult(
      plan: plan,
      lines: _dedupe(lines),
      profiles: profiles,
      exactIds: exact,
      examined: examined,
      best: best,
      rethought: rethought,
    );
  }

  /// Profiles of the unique lines, best (for the side to move) first, so
  /// that the profile rank is the engine rank.
  Future<List<LineProfile>> _profiles(
    List<ValidatedLine> lines,
    EngineScore best,
    bool moverWhite,
  ) async {
    int pov(ValidatedLine l) =>
        moverWhite ? l.score.sortValue : -l.score.sortValue;
    final unique = _dedupe(lines)..sort((a, b) => pov(b).compareTo(pov(a)));
    return extract(unique, best);
  }

  /// Same move sequence found twice (a probe that rediscovers the best
  /// line): the first one stays.
  static List<ValidatedLine> _dedupe(List<ValidatedLine> lines) {
    final seen = <String>{};
    return [
      for (final l in lines)
        if (seen.add(l.uci.take(6).join(' '))) l,
    ];
  }

  /// Whether [p] satisfies every clear theme of the query.
  /// Whether line [p] has every [hard] theme (and none it must avoid), and
  /// at least one of [anyOf] if given.
  static bool isExact(List<QueryIntent> hard, LineProfile p, {List<QueryIntent> anyOf = const []}) {
    if (hard.isEmpty && anyOf.isEmpty) return false;
    // An outright blunder is not a way to play for an idea.
    if (p.evalLossCp > 400) return false;
    for (final i in hard) {
      final s = HeuristicRanker.intentScore(i, p);
      if (i.negated ? s >= 0.5 : s < 0.6) return false;
    }
    return anyOf.isEmpty || anyOf.any((i) => HeuristicRanker.intentScore(i, p) >= 0.6);
  }

  /// Whether exact line [p] loses no more than the sacrifice the query
  /// asked for is worth: an unsound piece sacrifice («Некорректная жертва
  /// фигуры: 4. Bxf7+ … хуже лучшего на 3.0») is what «жертва фигуры» asks
  /// to see, though the ranker's relevance threshold would drop it; a pawn
  /// sacrifice that then drops a bishop is not what «жертва пешки» asks.
  static bool paysForSacrifice(List<QueryIntent> hard, LineProfile p) {
    const worth = {'pawn': 1, 'exchange': 2, 'piece': 3, 'rook': 5, 'queen': 9};
    const kinds = {
      Intents.pawnSacrifice: {'pawn'},
      Intents.exchangeSacrifice: {'exchange'},
      Intents.pieceSacrifice: {'piece', 'rook'},
      Intents.queenSacrifice: {'queen'},
      Intents.sacrifice: {'pawn', 'exchange', 'piece', 'rook', 'queen'},
    };
    var allowed = 0;
    for (final i in hard) {
      final want = kinds[i.id];
      if (want == null || i.negated) continue;
      for (final s in [...p.material.sacrifices, ...p.material.unsoundSacrifices]) {
        if (s.byWhite == p.moverWhite && want.contains(s.kind)) {
          allowed = math.max(allowed, worth[s.kind] ?? 0);
        }
      }
    }
    return allowed > 0 && p.evalLossCp <= allowed * 100 + 50;
  }

  static Set<int> _exact(List<QueryIntent> hard, List<QueryIntent> anyOf, List<LineProfile> profiles) => {
        for (final p in profiles)
          if (isExact(hard, p, anyOf: anyOf)) p.lineId,
      };

  /// The root moves that fit [plan] (not the first moves of [base]), and
  /// the lines Stockfish gives for them: with the quick look, only those
  /// whose shallow line carries the idea get the full depth now, and the
  /// rest are returned to be searched if the matches do not hold.
  Future<(List<Candidate>, List<ValidatedLine>, List<Candidate>)> _root(
    String fen,
    SearchPlan plan,
    List<ValidatedLine> base,
    List<MoveFacts> facts,
    bool moverWhite,
    _SearchAt searchAt, {
    bool quiet = false,
    void Function(List<String> san)? onExamine,
  }) async {
    final best = base.first.score;
    final root = CandidateSelector.select(
      intents: plan.intents,
      moves: facts,
      llmUci: plan.llmMoves,
      exclude: {for (final l in base) l.uci.first},
      limit: rootLimit,
      engineSlots: 0,
    );
    onExamine?.call([for (final c in root) c.san]);
    final hard = plan.hard;
    final anyOf = plan.alternatives;
    final checkable = hard.isNotEmpty || anyOf.isNotEmpty;
    var deep = root;
    var later = const <Candidate>[];
    var screened = false;
    // Matches among the engine's own best lines count towards [wantExact].
    final baseExact = checkable ? _exact(hard, anyOf, await _profiles(base, best, moverWhite)).length : 0;
    // One candidate still missing is searched in full at once; the quick
    // look pays when it can spare some.
    if (checkable && screenDepth != null && root.isNotEmpty && (root.length > 1 || baseExact >= wantExact)) {
      // A quick look first: which candidates carry the idea at all.
      final shallow = await searchAt(
        fen,
        const [],
        root,
        TargetedStage.root,
        2,
        fixedDepth: screenDepth,
        span: (0, 0.25),
        quiet: true,
      );
      final pick = _screen(
        hard: hard,
        anyOf: anyOf,
        baseline: baseExact,
        shallow: await _profiles(shallow, best, moverWhite),
        lineFirst: {for (final l in shallow) l.lineId: l.uci.first},
        root: root,
        wantExact: wantExact,
      );
      deep = pick.$1;
      later = pick.$2;
      screened = true;
    }
    final found = await searchAt(
      fen,
      const [],
      deep,
      TargetedStage.root,
      2,
      span: (screened ? 0.25 : 0, 1),
      quiet: quiet,
    );
    return (root, found, later);
  }

  /// Splits the root candidates after the quick look: those to search at
  /// full depth now and those set aside for when the matches do not hold.
  ///
  /// [baseline] matches already found among the engine's best lines count;
  /// candidates whose shallow line carries the idea go first, by how much
  /// they lose, as many as are missing and two more. If the shallow lines
  /// cannot make up the missing matches, every candidate is searched.
  static (List<Candidate>, List<Candidate>) _screen({
    required List<QueryIntent> hard,
    required List<QueryIntent> anyOf,
    required int baseline,
    required List<LineProfile> shallow,
    required Map<int, String> lineFirst,
    required List<Candidate> root,
    required int wantExact,
  }) {
    final fit = [
      for (final p in shallow)
        if (isExact(hard, p, anyOf: anyOf)) p,
    ]..sort((a, b) => a.evalLossCp.compareTo(b.evalLossCp));
    final missing = math.max(0, wantExact - baseline);
    if (fit.length < missing) return (root, const []);
    final keep = {for (final p in fit.take(missing + 2)) lineFirst[p.lineId]};
    return (
      [for (final c in root) if (keep.contains(c.uci)) c],
      [for (final c in root) if (!keep.contains(c.uci)) c],
    );
  }

  /// Positions where the side to move is the searching side again, two and
  /// four plies into the most promising lines.
  static List<(ValidatedLine, int)> _probeStarts(
    List<ValidatedLine> lines,
    List<LineProfile> profiles,
    List<QueryIntent> hard,
  ) {
    final byId = {for (final l in lines) l.lineId: l};
    final ranked = [...profiles]
      ..sort((a, b) {
        final sa = hard.isEmpty ? 0 : HeuristicRanker.scoreLine(hard, a).score;
        final sb = hard.isEmpty ? 0 : HeuristicRanker.scoreLine(hard, b).score;
        final c = sb.compareTo(sa);
        return c != 0 ? c : a.evalLossCp.compareTo(b.evalLossCp);
      });
    final picked = <ValidatedLine>[];
    // The engine's best line first: a plan usually starts from it.
    final best = lines.first;
    picked.add(best);
    for (final p in ranked) {
      if (picked.length >= 2) break;
      final l = byId[p.lineId];
      if (l == null || identical(l, best) || p.evalLossCp > 150) continue;
      picked.add(l);
    }
    return [
      for (final l in picked)
        for (final ply in const [2, 4])
          if (l.uci.length > ply) (l, ply),
    ];
  }
}

class SearchCancelled implements Exception {
  const SearchCancelled();
}

class EngineUnavailable implements Exception {
  const EngineUnavailable();
}
