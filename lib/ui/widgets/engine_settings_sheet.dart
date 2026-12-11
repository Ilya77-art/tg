import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/engine/engine_presets.dart';
import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Stockfish parameters, opened from the engine lines (tune icon) or by a
/// long press on the engine toggle. Analysis restarts when it is closed.
class EngineSettingsSheet extends StatelessWidget {
  const EngineSettingsSheet({super.key});

  static Future<void> show(BuildContext context) {
    final c = context.read<AnalysisController>();
    final s = context.read<AppSettings>();
    final before = s.engineConfig.toString();
    return showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => MultiProvider(
        providers: [
          ChangeNotifierProvider.value(value: c),
          ChangeNotifierProvider.value(value: s),
        ],
        child: const EngineSettingsSheet(),
      ),
    ).whenComplete(() {
      if (s.engineConfig.toString() != before) c.restartAnalysis();
    });
  }

  @override
  Widget build(BuildContext context) {
    final s = context.watch<AppSettings>();
    final cfg = s.engineConfig;
    final t = Theme.of(context).textTheme;
    return SafeArea(
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final p in EnginePreset.values)
                  ChoiceChip(
                    key: Key('preset-${p.name}'),
                    label: Text(p.title),
                    selected: s.preset == p,
                    onSelected: (_) => s.setPreset(p),
                  ),
              ],
            ),
            const SizedBox(height: 8),
            Text(
              [
                'MultiPV ${cfg.multiPv}',
                if (cfg.depth != null) 'глубина ${cfg.depth}',
                if (cfg.movetimeMs != null)
                  '${(cfg.movetimeMs! / 1000).toStringAsFixed(cfg.movetimeMs! % 1000 == 0 ? 0 : 1)} с',
                '${cfg.threads} пот.',
                'hash ${cfg.hashMb} МБ',
              ].join(' · '),
              style: t.bodySmall?.copyWith(color: AppTheme.muted),
            ),
            if (s.preset == EnginePreset.custom) const _Custom(),
          ],
        ),
      ),
    );
  }
}

class _Custom extends StatelessWidget {
  const _Custom();

  @override
  Widget build(BuildContext context) {
    final s = context.watch<AppSettings>();
    final c = s.customConfig;
    return Column(
      children: [
        const SizedBox(height: 8),
        _SliderRow(
          key: const Key('multipv-slider'),
          title: 'MultiPV',
          value: c.multiPv,
          min: EngineLimits.minMultiPv,
          max: EngineLimits.maxMultiPv,
          onChanged: (v) => s.setCustom(multiPv: v),
        ),
        Row(
          children: [
            Expanded(
              child: SegmentedButton<bool>(
                segments: const [
                  ButtonSegment(value: false, label: Text('Глубина')),
                  ButtonSegment(value: true, label: Text('Время')),
                ],
                selected: {s.useMovetime},
                onSelectionChanged: (v) => s.setUseMovetime(v.first),
              ),
            ),
          ],
        ),
        if (s.useMovetime)
          _SliderRow(
            title: 'Секунд на позицию',
            value: (c.movetimeMs ?? 5000) ~/ 1000,
            min: 1,
            max: 60,
            onChanged: (v) => s.setCustom(movetimeMs: v * 1000),
          )
        else
          _SliderRow(
            title: 'Глубина',
            value: c.depth ?? 18,
            min: EngineLimits.minDepth,
            max: EngineLimits.maxDepth,
            onChanged: (v) => s.setCustom(depth: v),
          ),
        _SliderRow(
          title: 'Потоки',
          value: c.threads.clamp(1, s.cores),
          min: 1,
          max: s.cores < 2 ? 2 : s.cores,
          onChanged: (v) => s.setCustom(threads: v),
        ),
        Row(
          children: [
            const Expanded(child: Text('Hash')),
            DropdownButton<int>(
              value: EngineLimits.hashOptionsMb.contains(c.hashMb) ? c.hashMb : 64,
              items: [for (final h in EngineLimits.hashOptionsMb) DropdownMenuItem(value: h, child: Text('$h МБ'))],
              onChanged: (v) => s.setCustom(hashMb: v),
            ),
          ],
        ),
      ],
    );
  }
}

class _SliderRow extends StatelessWidget {
  const _SliderRow({
    super.key,
    required this.title,
    required this.value,
    required this.min,
    required this.max,
    required this.onChanged,
  });

  final String title;
  final int value;
  final int min;
  final int max;
  final ValueChanged<int> onChanged;

  @override
  Widget build(BuildContext context) {
    final v = value.clamp(min, max);
    return Row(
      children: [
        SizedBox(width: 128, child: Text(title)),
        Expanded(
          child: Slider(
            value: v.toDouble(),
            min: min.toDouble(),
            max: max.toDouble(),
            divisions: max - min,
            label: '$v',
            onChanged: (d) => onChanged(d.round()),
          ),
        ),
        SizedBox(
          width: 28,
          child: Text(
            '$v',
            textAlign: TextAlign.end,
            style: const TextStyle(fontWeight: FontWeight.w700, color: AppTheme.accent),
          ),
        ),
      ],
    );
  }
}
