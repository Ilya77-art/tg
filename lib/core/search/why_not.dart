import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';

import '../cancel_token.dart';
import '../chess/game_tree.dart';
import '../chess/line_validator.dart';
import '../engine/engine_models.dart';
import '../features/position_delta.dart';
import '../features/position_feature_extractor.dart';
import '../features/position_features.dart';
import '../human/practical.dart' show Discovery;
import '../neural/maia.dart';
import 'targeted_search.dart' show EngineAnalyse;

enum WhyNotVerdict {
  /// The best move, or as good.
  best,

  /// Within half a pawn: playable.
  fine,
  inaccuracy,
  mistake,
  blunder;

  String get label => switch (this) {
    best => 'лучший ход',
    fine => 'играбельно',
    inaccuracy => 'неточность',
    mistake => 'ошибка',
    blunder => 'грубая ошибка',
  };

  /// «?!», «?», «??» or empty.
  String get glyph => switch (this) {
    inaccuracy => '?!',
    mistake => '?',
    blunder => '??',
    _ => '',
  };

  static WhyNotVerdict of(int lossCp) => lossCp <= 10
      ? best
      : lossCp < 50
      ? fine
      : lossCp < 100
      ? inaccuracy
      : lossCp < 250
      ? mistake
      : blunder;
}

/// One reason a move fails, in plain Russian, with the squares to show.
class WhyNotReason {
  const WhyNotReason(this.kind, this.text, {this.squares = const [], this.arrow});

  /// `mate`, `material`, `hanging`, `tactic`, `king`, `positional`, `only_reply`.
  final String kind;
  final String text;
  final List<Square> squares;

  /// The refuting move, as UCI, to draw.
  final String? arrow;

  Map<String, Object?> toJson() => {'kind': kind, 'text': text};
}

/// The answer to «А почему нельзя …?»: how much the move loses, the
/// refutation, and why — everything from the engine and the extractor.
class WhyNotResult {
  const WhyNotResult({
    required this.fen,
    required this.san,
    required this.uci,
    required this.line,
    required this.best,
    required this.lossCp,
    required this.verdict,
    required this.reasons,
    required this.delta,
    this.profile,
    this.replySharpness,
    this.refutationDepth,
  });

  final String fen;

  /// The move asked about.
  final String san;
  final String uci;

  /// The move and the engine's refutation after it.
  final ValidatedLine line;

  /// The engine's best line in [fen].
  final ValidatedLine best;
  final int lossCp;
  final WhyNotVerdict verdict;
  final List<WhyNotReason> reasons;

  /// Start of [line] against its end.
  final PositionDelta delta;
  final LineProfile? profile;

  /// After the move: how forcing the refutation is.
  final Sharpness? replySharpness;

  /// The depth from which Stockfish's refutation stayed its choice: how
  /// hard the punishment is to find.
  final int? refutationDepth;

  /// «Опровержение видно с глубины 18 — трудно найти.»
  String? get refutationDepthText {
    final d = refutationDepth;
    if (d == null || isBest || verdict.index < WhyNotVerdict.inaccuracy.index) return null;
    return 'Опровержение ${Discovery.text(d)}.';
  }

  bool get isBest => verdict == WhyNotVerdict.best;

  /// «12. f4» — the move with its number.
  String get moveLabel => '${SanFormatter.moveLabel(fen, 0)} $san';

  String get bestSan => best.san.isEmpty ? '' : best.san.first;

  /// «12. f4? — ошибка: хуже 12. Nf3 на 1,8», «3... Nf6?? — грубая ошибка: мат в 1».
  String get headline {
    if (isBest) return '$moveLabel — лучший ход';
    final white = fen.split(' ')[1] == 'w';
    final mated = line.score.mate;
    if (mated != null && (white ? mated < 0 : mated > 0)) {
      return '$moveLabel${verdict.glyph} — ${verdict.label}: мат в ${mated.abs()}';
    }
    final mating = best.score.mate;
    if (mating != null && (white ? mating > 0 : mating < 0) && line.score.mate == null) {
      return '$moveLabel${verdict.glyph} — ${verdict.label}: упущен мат в ${mating.abs()} (${SanFormatter.moveLabel(fen, 0)} $bestSan)';
    }
    final pawns = pawnsText(lossCp);
    return '$moveLabel${verdict.glyph} — ${verdict.label}: хуже ${SanFormatter.moveLabel(fen, 0)} $bestSan на $pawns';
  }

