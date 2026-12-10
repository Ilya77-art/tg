import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Classic engine window: status line and the MultiPV list.
class EnginePanel extends StatelessWidget {
  const EnginePanel({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final settings = context.watch<AppSettings>();
    final cfg = settings.engineConfig;
    final p = c.progress;
    final lines = c.engineLines;
    final t = Theme.of(context).textTheme;

    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 8, 8, 4),
          child: Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '${c.engine.engineName ?? 'Stockfish'} · ${settings.preset.title}',
                      style: t.labelLarge,
                    ),
                    Text(
                      [
                        'MultiPV ${cfg.multiPv}',
                        '${cfg.threads} пот.',
                        'Hash ${cfg.hashMb} МБ',
                        if (p != null) 'глубина ${p.depth}${cfg.depth != null ? '/${cfg.depth}' : ''}',
                        if (p?.nps != null) '${(p!.nps! / 1000).round()} kN/s',
                      ].join(' · '),
                      style: t.labelSmall?.copyWith(color: Colors.white54),
                    ),
                  ],
                ),
              ),
              Tooltip(
                message: 'Автоанализ при каждом ходе',
                child: Row(
                  children: [
                    Text('Авто', style: t.labelSmall),
                    Switch(value: c.autoAnalyse, onChanged: c.setAutoAnalyse),
                  ],
                ),
              ),
              c.analysing
                  ? IconButton.filledTonal(
                      tooltip: 'Остановить',
                      icon: const Icon(Icons.stop),
                      onPressed: c.stopAnalysis,
                    )
                  : IconButton.filled(
                      key: const Key('analyse-button'),
                      tooltip: 'Анализировать',
                      icon: const Icon(Icons.play_arrow),
                      onPressed: c.analyse,
                    ),
            ],
          ),
        ),
        if (c.analysing) const LinearProgressIndicator(minHeight: 2),
        if (c.engineError != null)
          Padding(
            padding: const EdgeInsets.all(12),
            child: Text(c.engineError!, style: t.bodySmall?.copyWith(color: AppTheme.bad)),
          ),
        Expanded(
          child: lines.isEmpty
              ? Center(
                  child: Padding(
                    padding: const EdgeInsets.all(24),
                    child: Text(
                      c.analysing
                          ? 'Stockfish считает…'
                          : 'Нажмите ▶, чтобы получить ${cfg.multiPv} лучших продолжений',
                      textAlign: TextAlign.center,
                      style: t.bodySmall?.copyWith(color: Colors.white54),
                    ),
                  ),
                )
              : ListView.separated(
                  itemCount: lines.length,
                  separatorBuilder: (_, _) => const Divider(),
                  itemBuilder: (context, i) {
                    final l = lines[i];
                    final selected = c.previewLineId == l.lineId;
                    final cp = l.score.sortValue;
                    final color = cp > 30 ? const Color(0xFFE8E6E1) : (cp < -30 ? Colors.black : Colors.grey);
                    return ListTile(
                      dense: true,
                      selected: selected,
                      selectedTileColor: AppTheme.accent.withValues(alpha: 0.08),
                      onTap: () => c.openPreview(l.lineId, ply: 0),
                      leading: Container(
                        width: 54,
                        padding: const EdgeInsets.symmetric(vertical: 4),
                        alignment: Alignment.center,
                        decoration: BoxDecoration(
                          color: color,
                          borderRadius: BorderRadius.circular(6),
                          border: Border.all(color: Colors.white24),
                        ),
                        child: Text(
                          l.score.format(),
                          style: TextStyle(
                            fontWeight: FontWeight.w700,
                            fontSize: 12,
                            color: color == Colors.black ? Colors.white : Colors.black,
                          ),
                        ),
                      ),
                      title: Text(
                        l.formatted(maxPlies: 12),
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: AppTheme.notation,
                      ),
                      subtitle: Text('#${l.lineId} · d${l.depth}${l.truncated ? ' · обрезан' : ''}',
                          style: t.labelSmall?.copyWith(color: Colors.white38)),
                    );
                  },
                ),
        ),
      ],
    );
  }
}
