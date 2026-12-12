import 'package:dartchess/dartchess.dart';
import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/features/position_features.dart';

ValidatedLine vline(String fen, List<String> uci, {EngineScore score = const EngineScore.cp(0), int id = 1}) =>
    LineValidator.validate(
      startFen: fen,
      line: EngineLine(multipv: id, depth: 20, score: score, pvUci: uci),
    );

LineProfile profile(String fen, List<String> uci, {EngineScore score = const EngineScore.cp(0), int id = 1}) =>
    const PositionFeatureExtractor().extract(vline(fen, uci, score: score, id: id));

/// Converts a SAN move list (as Stockfish lines are shown to the user) into
/// UCI, so regression tests can be written straight from real engine output.
List<String> sanToUci(String fen, String sanMoves) {
  Position pos = Chess.fromSetup(Setup.parseFen(fen));
  final out = <String>[];
  for (final token in sanMoves.split(RegExp(r'\s+'))) {
    if (token.isEmpty || RegExp(r'^\d+\.+$').hasMatch(token)) continue;
    final move = pos.parseSan(token);
    if (move == null) throw ArgumentError('Illegal SAN "$token" in $sanMoves');
    out.add(move.uci);
    pos = pos.play(move);
  }
  return out;
}
