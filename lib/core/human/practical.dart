import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../engine/win_rate.dart';
import '../neural/maia.dart';
import '../search/targeted_search.dart' show EngineAnalyse;
import '../search/why_not.dart' show engineUci;

/// How hard a move is to find, by the depth from which Stockfish's choice
/// stayed the same (its «discovery depth»).
enum Discovery {
  obvious('видно сразу'),
  calculation('нужен расчёт'),
  deep('трудно найти');

  const Discovery(this.label);
  final String label;

  /// Up to depth 8 a move shows at once; from 15 on it hides from people.
  static Discovery of(int depth) => depth <= 8
      ? obvious
      : depth <= 14
      ? calculation
      : deep;

  /// «видно с глубины 18 — трудно найти».
  static String text(int depth) => 'видно с глубины $depth — ${of(depth).label}';
}

/// One reply people of a rating make, with Stockfish's verdict on it.
class PracticalReply {
  const PracticalReply({
    required this.uci,
    required this.label,
    required this.p,
    required this.score,
    required this.expected,
    required this.lossCp,
    this.punish,
  });

  final String uci;

  /// «7... Bd6».
  final String label;

  /// How often people play it (Maia).
  final double p;

  /// Stockfish after the reply, White's point of view.
  final EngineScore score;

  /// The score the side that made the move expects after this reply, 0…1.
  final double expected;

  /// Against the best reply, for the replying side, in centipawns.
  final int lossCp;

  /// The answer that punishes it: «8. Qh5».
  final String? punish;

  bool get mistake => lossCp >= 100;
}

/// What a move scores in practice against people of a rating: their likely
/// replies (Maia) weighed by how often they play them, each one scored by
/// Stockfish, against what it scores when the opponent finds the best
/// reply.
class Practical {
  const Practical({
    required this.rating,
    required this.replies,
    required this.expected,
    required this.engineExpected,
    this.bestReply,
    this.bestReplyP,
    this.replyDepth,
  });

  final int rating;
  final List<PracticalReply> replies;

  /// The mover's expected score against people (replies weighed by how
  /// often they are played), 0…1.
  final double expected;

  /// The mover's expected score against the best reply, 0…1.
  final double engineExpected;

  /// «7... d5»: the reply Stockfish settles on.
  final String? bestReply;

  /// How often people find [bestReply] (Maia).
  final double? bestReplyP;

  /// The depth from which Stockfish's reply stayed the best: how hard it is
  /// to find.
  final int? replyDepth;

  /// How much people give away against the engine's reply, in points of
  /// score (0…1).
  double get gain => expected - engineExpected;

  /// Share of human replies covered.
  double get coverage => replies.fold(0.0, (a, r) => a + r.p);

  /// «64 %».
  static String percent(double v) => '${(v * 100).round()} %';

  /// «Против людей ~1500: 64 % очков (при лучшем ответе 55 %).»
  String get text {
    final engine = (engineExpected * 100).round() == (expected * 100).round()
        ? ''
        : ' (при лучшем ответе ${percent(engineExpected)})';
    return 'Против людей ~$rating: ${percent(expected)} очков$engine.';
  }

  /// «Правильный ответ 7... d5 видно с глубины 16 — трудно найти; люди ~1500
  /// находят его в 12 % случаев.» Only when it takes calculation and people
  /// mostly miss it.
  String? get depthText {
    final d = replyDepth, b = bestReply, p = bestReplyP;
    if (d == null || b == null || Discovery.of(d) == Discovery.obvious) return null;
    if (p != null && p >= 0.35) return null;
    final people = p == null ? '' : '; люди ~$rating находят его в ${humanPercent(p)} случаев';
    return 'Правильный ответ $b ${Discovery.text(d)}$people.';
  }