  /// «мат в 1», «упущен мат в 2», «хуже на 1,8»; empty for the best move.
  String get lossText {
    if (isBest) return '';
    final white = fen.split(' ')[1] == 'w';
    final mated = line.score.mate;
    if (mated != null && (white ? mated < 0 : mated > 0)) return 'мат в ${mated.abs()}';
    final mating = best.score.mate;
    if (mating != null && (white ? mating > 0 : mating < 0) && line.score.mate == null) {
      return 'упущен мат в ${mating.abs()}';
    }
    return 'хуже на ${pawnsText(lossCp)}';
  }

  /// The refutation as text: «12... Qh4+ 13. g3 Qxe4».
  String get refutation => line.san.length < 2 ? '' : SanFormatter.format(line.fens.first, line.san.sublist(1));

  Map<String, Object?> toJson() => {
    'move': moveLabel,
    'verdict': verdict.name,
    'loss_cp': lossCp,
    'best': SanFormatter.format(fen, best.san),
    'refutation': refutation,
    'reasons': [for (final r in reasons) r.toJson()],
    'delta': delta.toJson(),
    if (refutationDepth != null) 'refutation_depth': refutationDepth,
  };
}

/// «А почему нельзя …?»: the user names a move, Stockfish refutes it (the
/// move forced with `searchmoves`), and the extractor says exactly why it
/// fails: mate, lost material and the tactic that wins it, the king, or
/// what it spoils in the structure.
class WhyNotService {
  WhyNotService({required this.analyse, required this.config, this.extractor = const PositionFeatureExtractor()});

  final EngineAnalyse analyse;
  final EngineConfig config;
  final PositionFeatureExtractor extractor;

