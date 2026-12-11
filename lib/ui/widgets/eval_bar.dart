import 'package:material_ui/material_ui.dart';

import '../../core/engine/engine_models.dart';

/// Vertical evaluation bar (White share from the bottom unless flipped).
class EvalBar extends StatelessWidget {
  const EvalBar({super.key, required this.score, required this.height, this.flipped = false, this.width = 16});

  final EngineScore? score;
  final double height;
  final bool flipped;
  final double width;

  @override
  Widget build(BuildContext context) {
    final s = score;
    final white = s == null ? 0.5 : (s.winningChances + 1) / 2;
    final label = s?.format() ?? '';
    final whiteOnTop = flipped;
    return Semantics(
      label: s == null ? 'Оценка недоступна' : 'Оценка $label',
      child: SizedBox(
        width: width,
        height: height,
        child: ClipRRect(
          borderRadius: BorderRadius.circular(3),
          child: Stack(
            children: [
              Container(color: const Color(0xFF2B2F36)),
              AnimatedAlign(
                duration: const Duration(milliseconds: 300),
                curve: Curves.easeOut,
                alignment: whiteOnTop ? Alignment.topCenter : Alignment.bottomCenter,
                child: AnimatedContainer(
                  duration: const Duration(milliseconds: 300),
                  height: height * white.clamp(0.03, 0.97),
                  color: const Color(0xFFE8E6E1),
                ),
              ),
              if (label.isNotEmpty)
                Align(
                  alignment: (white >= 0.5) != whiteOnTop ? Alignment.bottomCenter : Alignment.topCenter,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 3),
                    child: RotatedBox(
                      quarterTurns: 3,
                      child: Text(
                        label.replaceAll('+', ''),
                        style: TextStyle(
                          fontSize: 11,
                          fontWeight: FontWeight.w700,
                          color: white >= 0.5 ? Colors.black87 : Colors.white70,
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
