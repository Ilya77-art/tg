import 'package:dartchess/dartchess.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/masters/lichess_masters.dart';
import '../../core/matching/result_filters.dart';
import '../../state/analysis_controller.dart';
import '../../state/llm_registry.dart';
import '../theme.dart';
import 'match_card.dart';

IconData scopeIcon(SearchScope s) => switch (s) {
      SearchScope.engine => Icons.memory,
      SearchScope.game => Icons.timeline,
      SearchScope.masters => Icons.public,
    };

/// Search results as slivers: the query with quick filters, progress,
/// found lines (engine or master games) or moments of the game.
class ResultsView extends StatelessWidget {
  const ResultsView({super.key, required this.onEditQuery});

  final VoidCallback onEditQuery;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final outcome = c.outcome;
    final moments = c.moments;
    final t = Theme.of(context).textTheme;
    final matches = c.visibleMatches;
    final visibleMoments = c.visibleMoments;
    final hiddenByFilters = c.filters.any &&
        ((outcome != null && outcome.matches.isNotEmpty && matches.isEmpty) ||
            (moments != null && moments.isNotEmpty && visibleMoments.isEmpty));

    return SliverMainAxisGroup(
      slivers: [
        SliverToBoxAdapter(child: _QueryRow(onEditQuery: onEditQuery)),
        if (c.searching) const SliverToBoxAdapter(child: _Progress()),
        if (c.searchError != null)
          SliverToBoxAdapter(child: InfoBanner(icon: Icons.error_outline, color: AppTheme.bad, text: c.searchError!)),
        if (outcome?.fallbackReason != null)
          SliverToBoxAdapter(
            child: InfoBanner(
              icon: Icons.cloud_off,
              color: AppTheme.info,
              text: 'Модель недоступна (${outcome!.fallbackReason}) — ранжировано по признакам.',
            ),
          ),
        if (outcome?.planNote != null)
          SliverToBoxAdapter(
            child: InfoBanner(
              icon: Icons.cloud_off,
              color: AppTheme.info,
              text: 'Модель не составила задание (${outcome!.planNote}) — Stockfish искал по распознанным темам.',
            ),
          ),
        if (outcome?.planMeaning case final meaning? when meaning.isNotEmpty && !c.searching)
          SliverToBoxAdapter(
            child: InfoBanner(
              key: const Key('plan-meaning'),
              icon: Icons.psychology_alt_outlined,
              color: AppTheme.accent,
              text: 'Модель поняла запрос как «$meaning»',
            ),
          ),
        if (outcome != null && outcome.exact == false && outcome.matches.isNotEmpty && !c.searching)
          SliverToBoxAdapter(
            child: InfoBanner(
              key: const Key('nearest-banner'),
              icon: Icons.manage_search,
              color: AppTheme.warn,
              text: 'Точного совпадения нет: ни один вариант не содержит '
                  '${outcome.intents.where((i) => i.weight >= 0.7).map((i) => i.label).join(', ')}. Ближайшие:',
            ),
          ),
        if (c.scope == SearchScope.masters && c.mastersInfo != null && outcome != null)
          SliverToBoxAdapter(child: _MastersMoves(info: c.mastersInfo!)),
        if (outcome != null && moments == null) ...[
          if (matches.isEmpty && !hiddenByFilters)
            SliverToBoxAdapter(
              child: _Empty(
                outcome.intents.isEmpty
                    ? 'Ничего не найдено'
                    : 'Ничего не найдено: ${outcome.intents.map((i) => i.label).join(', ')}',
              ),
            ),
          SliverList.builder(
            itemCount: matches.length,
            itemBuilder: (context, i) => MatchCard(match: matches[i]),
          ),
          if (outcome.examined.isNotEmpty && !c.searching)
            SliverToBoxAdapter(
              child: _Examined(outcome.examined, byModel: outcome.plannedByModel),
            ),
        ],
        if (moments != null) ...[
          if (moments.isEmpty)
            const SliverToBoxAdapter(child: _Empty('В партии таких моментов не найдено')),
          SliverList.builder(
            itemCount: visibleMoments.length,
            itemBuilder: (context, i) => MomentCard(moment: visibleMoments[i], index: i),
          ),
        ],
        if (hiddenByFilters)
          SliverToBoxAdapter(
            child: _Empty('Всё скрыто фильтрами', action: ('Сбросить', () => c.setFilters(ResultFilters.none))),
          ),
        SliverToBoxAdapter(child: SizedBox(height: t.bodySmall?.fontSize ?? 12)),
      ],
    );
  }
}

