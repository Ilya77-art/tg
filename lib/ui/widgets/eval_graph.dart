import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/game_tree.dart';
import '../../core/review/game_review.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// The evaluation of the whole game as a strip: White's share below the
/// curve, Black's above, dots on the inaccuracies, mistakes and blunders
/// the background review found, a blue line on the current move. Tap or
/// drag to go to a move.
class EvalGraph extends StatelessWidget {
  const EvalGraph({super.key, this.height = 38});

  final double height;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final review = c.review;
    if (review == null || review.total < 3 || review.done == 0) return const SizedBox.shrink();
    final mainline = c.tree.mainline();
    final at = c.current.isRoot ? 0 : mainline.indexWhere((n) => identical(n, c.current)) + 1;
    void goTo(double dx, double width) {
      final i = (dx / width * (review.total - 1)).round().clamp(0, review.total - 1);
      final MoveNode target = i == 0 ? c.tree.root : mainline[i - 1];
      c.goTo(target);
    }

    return Padding(
      padding: const EdgeInsets.fromLTRB(10, 2, 10, 4),
      child: LayoutBuilder(
        builder: (context, box) => GestureDetector(
          key: const Key('eval-graph'),
          behavior: HitTestBehavior.opaque,
          onTapDown: (d) => goTo(d.localPosition.dx, box.maxWidth),
          onHorizontalDragUpdate: (d) => goTo(d.localPosition.dx, box.maxWidth),
          child: Semantics(
            label: 'График оценки партии',
            child: CustomPaint(
              size: Size(box.maxWidth, height),
              painter: _GraphPainter(review: review, current: at),
            ),
          ),
        ),
      ),
    );
  }
}

class _GraphPainter extends CustomPainter {
  _GraphPainter({required this.review, required this.current});

  final GameReview review;

  /// Position index on the main line, −1 when off it.
  final int current;

  @override
  void paint(Canvas canvas, Size size) {
    final n = review.total;
    final rect = Offset.zero & size;
    final clip = RRect.fromRectAndRadius(rect, const Radius.circular(8));
    canvas.save();
    canvas.clipRRect(clip);
    canvas.drawRect(rect, Paint()..color = const Color(0xFF2A2D36));
    double x(int i) => n <= 1 ? 0 : i / (n - 1) * size.width;
    double y(double win) => (1 - win / 100) * size.height;
    // Unknown positions keep the last known value (the review fills in).
    final wins = <double>[];
    var last = 50.0;
    for (final s in review.scores) {
      if (s != null) last = GameReview.winPercent(s, white: true);
      wins.add(last);
    }
    final area = Path()..moveTo(0, size.height);
    for (var i = 0; i < n; i++) {
      area.lineTo(x(i), y(wins[i]));
    }
    area
      ..lineTo(size.width, size.height)
      ..close();
    canvas.drawPath(area, Paint()..color = const Color(0xFFF4F5F8));
    // The middle: equal chances.
    canvas.drawLine(
      Offset(0, size.height / 2),
      Offset(size.width, size.height / 2),
      Paint()
        ..color = const Color(0x55999EAA)
        ..strokeWidth = 1,
    );
    // Not analysed yet: shaded.
    final step = size.width / math.max(1, n - 1);
    for (var i = 0; i < n; i++) {
      if (review.scores[i] != null) continue;
      canvas.drawRect(Rect.fromLTWH(x(i) - step / 2, 0, step, size.height), Paint()..color = const Color(0x332438E7));
    }
    if (current >= 0 && current < n) {
      canvas.drawLine(
        Offset(x(current), 0),
        Offset(x(current), size.height),
        Paint()
          ..color = AppTheme.blue
          ..strokeWidth = 2,
      );
    }
    for (final m in review.marked()) {
      final i = m.index + 1;
      final color = switch (m.judgement!) {
        MoveJudgement.inaccuracy => const Color(0xFFE9B949),
        MoveJudgement.mistake => AppTheme.orange,
        MoveJudgement.blunder => AppTheme.red,
      };
      final p = Offset(x(i), y(wins[i]).clamp(3.0, size.height - 3));
      canvas.drawCircle(p, 3.6, Paint()..color = Colors.white);
      canvas.drawCircle(p, 2.6, Paint()..color = color);
    }
    canvas.restore();
  }

  @override
  bool shouldRepaint(_GraphPainter old) => old.review != review || old.current != current;
}
