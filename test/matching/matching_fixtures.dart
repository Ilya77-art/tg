import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/features/position_features.dart';

import '../features/feature_test_utils.dart';

/// Evans-gambit-like position (White to move) with three contrasting lines.
const evansFen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';

List<LineProfile> evansProfiles() => const PositionFeatureExtractor().extractAll([
      // 1: quiet castling
      vline(evansFen, ['e1g1', 'g8f6', 'd2d3', 'd7d6'], score: const EngineScore.cp(25), id: 1),
      // 2: Evans gambit pawn sacrifice
      vline(evansFen, ['b2b4', 'c5b4', 'c2c3', 'b4a5', 'd2d4'], score: const EngineScore.cp(5), id: 2),
      // 3: Bxf7+ temporary piece sacrifice: Bxf7+ Kxf7 Nxe5+ Nxe5 Qh5+ g6 Qxe5
      vline(evansFen, ['c4f7', 'e8f7', 'f3e5', 'c6e5', 'd1h5', 'g7g6', 'h5e5'],
          score: const EngineScore.cp(-80), id: 3),
    ]);

PositionContext evansContext() => const PositionFeatureExtractor().context(evansFen);