class _QueryRow extends StatelessWidget {
  const _QueryRow({required this.onEditQuery});
  final VoidCallback onEditQuery;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final f = c.filters;
    return Padding(
      padding: const EdgeInsets.fromLTRB(8, 6, 8, 0),
      child: Wrap(
        spacing: 6,
        runSpacing: 0,
        crossAxisAlignment: WrapCrossAlignment.center,
        children: [
          InputChip(
            key: const Key('query-chip'),
            avatar: Icon(scopeIcon(c.scope), size: 16),
            label: ConstrainedBox(
              constraints: BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * 0.6),
              child: Text(c.query, overflow: TextOverflow.ellipsis),
            ),
            onPressed: onEditQuery,
            onDeleted: c.closeResults,
            deleteButtonTooltipMessage: 'Закрыть',
          ),
          _Filter(
            key: const Key('filter-not-worse'),
            label: 'не хуже −0.5',
            on: f.notWorse,
            onChanged: (v) => c.setFilters(f.copyWith(notWorse: v)),
          ),
          _Filter(
            key: const Key('filter-short'),
            label: 'до 8 ходов',
            on: f.short,
            onChanged: (v) => c.setFilters(f.copyWith(short: v)),
          ),
          _Filter(
            key: const Key('filter-forcing'),
            label: 'форсированные',
            on: f.forcing,
            onChanged: (v) => c.setFilters(f.copyWith(forcing: v)),
          ),
        ],
      ),
    );
  }
}

class _Filter extends StatelessWidget {
  const _Filter({super.key, required this.label, required this.on, required this.onChanged});
  final String label;
  final bool on;
  final ValueChanged<bool> onChanged;

  @override
  Widget build(BuildContext context) => FilterChip(
        label: Text(label),
        selected: on,
        showCheckmark: false,
        visualDensity: VisualDensity.compact,
        onSelected: onChanged,
      );
}

class _Progress extends StatelessWidget {
  const _Progress();

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final percent = c.searchPercent ?? 0;
    final scan = c.scanProgress;
    final stage = c.searchStage ??
        switch (c.phase) {
          SearchPhase.fetching => 'Запрос к базе мастеров',
          SearchPhase.scanning => scan == null ? 'Партия' : 'Позиция ${scan.$1} из ${scan.$2}',
          SearchPhase.ranking => context.read<LlmRegistry>().current?.name ?? 'Ранжирование',
          _ => 'Поиск',
        };
    final t = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(14, 10, 6, 6),
      child: Row(
        children: [
          SizedBox(
            width: 64,
            child: Text(
              '$percent%',
              key: const Key('search-percent'),
              style: t.headlineSmall?.copyWith(fontWeight: FontWeight.w600, fontFeatures: const [FontFeature.tabularFigures()]),
            ),
          ),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                ClipRRect(
                  borderRadius: BorderRadius.circular(3),
                  child: TweenAnimationBuilder<double>(
                    tween: Tween(end: percent / 100),
                    duration: const Duration(milliseconds: 300),
                    builder: (context, v, _) => LinearProgressIndicator(value: v, minHeight: 6),
                  ),
                ),
                const SizedBox(height: 6),
                Text(
                  stage,
                  key: const Key('search-stage'),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: t.bodyMedium?.copyWith(color: Colors.white70),
                ),
              ],
            ),
          ),
          IconButton(
            key: const Key('cancel-search'),
            tooltip: 'Остановить',
            iconSize: 28,
            icon: const Icon(Icons.stop_circle_outlined),
            onPressed: c.cancelSearch,
          ),
        ],
      ),
    );
  }
}

