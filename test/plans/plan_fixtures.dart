import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/plans/plan_comparer.dart';
import 'package:dartchess/dartchess.dart';

/// The position after [san] from the start.
String fenAfter(String san) {
  Position pos = Chess.initial;
  for (final s in san.split(RegExp(r'\s+')).where((w) => w.isNotEmpty && !RegExp(r'^\d+\.').hasMatch(w))) {
    pos = pos.play(pos.parseSan(s)!);
  }
  return pos.fen;
}

/// [san] from [fen] as UCI.
List<String> uciOf(String fen, String san) {
  Position pos = Chess.fromSetup(Setup.parseFen(fen));
  final out = <String>[];
  for (final s in san.split(RegExp(r'\s+')).where((w) => w.isNotEmpty && !RegExp(r'^\d+\.').hasMatch(w))) {
    final m = pos.parseSan(s)!;
    out.add(m.uci);
    pos = pos.play(m);
  }
  return out;
}

ValidatedLine line(String fen, int id, int cp, String san) => LineValidator.validate(
  startFen: fen,
  line: EngineLine(multipv: id, depth: 20, score: EngineScore.cp(cp), pvUci: uciOf(fen, san)),
);

List<Plan> plansOf(String fen, List<ValidatedLine> lines) =>
    PlanComparer.plans(fen, lines, const PositionFeatureExtractor().extractAll(lines));

/// Ruy Lopez, Breyer: White to move after 10... Nbd7.
final breyer = fenAfter(
  '1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Ba4 Nf6 5. O-O Be7 6. Re1 b5 7. Bb3 d6 8. c3 O-O 9. h3 Nb8 10. d4 Nbd7',
);

/// QGD Exchange, Carlsbad: White to move after 10... Nf8.
final carlsbad = fenAfter(
  '1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. cxd5 exd5 5. Bg5 Be7 6. e3 c6 7. Bd3 O-O 8. Qc2 Nbd7 9. Nf3 Re8 10. O-O Nf8',
);

/// Engine lines of [breyer] for a scripted engine: three plans.
List<String> breyerInfo() => [
  'info depth 20 multipv 1 score cp 25 wdl 150 800 50 pv ${uciOf(breyer, 'Nbd2 Bb7 Bc2 Re8 Nf1 Bf8 Ng3 g6 a4 c5 d5 c4').join(' ')}',
  'info depth 20 multipv 2 score cp 15 wdl 130 810 60 pv ${uciOf(breyer, 'a4 Bb7 Nbd2 c5 d5 c4 Bc2 Nc5 Nf1 Re8 Ng3 Bf8').join(' ')}',
  'info depth 20 multipv 3 score cp 5 wdl 110 820 70 pv ${uciOf(breyer, 'Bg5 Bb7 Nbd2 h6 Bh4 Re8 Bc2 Bf8 Nf1 g6 Ng3 Bg7').join(' ')}',
];
