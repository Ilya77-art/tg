import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../chess/game_tree.dart';
import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/position_feature_extractor.dart';
import '../features/position_features.dart';
import '../search/candidate_selector.dart';
import '../search/move_facts.dart';
import 'feature_narrator.dart';
import 'heuristic_ranker.dart';
import 'query_intents.dart';

/// A position of the game where the queried idea was available.
class GameMoment {
  const GameMoment({
    required this.position,
    required this.played,
    required this.line,
    required this.profile,
    required this.score,
    required this.matched,
    this.merged = const [],
  });

  /// Node whose position the idea starts from.
  final MoveNode position;

  /// The move actually played there (main line), `null` at the end.
  final MoveNode? played;
  final ValidatedLine line;
  final LineProfile profile;

  /// 0..100, deterministic ranker.
  final int score;
  final List<QueryIntent> matched;

  /// Neighbouring moments with the same idea folded into this one
  /// («7. Nxf7»).
  final List<String> merged;

  GameMoment withMerged(List<String> more) => GameMoment(
    position: position,
    played: played,
    line: line,
    profile: profile,
    score: score,
    matched: matched,
    merged: [...merged, ...more],
  );

  /// «6. Nxf7»: the first move of the idea with its number.
  String get moveLabel => '${SanFormatter.moveLabel(line.startFen, 0)} ${line.san.first}';

  bool get missed => played != null && played!.uci != line.uci.first;

  String get title => FeatureNarrator.title(profile, matched: matched);
  String get explanation => FeatureNarrator.explanation(profile, maxSentences: 2);

  /// `23. Qe2` — the move that was played instead.
  String? get playedLabel => played == null ? null : '${SanFormatter.moveLabel(line.startFen, 0)} ${played!.san}';
}

/// Runs a query over every position of the main line ("where did I miss a
/// sacrifice for the attack?"). Deterministic: engine lines + features +
/// heuristic ranking, no language model, so a whole game takes seconds.
///
/// The engine's best lines rarely contain the idea asked for (a sound
/// sacrifice is often only the fourth-best move), so with [run]'s `examine`
/// the moves of each position that fit the query are also searched by
/// Stockfish directly; those lines count only if they are at most
/// [maxLossCp] worse than the best move: an unsound idea was not missed.
class GameSearchService {
  const GameSearchService({this.minScore = 55, this.maxResults = 8, this.examineLimit = 3, this.maxLossCp = 150});

  final int minScore;
  final int maxResults;

  /// Moves per position that are examined on top of the engine's best lines.
  final int examineLimit;
  final int maxLossCp;

  /// `белые`/`white` or `чёрные`/`black` in the query, else `null`.
  static Side? sideFromQuery(String query) {
    final q = query.toLowerCase().replaceAll('ё', 'е');
    final white = RegExp(r'(?<![а-яa-z])(бел\w*|white)').hasMatch(q);
    final black = RegExp(r'(?<![а-яa-z])(черн\w*|black)').hasMatch(q);
    if (white == black) return null;
    return white ? Side.white : Side.black;
  }

  Future<List<GameMoment>> run({
    required GameTree tree,
    required List<QueryIntent> intents,
    required Side? side,
    required Future<AnalysisResult?> Function(String fen) analyse,
    Future<AnalysisResult?> Function(String fen, List<String> uci)? examine,
    void Function(int done, int total)? onProgress,
    void Function(int index, GameMoment moment)? onFound,
    void Function(List<String> san)? onExamine,
    CancelToken? cancel,
    PositionFeatureExtractor extractor = const PositionFeatureExtractor(),
  }) async {
    if (intents.isEmpty) return const [];
    final nodes = [tree.root, ...tree.mainline()];
    final positions = [
      for (final n in nodes)
        if (side == null || Setup.parseFen(n.fen).turn == side) n,
    ];
    final found = <GameMoment>[];
    for (var i = 0; i < positions.length; i++) {
      if (cancel?.isCancelled ?? false) break;
      onProgress?.call(i, positions.length);
      final node = positions[i];
      final r = await analyse(node.fen);
      if (r == null || r.cancelled || r.lines.isEmpty) continue;
      final lines = LineValidator.validateAll(startFen: r.fen, lines: r.lines);
      if (lines.isEmpty) continue;
      final profiles = extractor.extractAll(lines);
      if (examine != null) {
        final more = await _examine(node.fen, intents, lines, examine, extractor, onExamine);
        if (cancel?.isCancelled ?? false) break;
        for (final (l, p) in more) {
          lines.add(l);
          profiles.add(p);
        }
      }
      final eligible = profiles.where((p) => HeuristicRanker.allowed(intents, p)).toList();
      final best = HeuristicRanker.rank(intents, eligible).firstOrNull;
      if (best == null || best.score < minScore || best.matched.isEmpty) continue;
      // Merely avoiding a sacrifice does not answer "a fork without sacrifices".
      if (intents.any((i) => !i.negated) && !best.matched.any((i) => !i.negated)) continue;
      final profile = profiles.firstWhere((p) => p.lineId == best.lineId);
      found.add(
        GameMoment(
          position: node,
          played: node.next,
          line: lines.firstWhere((l) => l.lineId == best.lineId),
          profile: profile,
          score: best.score,
          matched: best.matched,
        ),
      );
      onFound?.call(i, found.last);
    }
    onProgress?.call(positions.length, positions.length);
    // The same idea is usually available for a few moves in a row: keep
    // the strongest moment of each stretch.
    found.sort((a, b) => b.score.compareTo(a.score));
    final out = <GameMoment>[];
    for (final m in found) {
      final near = out.indexWhere((o) => (o.position.ply - m.position.ply).abs() <= 2);
      if (near >= 0) {
        out[near] = out[near].withMerged([m.moveLabel]);
        continue;
      }
      if (out.length >= maxResults) continue;
      out.add(m);
    }
    return out;
  }

  Future<List<(ValidatedLine, LineProfile)>> _examine(
    String fen,
    List<QueryIntent> intents,
    List<ValidatedLine> lines,
    Future<AnalysisResult?> Function(String fen, List<String> uci) examine,
    PositionFeatureExtractor extractor,
    void Function(List<String> san)? onExamine,
  ) async {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final cands = CandidateSelector.select(
      intents: intents,
      moves: MoveFactsAnalyzer.all(pos),
      exclude: {for (final l in lines) l.uci.first},
      limit: examineLimit,
      engineSlots: 0,
    );
    if (cands.isEmpty) return const [];
    onExamine?.call([for (final c in cands) c.san]);
    final r = await examine(fen, [for (final c in cands) c.uci]);
    if (r == null || r.cancelled || r.lines.isEmpty) return const [];
    final best = lines.first;
    final out = <(ValidatedLine, LineProfile)>[];
    for (final v in LineValidator.validateAll(startFen: r.fen, lines: r.lines)) {
      if (v.uci.isEmpty) continue;
      final line = v.copyWith(lineId: 100 + v.lineId);
      final p = extractor.extract(line, bestScore: best.score, rank: lines.length + out.length + 1);
      if (p.evalLossCp > maxLossCp) continue;
      out.add((line, p));
    }
    return out;
  }
}