  Map<String, Object?> toJson() => {
    'rating': rating,
    'practical_score': double.parse(expected.toStringAsFixed(3)),
    'engine_score': double.parse(engineExpected.toStringAsFixed(3)),
    if (bestReply != null) 'best_reply': bestReply,
    if (replyDepth != null) 'best_reply_depth': replyDepth,
    if (bestReplyP != null) 'best_reply_found_by_people': double.parse(bestReplyP!.toStringAsFixed(3)),
  };
}

/// Scores a move against human replies: one Stockfish search restricted to
/// the likeliest replies and the engine's own (`searchmoves`).
class PracticalScorer {
  const PracticalScorer({required this.analyse, this.replies = 4, this.minP = 0.03});

  final EngineAnalyse analyse;

  /// Human replies to check, the likeliest first.
  final int replies;

  /// Rarer replies are left out.
  final double minP;

  /// [after]: the position after the move, the opponent to move; [hm]: the
  /// opponent's moves there; [bestReply]: the engine's reply, if known.
  Future<Practical?> score(
    String after,
    HumanMoves hm,
    EngineConfig cfg, {
    String? bestReply,
    CancelToken? cancel,
  }) async {
    final top = [
      for (final m in hm.moves.take(replies))
        if (m.$3 >= minP) m,
    ];
    if (top.isEmpty) return null;
    final asked = {for (final m in top) engineUci(after, m.$1): m};
    final best = bestReply == null ? null : engineUci(after, bestReply);
    final search = {?best, ...asked.keys}.toList();
    final r = await analyse(
      after,
      cfg.copyWith(multiPv: search.length, searchMoves: search),
      cancel: cancel,
    );
    final replierWhite = after.split(' ')[1] == 'w';
    int pov(EngineScore s) => (replierWhite ? 1 : -1) * s.sortValue.clamp(-10000, 10000);
    final byMove = {
      for (final l in r.lines)
        if (l.pvUci.isNotEmpty) l.pvUci.first: l,
    };
    if (byMove.isEmpty) return null;
    double moverExpected(EngineLine l) {
      final w = WinRateModel.expected(l.wdl ?? WinRateModel.ofFen(l.score, _play(after, l.pvUci.first)));
      return replierWhite ? 1 - w : w;
    }

    final top1 = byMove.values.reduce((a, b) => pov(b.score) > pov(a.score) ? b : a);
    final bestCp = pov(top1.score);
    final out = [
      for (final MapEntry(key: uci, value: m) in asked.entries)
        if (byMove[uci] case final l?)
          PracticalReply(
            uci: uci,
            label: '${SanFormatter.moveLabel(after, 0)} ${m.$2}',
            p: m.$3,
            score: l.score,
            expected: moverExpected(l),
            lossCp: math.max(0, bestCp - pov(l.score)),
            punish: l.pvUci.length > 1 ? _label(_play(after, uci), l.pvUci[1]) : null,
          ),
    ];
    if (out.isEmpty) return null;
    // The replies left out are taken to score like the checked ones.
    final mass = out.fold(0.0, (a, x) => a + x.p);
    final expected = out.fold(0.0, (a, x) => a + x.p * x.expected) / math.max(1e-9, mass);
    // The search's best move is the best reply only when it settled on it.
    final settled = r.lines.isNotEmpty && r.lines.first.pvUci.firstOrNull == top1.pvUci.first;
    return Practical(
      rating: hm.level.rating,
      replies: out,
      expected: expected,
      engineExpected: moverExpected(top1),
      bestReply: _label(after, top1.pvUci.first),
      bestReplyP: hm.probabilityOf(top1.pvUci.first),
      replyDepth: settled ? r.bestSince : null,
    );
  }

  static String _play(String fen, String uci) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final m = Move.parse(uci);
    return m == null || !pos.isLegal(m) ? fen : pos.play(m).fen;
  }

  /// «8. Qh5» for [uci] in [fen].
  static String _label(String fen, String uci) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final m = Move.parse(uci);
    final san = m == null || !pos.isLegal(m) ? uci : pos.makeSan(m).$2;
    return '${SanFormatter.moveLabel(fen, 0)} $san';
  }
}
