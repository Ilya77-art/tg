import 'package:material_ui/material_ui.dart';

import '../../core/engine/engine_models.dart';
import '../theme.dart';

/// Vertical evaluation bar in an ink outline: White's share from the bottom
/// (from the top when the board is flipped).
class EvalBar extends StatelessWidget {
  const EvalBar({super.key, required this.score, required this.height, this.flipped = false, this.width = 22});

  final EngineScore? score;
  final double height;
  final bool flipped;
  final double width;

  @override
  Widget build(BuildContext context) {
    final s = score;
    final white = s == null ? 0.5 : (s.winningChances + 1) / 2;
    final whiteOnTop = flipped;
    final r = BorderRadius.circular(width / 2);
    return Semantics(
      label: s == null ? 'Оценка недоступна' : 'Оценка ${AppTheme.eval(s)}',
      child: Container(
        width: width,
        height: height,
        decoration: BoxDecoration(
          color: AppTheme.ink,
          borderRadius: r,
          border: const Border.fromBorderSide(BorderSide(color: AppTheme.ink, width: 2.5)),
        ),
        child: ClipRRect(
          borderRadius: r,
          child: Align(
            alignment: whiteOnTop ? Alignment.topCenter : Alignment.bottomCenter,
            child: AnimatedContainer(
              duration: const Duration(milliseconds: 300),
              curve: Curves.easeOut,
              height: (height - 5) * white.clamp(0.03, 0.97),
              color: Colors.white,
            ),
          ),
        ),
      ),
    );
  }
}
