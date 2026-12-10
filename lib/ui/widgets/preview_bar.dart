import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Shown instead of the game navigation while an engine line is previewed
/// on the board.
class PreviewBar extends StatelessWidget {
  const PreviewBar({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final line = c.previewLine;
    if (line == null) return const SizedBox.shrink();
    return Container(
      color: AppTheme.accent.withValues(alpha: 0.08),
      padding: const EdgeInsets.fromLTRB(8, 4, 4, 2),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              const Icon(Icons.visibility_outlined, size: 16, color: AppTheme.accent),
              const SizedBox(width: 6),
              Text('Вариант #${line.lineId} · ${line.score.format()}',
                  style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13)),
              const Spacer(),
              TextButton.icon(
                onPressed: c.applyPreview,
                icon: const Icon(Icons.playlist_add, size: 18),
                label: const Text('В партию'),
              ),
              IconButton(
                tooltip: 'Закрыть просмотр',
                icon: const Icon(Icons.close, size: 20),
                onPressed: c.closePreview,
              ),
            ],
          ),
          SizedBox(
            height: 30,
            child: ListView.builder(
              scrollDirection: Axis.horizontal,
              itemCount: line.san.length,
              itemBuilder: (context, i) {
                final label = SanFormatter.moveLabel(line.startFen, i);
                final showNo = !label.endsWith('...') || i == 0;
                final current = i == c.previewPly - 1;
                return InkWell(
                  onTap: () => c.previewGoTo(i + 1),
                  borderRadius: BorderRadius.circular(6),
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 5),
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: current ? AppTheme.accent.withValues(alpha: 0.3) : null,
                      borderRadius: BorderRadius.circular(6),
                    ),
                    child: Text(
                      showNo ? '$label ${line.san[i]}' : line.san[i],
                      style: AppTheme.notation.copyWith(
                        color: i < c.previewPly ? Colors.white : Colors.white60,
                        fontWeight: current ? FontWeight.w700 : FontWeight.w400,
                      ),
                    ),
                  ),
                );
              },
            ),
          ),
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              IconButton(
                tooltip: 'К началу варианта',
                icon: const Icon(Icons.skip_previous),
                onPressed: c.previewPly > 0 ? () => c.previewGoTo(0) : null,
              ),
              IconButton(
                tooltip: 'Ход назад',
                icon: const Icon(Icons.chevron_left),
                onPressed: c.previewPly > 0 ? () => c.previewStep(-1) : null,
              ),
              IconButton(
                tooltip: c.autoplaying ? 'Пауза' : 'Проиграть вариант',
                icon: Icon(c.autoplaying ? Icons.pause_circle : Icons.play_circle),
                color: AppTheme.accent,
                onPressed: c.toggleAutoplay,
              ),
              IconButton(
                tooltip: 'Ход вперёд',
                icon: const Icon(Icons.chevron_right),
                onPressed: c.previewPly < line.san.length ? () => c.previewStep(1) : null,
              ),
              IconButton(
                tooltip: 'К концу варианта',
                icon: const Icon(Icons.skip_next),
                onPressed: c.previewPly < line.san.length ? () => c.previewGoTo(line.san.length) : null,
              ),
            ],
          ),
        ],
      ),
    );
  }
}
