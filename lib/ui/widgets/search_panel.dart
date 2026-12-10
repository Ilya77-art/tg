import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/llm/llm_provider.dart';
import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../../state/llm_registry.dart';
import '../theme.dart';
import 'match_card.dart';

/// Natural-language scenario search: query field, status and results.
class SearchPanel extends StatefulWidget {
  const SearchPanel({super.key});

  static const examples = [
    'вариант с жертвой пешки за атаку на короля',
    'сухой эндшпиль с лишней пешкой',
    'избежать размена ферзей и вскрыть центр',
    'вскрыть линию f против короля',
    'самый надёжный ход без риска',
    'тактика: вилка или связка',
  ];

  @override
  State<SearchPanel> createState() => _SearchPanelState();
}

class _SearchPanelState extends State<SearchPanel> {
  final _text = TextEditingController();
  final _focus = FocusNode();

  @override
  void dispose() {
    _text.dispose();
    _focus.dispose();
    super.dispose();
  }

  void _submit(AnalysisController c) {
    _focus.unfocus();
    c.search(_text.text);
  }

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final outcome = c.outcome;
    return CustomScrollView(
      slivers: [
        SliverPadding(
          padding: const EdgeInsets.fromLTRB(12, 10, 12, 4),
          sliver: SliverToBoxAdapter(
            child: TextField(
              key: const Key('query-field'),
              controller: _text,
              focusNode: _focus,
              minLines: 1,
              maxLines: 3,
              textInputAction: TextInputAction.search,
              onSubmitted: (_) => _submit(c),
              decoration: InputDecoration(
                hintText: 'Опишите сценарий: «жертва пешки за атаку на короля»…',
                prefixIcon: const Icon(Icons.manage_search),
                suffixIcon: c.searching
                    ? IconButton(
                        tooltip: 'Остановить',
                        icon: const Icon(Icons.stop_circle_outlined),
                        onPressed: c.cancelSearch,
                      )
                    : IconButton(
                        key: const Key('search-button'),
                        tooltip: 'Найти варианты',
                        icon: const Icon(Icons.arrow_forward),
                        onPressed: () => _submit(c),
                      ),
              ),
            ),
          ),
        ),
        SliverToBoxAdapter(child: _ModeLine(onSettings: () => _focus.unfocus())),
        if (outcome == null && !c.searching)
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(12, 4, 12, 8),
              child: Wrap(
                spacing: 6,
                runSpacing: 6,
                children: [
                  for (final e in SearchPanel.examples)
                    ActionChip(
                      label: Text(e),
                      onPressed: () {
                        _text.text = e;
                        _submit(c);
                      },
                    ),
                ],
              ),
            ),
          ),
        if (c.searching) SliverToBoxAdapter(child: _Progress(c: c)),
        if (c.searchError != null)
          SliverToBoxAdapter(
            child: _Banner(icon: Icons.error_outline, color: AppTheme.bad, text: c.searchError!),
          ),
        if (outcome != null) ...[
          if (outcome.usedFallback)
            SliverToBoxAdapter(
              child: _Banner(
                icon: Icons.rule,
                color: AppTheme.info,
                text: outcome.fallbackReason == null
                    ? 'Ранжирование без LLM: детерминированные признаки.'
                    : 'LLM недоступна (${outcome.fallbackReason}). Показан детерминированный ранжировщик.',
              ),
            ),
          if (outcome.droppedLineIds.isNotEmpty)
            SliverToBoxAdapter(
              child: _Banner(
                icon: Icons.shield_outlined,
                color: AppTheme.accent,
                text: 'Отброшены несуществующие варианты из ответа модели: '
                    '${outcome.droppedLineIds.map((e) => '#$e').join(', ')}',
              ),
            ),
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(14, 6, 14, 2),
              child: Wrap(
                spacing: 6,
                runSpacing: 4,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Text('Понял запрос как:', style: Theme.of(context).textTheme.labelSmall),
                  if (outcome.intents.isEmpty)
                    Text('общий поиск — ранжирую по силе хода',
                        style: Theme.of(context).textTheme.labelSmall?.copyWith(color: Colors.white54)),
                  for (final i in outcome.intents)
                    Chip(
                      label: Text(i.label),
                      backgroundColor: i.negated ? AppTheme.bad.withValues(alpha: 0.15) : null,
                    ),
                ],
              ),
            ),
          ),
          if (outcome.matches.isEmpty)
            const SliverToBoxAdapter(
              child: Padding(
                padding: EdgeInsets.all(24),
                child: Text('Подходящих вариантов не найдено. Попробуйте переформулировать запрос '
                    'или увеличить MultiPV в настройках.'),
              ),
            ),
          SliverList.builder(
            itemCount: outcome.matches.length,
            itemBuilder: (context, i) => MatchCard(match: outcome.matches[i], rank: i + 1),
          ),
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(14, 4, 14, 20),
              child: Text(
                '${outcome.providerName} · ${outcome.elapsed.inMilliseconds} мс · '
                'проанализировано вариантов: ${c.profiles.length}',
                style: Theme.of(context).textTheme.labelSmall?.copyWith(color: Colors.white38),
              ),
            ),
          ),
        ],
      ],
    );
  }
}

