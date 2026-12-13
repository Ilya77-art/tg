import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../chess/line_validator.dart';
import '../chess/openings.dart' show OpeningName;
import '../engine/engine_models.dart';
import '../features/position_feature_extractor.dart';
import '../human/practical.dart';
import '../masters/lichess_masters.dart';
import '../neural/maia.dart';
import '../plans/plan_comparer.dart';
import '../search/targeted_search.dart' show EngineAnalyse;
import '../search/why_not.dart' show pawnsText;

/// How often a move was played in a database.
class MoveStats {
  const MoveStats({required this.games, required this.total});

  /// Games with the move.
  final int games;

  /// Games that reached the position.
  final int total;

  double get share => total == 0 ? 0 : games / total;

  Map<String, Object?> toJson() => {'games': games, 'total': total};
}

/// A reply people of the chosen rating make, and what it costs them.
class HumanReply {
  const HumanReply({required this.uci, required this.label, required this.p, required this.lossCp, this.punish});

  final String uci;

  /// «7... Bd6».
  final String label;

  /// How often people of the rating play it (Maia).
  final double p;

  /// Against the opponent's best reply, in centipawns (Stockfish).
  final int lossCp;

  /// The answer that punishes it: «8. Qh5».
  final String? punish;

  bool get mistake => lossCp >= 100;

  Map<String, Object?> toJson() => {
    'move': label,
    'p': double.parse(p.toStringAsFixed(3)),
    'loss_cp': lossCp,
    if (punish != null) 'punish': punish,
  };
}

enum NoveltyRisk {
  low('риск низкий'),
  medium('риск средний'),
  high('риск высокий');

  const NoveltyRisk(this.label);
  final String label;
}

/// A sound move that is rare in practice, with what it sets for people.
class Novelty {
  const Novelty({
    required this.uci,
    required this.label,
    required this.line,
    required this.lossCp,
    required this.title,
    required this.idea,
    required this.risk,
    required this.score,
    this.masters,
    this.lichess,
    this.lichessRatings,
    this.replies = const [],
    this.poison = 0,
    this.trapChance = 0,
    this.humanRating,
    this.practical,
  });

  final String uci;

  /// «7. h4».
  final String label;

  /// Stockfish's line after the move.
  final ValidatedLine line;

  /// Against the engine's best move, for the side to move.
  final int lossCp;

  /// The idea, named from what the line does.
  final String title;
  final String idea;
  final NoveltyRisk risk;

  /// For ranking: rarity and poison against the evaluation.
  final double score;

  final MoveStats? masters;
  final MoveStats? lichess;

  /// «1600–1800»: the rating band of [lichess].
  final String? lichessRatings;

  /// The opponent's likely replies (Maia), each checked by Stockfish.
  final List<HumanReply> replies;

  /// Centipawns the opponent is expected to give back with a human reply.
  final double poison;

  /// Share of human replies that lose a pawn or more.
  final double trapChance;
  final int? humanRating;

  /// What the move scores against people of [humanRating] against what it
  /// scores against the best reply, and how deep that reply hides.
  final Practical? practical;

  /// Never played by masters in a position they know well.
  bool get theoretical => masters != null && masters!.games == 0 && masters!.total >= 20;

  /// «Новинка», «Редкий ход», «Побочный ход», «Главный ход».
  String get kind {
    final share = (masters ?? lichess)?.share;
    if (theoretical) return 'Новинка';
    if (share == null) return 'Ход';
    if (share < 0.05) return 'Редкий ход';
    if (share < 0.2) return 'Побочный ход';
    return 'Главный ход';
  }

