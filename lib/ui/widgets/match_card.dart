import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/features/feature_tags.dart';
import '../../core/matching/match_models.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'match_detail_sheet.dart';

class MatchCard extends StatelessWidget {
  const MatchCard({super.key, required this.match, required this.rank});

  final ScenarioMatch match;
  final int rank;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final p = c.profileFor(match.lineId);
    final selected = c.previewLineId == match.lineId;
    final color = AppTheme.scoreColor(match.relevanceScore);
    final tags = p?.tags
            .where((t) => t != FeatureTags.bestLine && t != FeatureTags.equal && t != FeatureTags.fileOpened)
            .take(5)
            .toList() ??
        const <String>[];

    return Card(
      key: Key('match-${match.lineId}'),
      color: selected ? AppTheme.accent.withValues(alpha: 0.10) : null,
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: () => c.openPreview(match.lineId, ply: 0),
        child: Padding(
          padding: const EdgeInsets.fromLTRB(12, 10, 12, 8),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  _ScoreRing(score: match.relevanceScore, color: color),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          match.title,
                          style: Theme.of(context).textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w700),
                        ),
                        const SizedBox(height: 2),
                        Text(
                          '#${match.lineId} · ${p?.score.format() ?? ''} · '
                          '${match.source == MatchSource.llm ? 'LLM ${match.llmScore} / признаки ${match.heuristicScore}' : 'по признакам'}',
                          style: Theme.of(context).textTheme.labelSmall?.copyWith(color: Colors.white54),
                        ),
                      ],
                    ),
                  ),
                  IconButton(
                    tooltip: 'Подробнее',
                    icon: const Icon(Icons.info_outline, size: 20),
                    onPressed: () => MatchDetailSheet.show(context, match),
                  ),
                ],
              ),
              const SizedBox(height: 6),
              if (p != null)
                Text(
                  p.movesSan,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: AppTheme.notation.copyWith(color: AppTheme.accent),
                ),
              const SizedBox(height: 6),
              Text(match.explanation, style: Theme.of(context).textTheme.bodyMedium),
              if (match.unverifiedMoves.isNotEmpty) ...[
                const SizedBox(height: 6),
                Row(
                  children: [
                    const Icon(Icons.warning_amber, size: 14, color: AppTheme.bad),
                    const SizedBox(width: 4),
                    Expanded(
                      child: Text(
                        'В объяснении есть ходы, которых нет в расчёте движка: ${match.unverifiedMoves.join(', ')}',
                        style: Theme.of(context).textTheme.labelSmall?.copyWith(color: AppTheme.bad),
                      ),
                    ),
                  ],
                ),
              ],
              if (tags.isNotEmpty) ...[
                const SizedBox(height: 8),
                Wrap(
                  spacing: 4,
                  runSpacing: 4,
                  children: [for (final t in tags) _Tag(FeatureTags.label(t))],
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

class _ScoreRing extends StatelessWidget {
  const _ScoreRing({required this.score, required this.color});
  final int score;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: 42,
      height: 42,
      child: Stack(
        alignment: Alignment.center,
        children: [
          CircularProgressIndicator(
            value: score / 100,
            strokeWidth: 3.5,
            color: color,
            backgroundColor: Colors.white10,
          ),
          Text('$score', style: TextStyle(fontWeight: FontWeight.w800, color: color, fontSize: 14)),
        ],
      ),
    );
  }
}

class _Tag extends StatelessWidget {
  const _Tag(this.text);
  final String text;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.06),
        borderRadius: BorderRadius.circular(20),
      ),
      child: Text(text, style: const TextStyle(fontSize: 11, color: Colors.white70)),
    );
  }
}