  /// Russian piece letters (Кр, Ф, Л, С, К) and zeros in castling are
  /// accepted; UCI too.
  static String? parseMove(String fen, String text) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    var t = text.trim().replaceAll(RegExp(r'[?!]+$'), '').replaceAll('0-0-0', 'O-O-O').replaceAll('0-0', 'O-O');
    t = t.replaceFirst(RegExp(r'^\d+\.+\s*'), '');
    if (t.startsWith('Кр')) t = 'K${t.substring(2)}';
    const ru = {'Ф': 'Q', 'Л': 'R', 'С': 'B', 'К': 'N'};
    if (t.isNotEmpty && ru.containsKey(t[0])) t = '${ru[t[0]]}${t.substring(1)}';
    // Cyrillic look-alikes in squares: «е4», «с5», «а6».
    t = t.replaceAllMapped(RegExp(r'[асе]'), (m) => const {'а': 'a', 'с': 'c', 'е': 'e'}[m[0]]!);
    final uci = RegExp(r'^[a-h][1-8][a-h][1-8][qrbn]?$');
    if (uci.hasMatch(t)) {
      final m = Move.parse(t);
      return m != null && pos.isLegal(m) ? t : null;
    }
    if (t.isEmpty) return null;
    try {
      final m = pos.parseSan(t) ?? pos.parseSan('$t+') ?? pos.parseSan('$t#');
      return m?.uci;
    } on Object {
      return null;
    }
  }

  Future<WhyNotResult> explain(
    String fen,
    String asked, {
    List<EngineLine>? bestLines,
    CancelToken? cancel,
    bool measureReply = true,
  }) async {
    // Castling as engines write it (e1g1): Stockfish ignores e1h1 in searchmoves.
    final uci = engineUci(fen, asked);
    final cfg = config.copyWith(depth: config.depth == null ? null : math.min(config.depth!, 20));
    // 1. The best line: reuse the engine lines of the position if there are.
    var bestEngine = bestLines?.isNotEmpty == true
        ? (bestLines!..sort((a, b) => a.multipv.compareTo(b.multipv))).first
        : null;
    if (bestEngine == null) {
      final r = await analyse(fen, cfg.copyWith(multiPv: 1, searchMoves: const []), cancel: cancel);
      if (r.lines.isEmpty) throw StateError('Движок не дал оценку позиции');
      bestEngine = r.lines.first;
    }
    final best = LineValidator.validate(startFen: fen, line: bestEngine.copyWith(multipv: 1));

    // 2. The move itself, forced with searchmoves: its evaluation and the refutation.
    EngineLine? own;
    if (bestEngine.pvUci.isNotEmpty && bestEngine.pvUci.first == uci) {
      own = bestEngine;
    } else {
      for (final l in bestLines ?? const <EngineLine>[]) {
        if (l.pvUci.isNotEmpty && l.pvUci.first == uci && l.depth >= (cfg.depth ?? 12) - 2) own = l;
      }
      own ??= (await analyse(fen, cfg.copyWith(multiPv: 1, searchMoves: [uci]), cancel: cancel)).lines.firstOrNull;
    }
    if (own == null) throw StateError('Движок не оценил ход');
    final line = LineValidator.validate(startFen: fen, line: own.copyWith(multipv: 2));

    final white = fen.split(' ')[1] == 'w';
    final bestCp = best.score.pov(white: white).sortValue.clamp(-10000, 10000);
    final ownCp = own.score.pov(white: white).sortValue.clamp(-10000, 10000);
    final loss = math.max(0, bestCp - ownCp);
    final verdict = uci == (best.uci.isEmpty ? null : best.uci.first) ? WhyNotVerdict.best : WhyNotVerdict.of(loss);

    // 3. After the move: is the refutation the only reply?
    Sharpness? sharp;
    int? refutationDepth;
    if (measureReply && verdict.index >= WhyNotVerdict.inaccuracy.index && line.fens.isNotEmpty) {
      final after = line.fens.first;
      final r = await analyse(
        after,
        cfg.copyWith(multiPv: 2, searchMoves: const [], depth: cfg.depth == null ? null : math.max(10, cfg.depth! - 2)),
        cancel: cancel,
      );
      sharp = Sharpness.fromLines(after, r.lines, san: (u) => _san(after, u));
      // How deep the engine had to look to settle on the refutation.
      if (line.uci.length > 1 && r.lines.firstOrNull?.pvUci.firstOrNull == line.uci[1]) {
        refutationDepth = r.bestSince;
      }
    }

    final profiles = extractor.extractAll([best, line]);
    final pBest = profiles.firstWhere((p) => p.lineId == best.lineId);
    final pOwn = profiles.firstWhere((p) => p.lineId == line.lineId);
    final delta = (pOwn.delta ?? PositionDelta.compute(fen, line.endFen)).withEngine(
      scoreBefore: best.score,
      scoreAfter: own.score,
      sharpness: sharp,
    );
    return WhyNotResult(
      fen: fen,
      san: line.san.isEmpty ? uci : line.san.first,
      uci: uci,
      line: line,
      best: best,
      lossCp: loss,
      verdict: verdict,
      reasons: verdict.index <= WhyNotVerdict.fine.index
          ? const []
          : reasons(fen: fen, line: line, own: pOwn, best: pBest, sharpness: sharp),
      delta: delta,
      profile: pOwn,
      replySharpness: sharp,
      refutationDepth: refutationDepth,
    );
  }

  static String _san(String fen, String uci) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    final m = Move.parse(uci);
    if (m == null || !pos.isLegal(m)) return uci;
    return pos.makeSan(m).$2;
  }

  /// Why [line] (the move and its refutation) is worse than [best]; most
  /// important reason first.
  static List<WhyNotReason> reasons({
    required String fen,
    required ValidatedLine line,
    required LineProfile own,
    required LineProfile best,
    Sharpness? sharpness,
  }) {
    final out = <WhyNotReason>[];
    final start = Chess.fromSetup(Setup.parseFen(fen));
    final mover = start.turn;
    final white = mover == Side.white;
    final who = white ? 'белых' : 'чёрных';
    final them = white ? 'Чёрные' : 'Белые';
    final reply = line.uci.length > 1 ? line.uci[1] : null;
    final refutation = line.san.length < 2
        ? ''
        : SanFormatter.format(line.fens.first, line.san.sublist(1, math.min(line.san.length, 6)));

    // Mate.
    final m = line.score.mate;
    if (m != null && (white ? m < 0 : m > 0)) {
      // Nothing else matters.
      return [WhyNotReason('mate', '$them ставят мат в ${m.abs()} ${_moves(m.abs())}: $refutation.', arrow: reply)];
    }

    // The moved piece simply hangs.
    final mv = Move.parse(line.uci.first);
    if (mv is NormalMove && line.fens.isNotEmpty) {
      final after = Chess.fromSetup(Setup.parseFen(line.fens.first));
      final role = after.board.roleAt(mv.to);
      if (role != null && role != Role.pawn && role != Role.king) {
        final see = PositionFeatureExtractor.staticExchange(after.board, mv.to, after.turn);
        if (see >= 2 && reply != null && reply.substring(2, 4) == mv.to.name) {
          out.add(
            WhyNotReason(
              'hanging',
              '${_roleNom[role]} на ${mv.to.name} остаётся под боем и теряется: $refutation.',
              squares: [mv.to],
              arrow: reply,
            ),
          );
        }
      }
    }

    // Another piece is taken: it was already attacked and the move did
    // nothing about it, or the move took away its defence.
    final rm = reply == null ? null : Move.parse(reply);
    if (out.isEmpty && rm is NormalMove && line.fens.isNotEmpty && (mv is! NormalMove || rm.to != mv.to)) {
      final after = Chess.fromSetup(Setup.parseFen(line.fens.first));
      final role = after.board.roleAt(rm.to);
      if (role != null &&
          role != Role.king &&
          after.board.pieceAt(rm.to)?.color == mover &&
          start.board.roleAt(rm.to) == role &&
          start.board.pieceAt(rm.to)?.color == mover &&
          PositionFeatureExtractor.staticExchange(after.board, rm.to, after.turn) >= 2) {
        final before = PositionFeatureExtractor.staticExchange(start.board, rm.to, mover.opposite);
        final takes = SanFormatter.format(line.fens.first, [line.san[1]]);
        out.add(
          before >= 2
              ? WhyNotReason(
                  'unguarded',
                  'Ход оставляет ${_roleAcc[role]} на ${rm.to.name} под ударом: $takes.',
                  squares: [rm.to],
                  arrow: reply,
                )
              : WhyNotReason(
                  'undefended',
                  'Ход снимает защиту с ${_roleGen[role]} на ${rm.to.name}: $takes.',
                  squares: [rm.to],
                  arrow: reply,
                ),
        );
      }
    }
    final primary = out.isNotEmpty;

    // Material against the best line, settled at the end.
    final sign = white ? 1 : -1;
    final matLoss = sign * (best.material.balanceEnd - own.material.balanceEnd);
    if (matLoss >= 1 && !primary) {
      final what = _lostMaterial(
        Setup.parseFen(line.endFen).board,
        Setup.parseFen(_endOf(best, fen)).board,
        mover,
        settled: matLoss,
      );
      out.add(
        WhyNotReason(
          'material',
          'Теряется ${what ?? '$matLoss ${_pawnsWord(matLoss)}'} по сравнению с лучшим вариантом: $refutation.',
          arrow: reply,
        ),
      );
    }

    // The tactic the opponent uses.
    for (final t in own.tactics.markers) {
      // Only the opponent's blows early in the refutation explain the move;
      // after a piece is lost, only those right away.
      if (t.byWhite == white || t.ply == null || t.ply! > (primary ? 3 : 5)) continue;
      final text = switch (t.type) {
        'fork' => 'Вилка: ${t.text}.',
        'pin' => 'Связка: ${t.text}.',
        'discovered_check' => 'Вскрытый шах: ${t.text}.',
        'discovered_attack' => 'Вскрытое нападение: ${t.text}.',
        'double_check' || 'skewer' || 'trapped' => '${t.text}.',
        'promotion' => 'Пешка соперника проходит в ферзи.',
        _ => null,
      };
      if (text != null) out.add(WhyNotReason('tactic', text, arrow: reply));
      if (out.where((r) => r.kind == 'tactic').length >= 2) break;
    }

    // The own king.
    final k = own.king(white), kb = best.king(white);
    if (k.checksReceived >= 2 && k.checksReceived > kb.checksReceived) {
      out.add(
        WhyNotReason('king', 'Король $who попадает под шахи (${k.checksReceived}) и раскрывается.', arrow: reply),
      );
    } else if (k.exposure >= kb.exposure + 3) {
      out.add(WhyNotReason('king', 'Король $who остаётся без укрытия (опасность ${kb.exposure} → ${k.exposure}).'));
    }

    // What the move spoils in the structure, that the best line does not.
    final mine = own.delta?.structuralSentences() ?? const <String>[];
    final theirs = best.delta?.structuralSentences().toSet() ?? const <String>{};
    final squares = [
      for (final ks in own.delta?.keySquares ?? const <KeySquare>[])
        if (!(best.delta?.keySquares.any((b) => b.square == ks.square && b.kind == ks.kind) ?? false)) ks.square,
    ];
    for (final s in mine.where((x) => !theirs.contains(x)).take(out.isEmpty ? 3 : (primary ? 0 : 2))) {
      out.add(WhyNotReason('positional', s, squares: squares));
    }

    // The refutation is the only good reply: easy to miss, but it exists.
    final obvious = primary;
    if (sharpness != null && sharpness.onlyMove && sharpness.bestSan != null && !obvious) {
      final gap = pawnsText(sharpness.gapCp.clamp(0, 1500));
      out.add(
        WhyNotReason(
          'only_reply',
          'Опровержение единственное — ${sharpness.bestSan}: другие ответы хуже на $gap.',
          arrow: reply,
        ),
      );
    }

    if (out.isEmpty) {
      out.add(
        WhyNotReason(
          'eval',
          line.san.length > 1
              ? 'Явной тактики нет: после $refutation позиция просто хуже, чем после ${best.sanList.first}.'
              : 'Позиция после хода хуже, чем после ${best.sanList.first}.',
          arrow: reply,
        ),
      );
    }
    return out;
  }

  static String _endOf(LineProfile p, String fen) {
    Position pos = Chess.fromSetup(Setup.parseFen(fen));
    for (final u in p.uci) {
      pos = pos.play(Move.parse(u)!);
    }
    return pos.fen;
  }

  static const _roleNom = {Role.knight: 'Конь', Role.bishop: 'Слон', Role.rook: 'Ладья', Role.queen: 'Ферзь'};

  /// «коня», «ладью» — what a move leaves under attack.
  static const _roleAcc = {
    Role.pawn: 'пешку',
    Role.knight: 'коня',
    Role.bishop: 'слона',
    Role.rook: 'ладью',
    Role.queen: 'ферзя',
  };

  /// «с коня», «с ладьи».
  static const _roleGen = {
    Role.pawn: 'пешки',
    Role.knight: 'коня',
    Role.bishop: 'слона',
    Role.rook: 'ладьи',
    Role.queen: 'ферзя',
  };
  static const _roleName = {
    Role.pawn: 'пешка',
    Role.knight: 'конь',
    Role.bishop: 'слон',
    Role.rook: 'ладья',
    Role.queen: 'ферзь',
  };

  static String _moves(int n) => n % 10 == 1 && n % 100 != 11
      ? 'ход'
      : (n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14) ? 'хода' : 'ходов');
  static String _pawnsWord(int n) => n % 10 == 1 && n % 100 != 11
      ? 'пешка'
      : (n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14) ? 'пешки' : 'пешек');

  /// «конь», «качество», «две пешки» — what [mover] has less of at the end
  /// of its line than at the end of the best one, net of what the
  /// opponent lost.
  /// Null when the boards disagree with the [settled] count (the line
  /// ends in the middle of an exchange).
  static String? _lostMaterial(Board own, Board best, Side mover, {required int settled}) {
    final net = <Role, int>{};
    for (final r in const [Role.queen, Role.rook, Role.bishop, Role.knight, Role.pawn]) {
      final dm = own.piecesOf(mover, r).size - best.piecesOf(mover, r).size;
      final dopp = own.piecesOf(mover.opposite, r).size - best.piecesOf(mover.opposite, r).size;
      final n = dm - dopp;
      if (n != 0) net[r] = n;
    }
    final lost = [
      for (final e in net.entries)
        if (e.value < 0) e.key,
    ];
    final gained = [
      for (final e in net.entries)
        if (e.value > 0) e.key,
    ];
    if (lost.isEmpty) return null;
    var value = 0;
    net.forEach((r, n) => value -= n * roleValue(r));
    if ((value - settled).abs() > 1) return null;
    if (lost.length == 1 &&
        lost.first == Role.rook &&
        gained.length == 1 &&
        (gained.first == Role.bishop || gained.first == Role.knight)) {
      return 'качество';
    }
    final main = lost.first;
    if (main == Role.pawn) {
      final n = -net[Role.pawn]!;
      return n == 1 ? 'пешка' : '$n ${_pawnsWord(n)}';
    }
    return _roleName[main];
  }
}

