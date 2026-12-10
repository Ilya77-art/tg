import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/features/feature_tags.dart';
import '../../core/matching/feature_narrator.dart';
import '../../core/matching/match_models.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Full view of a match: score breakdown, (LLM) explanation, the
/// deterministic facts it is grounded in, and the raw JSON profile.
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
        const SizedBox(height: 4),
        Text(p.movesSan, style: AppTheme.notation.copyWith(color: AppTheme.accent)),
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            _Metric('Итог', '${match.relevanceScore}'),
            if (match.llmScore != null) _Metric('LLM', '${match.llmScore}'),
            _Metric('Признаки', '${match.heuristicScore}'),
            _Metric('Оценка', p.score.format()),
            _Metric('Ранг движка', '${p.rank}'),
          ],
        ),
        const SizedBox(height: 14),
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
        Text('Факты (вычислены без LLM)', style: t.labelLarge),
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
        const SizedBox(height: 10),
        ExpansionTile(
          tilePadding: EdgeInsets.zero,
          title: Text('JSON-профиль для LLM', style: t.labelLarge),
          children: [
            SelectableText(
              const JsonEncoder.withIndent('  ').convert(p.toJson()),
              style: const TextStyle(fontFamily: 'monospace', fontSize: 11),
            ),
            Align(
              alignment: Alignment.centerRight,
              child: TextButton.icon(
                icon: const Icon(Icons.copy, size: 16),
                label: const Text('Копировать'),
                onPressed: () => Clipboard.setData(ClipboardData(text: jsonEncode(p.toJson()))),
              ),
            ),
          ],
        ),
        const SizedBox(height: 8),
        FilledButton.icon(
          onPressed: () {
            Navigator.of(context).pop();
            c.openPreview(match.lineId, ply: 0);
          },
          icon: const Icon(Icons.slideshow),
          label: const Text('Показать на доске'),
        ),
      ],
    );
  }
}

class _Metric extends StatelessWidget {
  const _Metric(this.label, this.value);
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.05),
        borderRadius: BorderRadius.circular(8),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: const TextStyle(fontSize: 10, color: Colors.white54)),
          Text(value, style: const TextStyle(fontWeight: FontWeight.w700)),
        ],
      ),
    );
  }
}