  /// «Мастера: 0 партий из 1 234. Lichess 1600–1800: 0,4 % (12 из 3 101).»
  String get rarityText {
    final parts = <String>[];
    final m = masters;
    if (m != null) {
      parts.add(
        m.games == 0
            ? 'Мастера: ни одной партии из ${_count(m.total)}.'
            : 'Мастера: ${_count(m.games)} ${_games(m.games)} из ${_count(m.total)} (${_percent(m.share)}).',
      );
    }
    final l = lichess;
    if (l != null) {
      final band = lichessRatings == null ? 'Lichess' : 'Lichess $lichessRatings';
      parts.add(
        l.games == 0
            ? '$band: не играли (из ${_count(l.total)}).'
            : '$band: ${_percent(l.share)} (${_count(l.games)} из ${_count(l.total)}).',
      );
    }
    return parts.isEmpty ? 'Нет данных баз партий.' : parts.join(' ');
  }

  /// The likeliest human mistake: «Ловушка: люди ~1500 отвечают 7... Bd6? в 31 % случаев — 8. Qh5! и выигрыш 2,1.»
  String? get trapText {
    final mistakes = [
      for (final r in replies)
        if (r.mistake) r,
    ]..sort((a, b) => b.p.compareTo(a.p));
    final r = mistakes.firstOrNull;
    if (r == null) return null;
    final glyph = r.lossCp >= 250 ? '??' : '?';
    final punish = r.punish == null ? '' : ' — ${r.punish}! и перевес ${pawnsText(r.lossCp)}';
    return 'Ловушка: люди ~$humanRating отвечают ${r.label}$glyph в ${humanPercent(r.p)} случаев$punish.';
  }

  Map<String, Object?> toJson() => {
    'move': label,
    'kind': kind,
    'line': SanFormatter.format(line.startFen, line.san),
    'eval': line.score.format(),
    'loss_cp': lossCp,
    'idea': title,
    'risk': risk.name,
    if (masters != null) 'masters': masters!.toJson(),
    if (lichess != null) 'lichess': lichess!.toJson(),
    if (replies.isNotEmpty) 'human_replies': [for (final r in replies) r.toJson()],
    'poison_cp': poison.round(),
    'trap_chance': double.parse(trapChance.toStringAsFixed(3)),
    if (practical != null) 'vs_humans': practical!.toJson(),
  };

  static String _count(int n) {
    final s = '$n';
    final b = StringBuffer();
    for (var i = 0; i < s.length; i++) {
      if (i > 0 && (s.length - i) % 3 == 0) b.write(' ');
      b.write(s[i]);
    }
    return b.toString();
  }

  static String _percent(double share) {
    final v = share * 100;
    if (v > 0 && v < 1) return '${v.toStringAsFixed(1).replaceAll('.', ',')} %';
    return '${v.round()} %';
  }

  static String _games(int n) {
    final m10 = n % 10, m100 = n % 100;
    if (m10 == 1 && m100 != 11) return 'партия';
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return 'партии';
    return 'партий';
  }
}

class NoveltyHunt {
  const NoveltyHunt({required this.fen, required this.novelties, this.notes = const [], this.opening});

  final String fen;

  /// Best first.
  final List<Novelty> novelties;

  /// What could not be checked: «База мастеров недоступна: …».
  final List<String> notes;
  final OpeningName? opening;

  bool get white => fen.split(' ')[1] == 'w';

  Map<String, Object?> toJson() => {
    'side_to_move': white ? 'white' : 'black',
    if (opening != null) 'opening': '${opening!.eco} ${opening!.name}',
    'novelties': [for (final n in novelties) n.toJson()],
    if (notes.isNotEmpty) 'notes': notes,
  };
}

/// What was found for one sound move before the game databases answer.
class _Draft {
  const _Draft(this.engine, this.line, this.human, this.practical);

  final EngineLine engine;
  final ValidatedLine line;
  final HumanMoves? human;
  final Practical? practical;
}

/// Looks for opening novelties: moves Stockfish holds sound (within
/// [maxLossCp] of the best), that are rare in the masters' and lichess
/// games, and that set problems people of the chosen rating often get
/// wrong (Maia predicts their replies, Stockfish measures them).
class NoveltyHunter {
  NoveltyHunter({
    required this.analyse,
    required this.config,
    this.extractor = const PositionFeatureExtractor(),
    this.masters,
    this.lichess,
    this.lichessRatings,
    this.human,
    this.candidates = 6,
    this.maxLossCp = 40,
    this.replies = 4,
    this.shown = 4,
  });

