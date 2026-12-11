import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/engine/engine_models.dart';
import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'engine_settings_sheet.dart';

/// Stockfish lines of the current position, one row each: evaluation and
/// moves. Tap a line to step through it on the board.
class EngineLines extends StatelessWidget {
  const EngineLines({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    if (!c.engineOn) return const SizedBox.shrink();
    final cfg = context.watch<AppSettings>().engineConfig;
    final lines = c.engineLines;
    final p = c.progress;
    final t = Theme.of(context).textTheme;
    final status = [
      if (p != null) 'd${p.depth}${cfg.depth != null ? '/${cfg.depth}' : ''}' else if (lines.isNotEmpty) 'd${lines.first.depth}',
      if (p?.nps != null) '${(p!.nps! / 1000).round()} kN/s',
    ].join(' · ');

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (c.engineError != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 8, 12, 0),
            child: Text(c.engineError!, style: t.bodySmall?.copyWith(color: AppTheme.bad)),
          ),
        for (final l in lines)
          InkWell(
            key: Key('line-${l.lineId}'),
            onTap: () => c.openPreview(l.lineId),
            child: Container(
              color: c.previewLineId == l.lineId ? AppTheme.accent.withValues(alpha: 0.10) : null,
              padding: const EdgeInsets.fromLTRB(10, 5, 4, 5),
              child: Row(
                children: [
                  EvalBadge(score: l.score),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      l.formatted(maxPlies: 14),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: AppTheme.notation.copyWith(fontSize: 13.5),
                    ),
                  ),
                ],
              ),
            ),
          ),
        if (lines.isEmpty && c.analysing)
          const Padding(
            padding: EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            child: LinearProgressIndicator(minHeight: 2),
          ),
        Row(
          children: [
            const SizedBox(width: 12),
            if (c.analysing)
              const Padding(
                padding: EdgeInsets.only(right: 6),
                child: SizedBox(width: 9, height: 9, child: CircularProgressIndicator(strokeWidth: 1.4)),
              ),
            Expanded(
              child: Text(
                [c.engine.engineName ?? 'Stockfish', 'MultiPV ${cfg.multiPv}', if (status.isNotEmpty) status].join(' · '),
                style: t.labelSmall?.copyWith(color: Colors.white38),
                overflow: TextOverflow.ellipsis,
              ),
            ),
            IconButton(
              key: const Key('engine-settings'),
              tooltip: 'Настройки Stockfish',
              visualDensity: VisualDensity.compact,
              iconSize: 18,
              color: Colors.white54,
              icon: const Icon(Icons.tune),
              onPressed: () => EngineSettingsSheet.show(context),
            ),
          ],
        ),
      ],
    );
  }
}

/// Evaluation in a white/black/grey box, like an engine window.
class EvalBadge extends StatelessWidget {
  const EvalBadge({super.key, required this.score, this.width = 50});

  final EngineScore score;
  final double width;

  @override
  Widget build(BuildContext context) {
    final cp = score.sortValue;
    final bg = cp > 30 ? const Color(0xFFE8E6E1) : (cp < -30 ? const Color(0xFF15171B) : const Color(0xFF5B616B));
    return Container(
      width: width,
      padding: const EdgeInsets.symmetric(vertical: 3),
      alignment: Alignment.center,
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(5),
        border: Border.all(color: Colors.white12),
      ),
      child: Text(
        score.format(),
        style: TextStyle(
          fontWeight: FontWeight.w700,
          fontSize: 12,
          color: cp > 30 ? Colors.black : Colors.white,
        ),
      ),
    );
  }
}