/// Moves played by masters in this position: games and score.
class _MastersMoves extends StatelessWidget {
  const _MastersMoves({required this.info});
  final MastersPosition info;

  @override
  Widget build(BuildContext context) {
    final c = context.read<AnalysisController>();
    if (info.moves.isEmpty) return const SizedBox.shrink();
    return SizedBox(
      height: 46,
      child: ListView.separated(
        scrollDirection: Axis.horizontal,
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
        itemCount: info.moves.length,
        separatorBuilder: (_, _) => const SizedBox(width: 6),
        itemBuilder: (context, i) {
          final m = info.moves[i];
          return InkWell(
            borderRadius: BorderRadius.circular(8),
            onTap: () {
              final move = Move.parse(m.uci);
              if (move != null) c.playMove(move);
            },
            child: Container(
              width: 74,
              padding: const EdgeInsets.fromLTRB(6, 3, 6, 4),
              decoration: BoxDecoration(
                color: Colors.white.withValues(alpha: 0.05),
                borderRadius: BorderRadius.circular(8),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Text(m.san, style: AppTheme.notation.copyWith(fontWeight: FontWeight.w700, fontSize: 16)),
                      const Spacer(),
                      Text(_count(m.total), style: const TextStyle(fontSize: 12.5, color: Colors.white54)),
                    ],
                  ),
                  const Spacer(),
                  _ScoreBar(white: m.white, draws: m.draws, black: m.black),
                ],
              ),
            ),
          );
        },
      ),
    );
  }

  static String _count(int n) => n >= 1000 ? '${(n / 1000).toStringAsFixed(n >= 10000 ? 0 : 1)}k' : '$n';
}

class _ScoreBar extends StatelessWidget {
  const _ScoreBar({required this.white, required this.draws, required this.black});
  final int white;
  final int draws;
  final int black;

  @override
  Widget build(BuildContext context) {
    final total = white + draws + black;
    if (total == 0) return const SizedBox(height: 5);
    return ClipRRect(
      borderRadius: BorderRadius.circular(2),
      child: SizedBox(
        height: 5,
        child: Row(
          children: [
            if (white > 0) Expanded(flex: white, child: Container(color: const Color(0xFFE8E6E1))),
            if (draws > 0) Expanded(flex: draws, child: Container(color: const Color(0xFF8A9099))),
            if (black > 0) Expanded(flex: black, child: Container(color: const Color(0xFF15171B))),
          ],
        ),
      ),
    );
  }
}

class _Empty extends StatelessWidget {
  const _Empty(this.text, {this.action});
  final String text;
  final (String, VoidCallback)? action;

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.fromLTRB(16, 16, 16, 8),
        child: Row(
          children: [
            Expanded(
              child: Text(text, style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.white60)),
            ),
            if (action != null) TextButton(onPressed: action!.$2, child: Text(action!.$1)),
          ],
        ),
      );
}

class InfoBanner extends StatelessWidget {
  const InfoBanner({super.key, required this.icon, required this.color, required this.text});
  final IconData icon;
  final Color color;
  final String text;

  @override
  Widget build(BuildContext context) {
    return Container(
      margin: const EdgeInsets.fromLTRB(8, 6, 8, 2),
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, size: 18, color: color),
          const SizedBox(width: 8),
          Expanded(child: Text(text, style: Theme.of(context).textTheme.bodySmall)),
        ],
      ),
    );
  }
}


/// Which moves Stockfish examined because of the query.
class _Examined extends StatelessWidget {
  const _Examined(this.moves, {required this.byModel});
  final List<String> moves;
  final bool byModel;

  @override
  Widget build(BuildContext context) => Padding(
        key: const Key('examined'),
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
        child: Text(
          '${byModel ? 'По заданию модели' : 'По запросу'} Stockfish отдельно проверил: ${moves.join(', ')}',
          style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.white54),
        ),
      );
}
