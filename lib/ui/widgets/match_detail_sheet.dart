import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/features/feature_tags.dart';
import '../../core/matching/feature_narrator.dart';
import '../../core/matching/match_models.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Full view of a match: explanation (on demand from the model), the
/// deterministic facts it is grounded in, tags and actions.
class MatchDetailSheet extends StatelessWidget {
  const MatchDetailSheet({super.key, required this.match});

  final ScenarioMatch match;

  static Future<void> show(BuildContext context, ScenarioMatch match) {
    final c = context.read<AnalysisController>();
    return showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => ChangeNotifierProvider.value(
        value: c,
        child: DraggableScrollableSheet(
          expand: false,
          initialChildSize: 0.75,
          maxChildSize: 0.95,
          builder: (context, scroll) => MatchDetailSheet(match: match)._body(context, scroll),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) => _body(context, null);

  Widget _body(BuildContext context, ScrollController? scroll) {
    final c = context.watch<AnalysisController>();
    final p = c.profileFor(match.lineId);
    final expl = c.explanationOf(match.lineId);
    final t = Theme.of(context).textTheme;
    if (p == null) return const SizedBox.shrink();
    return ListView(
      controller: scroll,
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
      children: [
        Text(match.title, style: t.titleMedium?.copyWith(fontWeight: FontWeight.w700)),
        if (p.origin != null)
          Padding(
            padding: const EdgeInsets.only(top: 2),
            child: Text(p.origin!, style: t.labelMedium?.copyWith(color: Colors.white60)),
          ),
        const SizedBox(height: 4),
        Text('${p.score.format()}  ${p.movesSan}', style: AppTheme.notation.copyWith(color: AppTheme.accent)),
        const SizedBox(height: 12),
        Text(match.explanation, style: t.bodyMedium),
        const SizedBox(height: 12),
        if (expl.text == null)
          Align(
            alignment: Alignment.centerLeft,
            child: FilledButton.tonalIcon(
              onPressed: expl.loading ? null : () => c.explain(match.lineId),
              icon: expl.loading
                  ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.auto_awesome, size: 18),
              label: Text(expl.loading ? 'Готовлю объяснение…' : 'Развёрнутое объяснение'),
            ),
          )
        else ...[
          Row(
            children: [
              Icon(expl.fromLlm ? Icons.auto_awesome : Icons.rule, size: 16, color: AppTheme.accent),
              const SizedBox(width: 6),
              Text(expl.fromLlm ? 'Объяснение модели' : 'Объяснение по признакам', style: t.labelLarge),
            ],
          ),
          const SizedBox(height: 6),
          Text(expl.text!, style: t.bodyMedium),
          if (expl.unverified.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Text(
                'Внимание: упомянуты ходы вне расчёта движка — ${expl.unverified.join(', ')}',
                style: t.labelSmall?.copyWith(color: AppTheme.bad),
              ),
            ),
        ],
        const SizedBox(height: 18),
        Text('Факты', style: t.labelLarge),
        const SizedBox(height: 6),
        for (final f in FeatureNarrator.facts(p))
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 2),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text('•  ', style: TextStyle(color: Colors.white54)),
                Expanded(child: Text(f, style: t.bodySmall)),
              ],
            ),
          ),
        const SizedBox(height: 10),
        Wrap(
          spacing: 4,
          runSpacing: 4,
          children: [for (final tag in p.tags) Chip(label: Text(FeatureTags.label(tag)))],
        ),
        const SizedBox(height: 16),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            FilledButton.icon(
              onPressed: () {
                Navigator.of(context).pop();
                c.openPreview(match.lineId);
              },
              icon: const Icon(Icons.slideshow, size: 18),
              label: const Text('На доске'),
            ),
            FilledButton.tonalIcon(
              onPressed: c.isExtending(match.lineId) ? null : () => c.extendLine(match.lineId),
              icon: const Icon(Icons.fast_forward, size: 18),
              label: Text(c.isExtending(match.lineId) ? 'Считаю…' : 'Досчитать'),
            ),
            if (c.fragmentFor(match.lineId) != null)
              FilledButton.tonalIcon(
                onPressed: () {
                  Navigator.of(context).pop();
                  c.applyMasterGame(match.lineId);
                },
                icon: const Icon(Icons.history_edu, size: 18),
                label: const Text('Вся партия'),
              ),
          ],
        ),
      ],
    );
  }
}