class _ModeLine extends StatelessWidget {
  const _ModeLine({required this.onSettings});
  final VoidCallback onSettings;

  @override
  Widget build(BuildContext context) {
    final settings = context.watch<AppSettings>();
    final llm = context.watch<LlmRegistry>();
    final provider = llm.current;
    final cfg = settings.engineConfig;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 2, 16, 4),
      child: Row(
        children: [
          Icon(
            settings.llmMode == LlmMode.gemini
                ? Icons.cloud_outlined
                : settings.llmMode == LlmMode.localQwen
                    ? Icons.phone_android
                    : Icons.rule,
            size: 14,
            color: Colors.white54,
          ),
          const SizedBox(width: 4),
          Expanded(
            child: Text(
              '${provider?.name ?? 'Без LLM'} · Stockfish MultiPV ${cfg.multiPv}, ${cfg.goCommand.replaceFirst('go ', '')}',
              style: Theme.of(context).textTheme.labelSmall?.copyWith(color: Colors.white54),
              overflow: TextOverflow.ellipsis,
            ),
          ),
          FutureBuilder<LlmStatus>(
            future: llm.status(),
            builder: (context, snap) {
              final s = snap.data;
              if (s == null || s.isReady) return const SizedBox.shrink();
              return Tooltip(
                message: s.detail ?? '',
                child: const Icon(Icons.warning_amber, size: 16, color: AppTheme.accent),
              );
            },
          ),
        ],
      ),
    );
  }
}

class _Progress extends StatelessWidget {
  const _Progress({required this.c});
  final AnalysisController c;

  @override
  Widget build(BuildContext context) {
    final p = c.progress;
    final (label, value) = switch (c.phase) {
      SearchPhase.analysing => (
          'Stockfish считает варианты'
              '${p != null ? ': глубина ${p.depth}${p.targetDepth != null ? '/${p.targetDepth}' : ''}, линий ${p.lines.length}' : '…'}',
          p?.targetDepth != null ? (p!.depth / p.targetDepth!).clamp(0.0, 1.0) : null,
        ),
      SearchPhase.extracting => ('Извлекаю признаки позиций (материал, короли, пешки, тактика)…', null),
      SearchPhase.ranking => (
          '${context.read<LlmRegistry>().current?.name ?? 'Ранжировщик'} сопоставляет варианты с запросом…',
          null
        ),
      _ => ('', null),
    };
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          LinearProgressIndicator(value: value?.toDouble()),
          const SizedBox(height: 6),
          Text(label, style: Theme.of(context).textTheme.bodySmall),
        ],
      ),
    );
  }
}

class _Banner extends StatelessWidget {
  const _Banner({required this.icon, required this.color, required this.text});
  final IconData icon;
  final Color color;
  final String text;

  @override
  Widget build(BuildContext context) {
    return Container(
      margin: const EdgeInsets.fromLTRB(12, 6, 12, 2),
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