/// Centipawns as pawns with a decimal comma, rounded half up: 205 → «2,1».
String pawnsText(int cp) => ((cp / 10).round() / 10).toStringAsFixed(1).replaceAll('.', ',');

/// How people of one rating treat the move asked about and its refutation,
/// from the Maia network.
class WhyNotHuman {
  const WhyNotHuman({
    required this.rating,
    required this.move,
    required this.played,
    this.popular,
    this.popularP = 0,
    this.refutation,
    this.refutationP,
  });

  final int rating;

  /// «6. Bb5» and how often people play it.
  final String move;
  final double played;

  /// What people play most often instead («6. O-O»); null when it is [move].
  final String? popular;
  final double popularP;

  /// The refutation's first move («6... Qg5») and how often people find it.
  final String? refutation;
  final double? refutationP;

  static WhyNotHuman? from(WhyNotResult r, HumanMoves? before, HumanMoves? after) {
    if (before == null || before.fen != r.fen) return null;
    final top = before.top;
    final label = SanFormatter.moveLabel(r.fen, 0);
    String? refutation;
    double? refutationP;
    if (!r.isBest && after != null && r.line.uci.length > 1 && r.line.san.length > 1) {
      refutation = '${SanFormatter.moveLabel(r.fen, 1)} ${r.line.san[1]}';
      refutationP = after.probabilityOf(r.line.uci[1]);
    }
    final same = top == null || top.$1 == r.uci || before.rankOf(r.uci) == 1;
    return WhyNotHuman(
      rating: before.level.rating,
      move: r.moveLabel,
      played: before.probabilityOf(r.uci),
      popular: same ? null : '$label ${top.$2}',
      popularP: top?.$3 ?? 0,
      refutation: refutation,
      refutationP: refutationP,
    );
  }