  final EngineAnalyse analyse;
  final EngineConfig config;
  final PositionFeatureExtractor extractor;

  /// Masters' games in a position (null: not asked).
  final Future<MastersPosition> Function(String fen)? masters;

  /// lichess games of the rating band in a position.
  final Future<MastersPosition> Function(String fen)? lichess;
  final String? lichessRatings;

  /// The moves people play (Maia), from the game so far.
  final Future<HumanMoves?> Function(List<String> fens)? human;

  final int candidates;
  final int maxLossCp;
  final int replies;
  final int shown;

  static const steps = ['Кандидаты', 'Базы партий', 'Ответы людей', 'Новинки'];

  Future<NoveltyHunt> hunt(
    String fen, {
    List<String>? history,
    List<EngineLine>? lines,
    CancelToken? cancel,
    void Function(double fraction, String stage)? onProgress,
  }) async {
    final fens = [...?history];
    if (fens.isEmpty || fens.last != fen) fens.add(fen);
    final white = fen.split(' ')[1] == 'w';
    final depth = math.min(config.depth ?? 18, 18);
    final cfg = config.copyWith(multiPv: candidates, searchMoves: const [], depth: depth);

    // 2. (Asked first.) How often each move was played: the game databases
    // answer over the network while Stockfish and Maia work.
    final mastersNotes = <String>[], lichessNotes = <String>[];
    final mastersLookup = _lookup(masters, fen, 'База мастеров', mastersNotes);
    final lichessLookup = _lookup(lichess, fen, 'База lichess', lichessNotes);

    // 1. Candidates: the engine's best moves, kept while sound.
    var engine = [...?lines]..sort((a, b) => a.multipv.compareTo(b.multipv));
    if (engine.length < math.min(4, candidates)) {
      onProgress?.call(0.05, 'Stockfish ищет корректные ходы');
      engine = [...(await analyse(fen, cfg, cancel: cancel)).lines]..sort((a, b) => a.multipv.compareTo(b.multipv));
    }
    if (engine.isEmpty) throw StateError('Движок не дал ходов');
    if (cancel?.isCancelled ?? false) throw StateError('Отменено');
    int pov(EngineScore s) => (white ? 1 : -1) * s.sortValue.clamp(-10000, 10000);
    final bestCp = pov(engine.first.score);
    final sound = [
      for (final l in engine)
        if (l.pvUci.isNotEmpty && bestCp - pov(l.score) <= maxLossCp) l,
    ];

    // 3. People's replies and what they cost. Maia gets every position at
    // once (it works in its own isolate): while Stockfish measures the
    // replies to one move, Maia predicts those to the next.
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final checkedLines = [
      for (final (i, l) in sound.indexed)
        LineValidator.validate(startFen: fen, line: l.copyWith(multipv: i + 1), maxPlies: 12),
    ];
    final predictions = [
      for (final line in checkedLines)
        if (human == null || line.san.isEmpty || line.fens.isEmpty)
          null
        else
          (human!.call([...fens, line.fens.first])..ignore()),
    ];
    final drafts = <_Draft>[];
    for (var i = 0; i < sound.length; i++) {
      if (cancel?.isCancelled ?? false) break;
      final l = sound[i];
      onProgress?.call(0.35 + 0.55 * i / sound.length, 'Проверяю ответы людей на ${_label(fen, l.pvUci.first)}');
      final line = checkedLines[i];
      if (line.san.isEmpty || line.fens.isEmpty) continue;
      final after = line.fens.first;
      final hm = await predictions[i];
      final practical = hm == null
          ? null
          : await PracticalScorer(analyse: analyse, replies: replies).score(
              after,
              hm,
              cfg.copyWith(depth: math.max(12, depth - 4)),
              bestReply: line.uci.length > 1 ? line.uci[1] : null,
              cancel: cancel,
            );
      drafts.add(_Draft(l, line, hm, practical));
    }

    onProgress?.call(0.92, 'Смотрю базы партий');
    final mastersPos = await mastersLookup;
    final lichessPos = await lichessLookup;
    final notes = [...mastersNotes, ...lichessNotes];
    final out = <Novelty>[];
    for (final _Draft(engine: l, :line, human: hm, :practical) in drafts) {
      final san = line.san.first;
      final checked = [
        for (final r in practical?.replies ?? const <PracticalReply>[])
          HumanReply(uci: r.uci, label: r.label, p: r.p, lossCp: r.lossCp, punish: r.punish),
      ];
      final poison = checked.fold<double>(0, (a, r) => a + r.p * math.min(r.lossCp, 300));
      final trap = checked.fold<double>(0, (a, r) => a + (r.mistake ? r.p : 0));
      final masterStats = mastersPos == null
          ? null
          : MoveStats(games: mastersPos.gamesWith(san), total: mastersPos.totalGames);
      final lichessStats = lichessPos == null
          ? null
          : MoveStats(games: lichessPos.gamesWith(san), total: lichessPos.totalGames);
      final loss = math.max(0, bestCp - pov(l.score));
      final profile = extractor.extractAll([line]).first;
      final plan = PlanComparer.plans(fen, [line], [profile]).firstOrNull;
      final risk = loss > 30 || plan?.risk == PlanRisk.high
          ? NoveltyRisk.high
          : loss <= 15 && plan?.risk != PlanRisk.medium
          ? NoveltyRisk.low
          : NoveltyRisk.medium;
      final rarity = _rarity(masterStats, lichessStats);
      final score = 0.5 * rarity + 0.5 * math.min(1, poison / 120) - 0.4 * loss / math.max(1, maxLossCp);
      out.add(
        Novelty(
          uci: line.uci.first,
          label: '${SanFormatter.moveLabel(fen, 0)} $san',
          line: line,
          lossCp: loss,
          title: plan?.title ?? 'Ход $san',
          idea: plan?.idea ?? '',
          risk: risk,
          score: score,
          masters: masterStats,
          lichess: lichessStats,
          lichessRatings: lichessRatings,
          replies: checked,
          poison: poison,
          trapChance: trap,
          humanRating: hm?.level.rating,
          practical: practical,
        ),
      );
    }
    if (pos.isGameOver) return NoveltyHunt(fen: fen, novelties: const [], notes: notes);
    onProgress?.call(0.95, 'Выбираю новинки');
    out.sort((a, b) => b.score.compareTo(a.score));
    return NoveltyHunt(
      fen: fen,
      novelties: out.take(shown).toList(),
      notes: notes,
      opening: mastersPos?.opening ?? lichessPos?.opening,
    );
  }

  /// 0..1: never played by masters is the most; unknown sits in between.
  static double _rarity(MoveStats? masters, MoveStats? lichess) {
    double of(MoveStats s) {
      final share = s.share;
      if (s.games == 0) return 1;
      if (share < 0.02) return 0.75;
      if (share < 0.08) return 0.45;
      if (share < 0.2) return 0.2;
      return 0;
    }

    if (masters != null && masters.total >= 20) return of(masters);
    if (lichess != null && lichess.total >= 50) return 0.8 * of(lichess);
    return 0.3;
  }

  static Future<MastersPosition?> _lookup(
    Future<MastersPosition> Function(String fen)? lookup,
    String fen,
    String name,
    List<String> notes,
  ) async {
    if (lookup == null) return null;
    try {
      return await lookup(fen);
    } on MastersException catch (e) {
      notes.add('$name недоступна: ${e.message}');
    } catch (e) {
      notes.add('$name недоступна: $e');
    }
    return null;
  }

  /// «8. Qh5» for [uci] in [fen].
  static String _label(String fen, String uci) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final m = Move.parse(uci);
    final san = m == null || !pos.isLegal(m) ? uci : pos.makeSan(m).$2;
    return '${SanFormatter.moveLabel(fen, 0)} $san';
  }
}
