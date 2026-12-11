import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/features/feature_tags.dart';
import '../../core/matching/game_search.dart';
import '../../core/matching/match_models.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'board_flight.dart';
import 'board_view.dart';
import 'match_detail_sheet.dart';

const _hiddenTags = {FeatureTags.bestLine, FeatureTags.equal, FeatureTags.fileOpened};

/// A found line: final position, title, relevance, evaluation, moves,
/// explanation and tags. Tap — show it on the board; the info icon opens
/// the details.
class MatchCard extends StatelessWidget {
  const MatchCard({super.key, required this.match});

  final ScenarioMatch match;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final p = c.profileFor(match.lineId);
    final line = c.lineFor(match.lineId);
    final selected = c.previewLineId == match.lineId;
    final t = Theme.of(context).textTheme;
    final tags = p?.tags.where((x) => !_hiddenTags.contains(x)).take(4).toList() ?? const <String>[];

    return Card(
      key: Key('match-${match.lineId}'),
      margin: const EdgeInsets.fromLTRB(8, 4, 8, 4),
      color: selected ? AppTheme.accent.withValues(alpha: 0.10) : null,
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: () => BoardFlight.open(context, c, match.lineId),
        onLongPress: () => MatchDetailSheet.show(context, match),
        child: Padding(
          padding: const EdgeInsets.all(8),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              if (line != null)
                MiniBoard(
                  key: BoardFlight.cardKey(match.lineId),
                  fen: line.endFen,
                  lastMove: line.uci.isEmpty ? null : line.uci.last,
                  flipped: c.flipped,
                  size: 104,
                ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(
                          child: Text(match.title, style: t.titleSmall?.copyWith(fontWeight: FontWeight.w700)),
                        ),
                        const SizedBox(width: 6),
                        ScoreRing(score: match.relevanceScore),
                      ],
                    ),
                    const SizedBox(height: 2),
                    Text(
                      [p?.score.format() ?? line?.score.format() ?? '', if (p?.origin != null) p!.origin!].join(' · '),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: t.labelSmall?.copyWith(color: Colors.white60),
                    ),
                    if (p != null) ...[
                      const SizedBox(height: 3),
                      Text(
                        p.movesSan,
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: AppTheme.notation.copyWith(color: AppTheme.accent, fontSize: 16),
                      ),
                    ],
                    const SizedBox(height: 4),
                    Text(match.explanation, style: t.bodySmall?.copyWith(color: Colors.white.withValues(alpha: 0.85))),
                    if (match.unverifiedMoves.isNotEmpty)
                      Padding(
                        padding: const EdgeInsets.only(top: 4),
                        child: Text(
                          'Ходы вне расчёта: ${match.unverifiedMoves.join(', ')}',
                          style: t.labelSmall?.copyWith(color: AppTheme.bad),
                        ),
                      ),
                    if (tags.isNotEmpty) ...[
                      const SizedBox(height: 6),
                      Wrap(
                        spacing: 4,
                        runSpacing: 4,
                        children: [for (final x in tags) TagPill(FeatureTags.label(x))],
                      ),
                    ],
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// A moment of the game found by the whole-game search.
class MomentCard extends StatelessWidget {
  const MomentCard({super.key, required this.moment, required this.index});

  final GameMoment moment;
  final int index;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final m = moment;
    final t = Theme.of(context).textTheme;
    final here = identical(c.current, m.position) && c.previewLine == m.line;
    return Card(
      key: Key('moment-$index'),
      margin: const EdgeInsets.fromLTRB(8, 4, 8, 4),
      color: here ? AppTheme.accent.withValues(alpha: 0.10) : null,
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: () => c.openMoment(m),
        child: Padding(
          padding: const EdgeInsets.all(8),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              MiniBoard(
                fen: m.position.fen,
                lastMove: m.position.isRoot ? null : m.position.uci,
                arrow: m.line.uci.first,
                flipped: c.flipped,
                size: 84,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(
                          child: Text(m.title, style: t.titleSmall?.copyWith(fontWeight: FontWeight.w700)),
                        ),
                        const SizedBox(width: 6),
                        ScoreRing(score: m.score),
                      ],
                    ),
                    const SizedBox(height: 2),
                    Text(
                      [
                        m.profile.score.format(),
                        if (m.missed) 'в партии ${m.playedLabel}',
                        if (!m.missed && m.played != null) 'сыграно',
                      ].join(' · '),
                      style: t.labelSmall?.copyWith(color: m.missed ? AppTheme.bad : AppTheme.good),
                    ),
                    const SizedBox(height: 3),
                    Text(
                      m.profile.movesSan,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: AppTheme.notation.copyWith(color: AppTheme.accent, fontSize: 16),
                    ),
                    const SizedBox(height: 4),
                    Text(m.explanation, style: t.bodySmall?.copyWith(color: Colors.white.withValues(alpha: 0.85))),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class ScoreRing extends StatelessWidget {
  const ScoreRing({super.key, required this.score, this.size = 30});
  final int score;
  final double size;

  @override
  Widget build(BuildContext context) {
    final color = AppTheme.scoreColor(score);
    return SizedBox(
      width: size,
      height: size,
      child: Stack(
        alignment: Alignment.center,
        children: [
          SizedBox.expand(
            child: CircularProgressIndicator(
              value: score / 100,
              strokeWidth: 2.5,
              color: color,
              backgroundColor: Colors.white10,
            ),
          ),
          Text('$score', style: TextStyle(fontWeight: FontWeight.w800, color: color, fontSize: 13.5)),
        ],
      ),
    );
  }
}

class TagPill extends StatelessWidget {
  const TagPill(this.text, {super.key});
  final String text;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.06),
        borderRadius: BorderRadius.circular(20),
      ),
      child: Text(text, style: const TextStyle(fontSize: 13.5, color: Colors.white70)),
    );
  }
}