  String get _who => 'Люди ~$rating';

  /// «Люди ~1500 играют 6. Bb5 в 4 % случаев; чаще — 6. O-O (41 %).»
  String get playedText {
    if (popular == null) return '$_who чаще всего играют именно $move (${humanPercent(played)}).';
    final instead = 'чаще — $popular (${humanPercent(popularP)})';
    if (played < 0.01) return '$_who почти не играют $move; $instead.';
    return '$_who играют $move в ${humanPercent(played)} случаев; $instead.';
  }

  /// «Опровержение 6... Qg5 люди ~1500 находят лишь в 12 % случаев: на практике ход может пройти.»
  String? get refutationText {
    final p = refutationP;
    if (refutation == null || p == null) return null;
    final who = 'люди ~$rating';
    final found = 'Опровержение $refutation $who находят';
    if (p < 0.2) return '$found лишь в ${humanPercent(p)} случаев: на практике ход может пройти.';
    if (p >= 0.6) return '$found в ${humanPercent(p)} случаев: соперник почти наверняка ответит так.';
    return 'Опровержение $refutation $who находят в ${humanPercent(p)} случаев.';
  }

  Map<String, Object?> toJson() => {
    'rating': rating,
    'played': double.parse(played.toStringAsFixed(3)),
    if (popular != null) 'popular': popular,
    if (refutationP != null) 'refutation_found': double.parse(refutationP!.toStringAsFixed(3)),
  };
}

/// [uci] as UCI engines write it: castling is the king's two-square move.
String engineUci(String fen, String uci) {
  final m = Move.parse(uci);
  if (m == null) return uci;
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  return pos.isLegal(m) ? GameTree.standardUci(pos, m) : uci;
}
