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
