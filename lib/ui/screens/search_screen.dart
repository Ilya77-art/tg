import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/matching/game_search.dart';
import '../../core/masters/lichess_masters.dart';
import '../../core/matching/query_intents.dart';
import '../../core/search/search_plan.dart';
import '../../core/matching/result_filters.dart';
import '../../state/analysis_controller.dart';
import '../../state/llm_registry.dart';
import '../theme.dart';
import '../widgets/desktop_host.dart';
import 'coach_screen.dart';
import 'strategy_screen.dart';
import 'compass_screen.dart';
import '../../core/plans/strategy_goal.dart';
import '../widgets/position_header.dart' show ChancesRow;
import '../widgets/result_cards.dart';

/// «Поиск по описанию»: where to look, the typed query, the
/// progress of a running search in big figures and the found results.
class SearchScreen extends StatefulWidget {
  const SearchScreen({super.key, this.edit = false, this.initial, this.submit=false});
  final String? initial;
  final bool submit;

  /// A catalogue selection from the board starts a fresh, editable query.
  static Future<void> catalogue(BuildContext context) async {
    final term = await Navigator.of(context).push<String>(
      MaterialPageRoute(builder: (_) => const _IdeaCatalogue()),
    );
    if (term == null || !context.mounted) return;
    final c = context.read<AnalysisController>();
    if (!c.searching) c.setScope(SearchScope.engine);
    final desk = DesktopHost.read(context);
    if (desk != null) {
      desk.present(DeskTool.search, SearchScreen(edit:true,initial:term));
      return;
    }
    await push(Navigator.of(context), c, edit: true, initial: term);
  }

  /// Show the query field even if there are results.
  final bool edit;

  static Future<void> open(BuildContext context, {bool edit = false}) async {
    final desk = DesktopHost.read(context);
    if (desk != null) {
      desk.present(DeskTool.search, SearchScreen(edit:edit));
      return;
    }
    await push(Navigator.of(context), context.read<AnalysisController>(), edit: edit);
  }

  /// [open] from a context that is going away (a closing sheet).
  static Future<void> push(NavigatorState navigator, AnalysisController c, {bool edit = false, String? initial}) {
    return navigator.push(
      MaterialPageRoute<void>(
        builder: (_) => ChangeNotifierProvider.value(
          value: c,
          child: SearchScreen(edit: edit, initial: initial),
        ),
      ),
    );
  }

  static const examples = {
    SearchScope.engine: [
      'жертва пешки за атаку на короля',
      'какие здесь планы?',
      'найди новинку',
      'сухой эндшпиль с лишней пешкой',
      'избежать размена ферзей и вскрыть центр',
      'форпост для коня',
      'тактика: вилка или связка',
      'вечный шах',
      'через 3 хода конь на f3 без жертвы',
    ],
    SearchScope.game: [
      'где я упустил жертву за атаку?',
      'упущенная вилка или связка',
      'где можно было вскрыть центр',
      'атака меньшинства',
    ],
    SearchScope.masters: ['похожие позиции у гроссмейстеров', 'атака на короля', 'размен ферзей и лучший эндшпиль', 'жертва качества', 'атака меньшинства'],
  };

  static const hints = {
    SearchScope.engine: 'Опишите идею в этой позиции',
    SearchScope.game: 'Что искать во всей партии',
    SearchScope.masters: 'Что искать в партиях мастеров',
  };

  @override
  State<SearchScreen> createState() => _SearchScreenState();
}

class _SearchScreenState extends State<SearchScreen> {
  late final AnalysisController _c = context.read<AnalysisController>();
  late final TextEditingController _query = TextEditingController(text: widget.initial ?? (_c.showsResults ? _c.query : ''));
  late bool _editing = widget.edit || !_c.showsResults;
  @override
  void dispose() {
    _query.dispose();
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
    if(widget.submit && widget.initial!=null) WidgetsBinding.instance.addPostFrameCallback((_){
      if(mounted) _submit(widget.initial);
    });
  }

  void _submit([String? text]) {
    final q = (text ?? _query.text).trim();
    if (q.isEmpty) return;
    final lower = q.toLowerCase().replaceAll('ё', 'е');
    if (RegExp(r'похож[а-я]*\s+(?:позиц|парти)|аналог[а-я]*\s+(?:у|из|позиц|в\s+парти)|как играли гроссмейстеры|similar (?:positions|games)').hasMatch(lower)) {
      final topic = QueryIntentParser.parse(q).isEmpty ? '' : q;
      _c.remember(q);
        CoachScreen.open(context, similar: true, query: topic);
      return;
    }
    if (RegExp(r'мои ошибки|повторяющ[а-я]*\s+ошиб|трениров[а-я]*\s+(?:по|из|на)|задач[а-я]*\s+из\s+(?:мо|парти)|^тренер$').hasMatch(lower)) {
      _c.remember(q);
        CoachScreen.open(context);
      return;
    }
    if (_c.scope == SearchScope.engine) {
      if (StrategyGoal.routes(lower)) {
        CompassScreen.open(context, _c, q);
        return;
      }
      final own = RegExp(r'^(?:проверь(?:те)? (?:мой )?(?:план|идею)|мой план|check my plan)\s*[:—-]?\s*').firstMatch(lower);
      if (own != null) {
        StrategyScreen.open(context, _c, tab: StudyTab.test, query: q.substring(own.end));
        return;
      }
      if (RegExp(r'что (?:задумал|хочет|планирует|готовит) (?:соперник|противник)|чем угрожает|план[ыа]? соперника|угрозы соперника|opponent.s plan').hasMatch(lower)) {
        _c.remember(q);
        StrategyScreen.open(context, _c, tab: StudyTab.replies);
        return;
      }
      if (RegExp(r'карт[ау] (?:полей|позиции|стратег|возможност)|стратегическ[а-я]* карт|план на 1[0-5] ход|долгосрочн[а-я]* план|^диалог').hasMatch(lower)) {
        _c.remember(q);
        StrategyScreen.open(context, _c, tab: lower.startsWith('диалог') ? StudyTab.chat : StudyTab.plan);
        return;
      }
      if (RegExp(r'мой стиль|мой профиль').hasMatch(lower)) {
        _c.remember(q);
        CoachScreen.open(context);
        return;
      }
    }
    _query.text = q;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() => _editing = false);
    _c.setFilters(ResultFilters.none);
    _c.search(q);
  }

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final desktop = DesktopHost.of(context) != null;
    final editing = _editing || (!c.showsResults && !c.searching);
    return Scaffold(
      body: SafeArea(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (!desktop) Padding(
              padding: const EdgeInsets.fromLTRB(4, 4, 16, 4),
              child: Row(
                children: [
                  IconButton(
                    key: const Key('close-search'),
                    tooltip: 'Назад',
                    iconSize: 30,
                    icon: const Icon(Icons.arrow_back),
                    onPressed: () => Navigator.of(context).maybePop(),
                  ),
                  const SizedBox(width: 4),
                  Expanded(
                    child: Text(
                      'Поиск по описанию',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: AppTheme.big(22),
                    ),
                  ),
                ],
              ),
            ),
            // The chances stay in sight while searching and reading results.
            if (!desktop && (c.engineOn || c.gameOver != null))
              const Padding(
                padding: EdgeInsets.fromLTRB(16, 0, 16, 2),
                child: ChancesRow(key: Key('search-chances'), compact: true),
              ),
            if(!widget.submit || editing) Padding(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
              child: ScopeSegments(
                value: c.scope,
                onChanged: c.searching
                    ? null
                    : (s) {
                        c.setScope(s);
                        setState(() => _editing = true);
                      },
              ),
            ),
            Expanded(
              child: CustomScrollView(
                key: const Key('search-results'),
                slivers: [
                  if (editing)
                    SliverToBoxAdapter(
                      child: _QueryInput(controller: _query, scope: c.scope, onSubmit: _submit),
                    )
                  else
                    SliverToBoxAdapter(
                      child: _QueryTitle(
                        query: c.query,
                        reading: c.reading,
                        byModel: c.readingByModel,
                        onEdit: () => setState(() => _editing = true),
                      ),
                    ),
                  if (c.searching) const SliverToBoxAdapter(child: _ProgressCard()),
                  if (!editing || c.showsResults) const _Results(),
                  const SliverToBoxAdapter(child: SizedBox(height: 32)),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _IdeaCatalogue extends StatefulWidget {
  const _IdeaCatalogue();
  @override
  State<_IdeaCatalogue> createState() => _IdeaCatalogueState();
}

class _IdeaCatalogueState extends State<_IdeaCatalogue> {
  String filter = '';
  @override
  Widget build(BuildContext context) {
    final ids = QueryIntentParser.parse(filter).map((i) => i.id).toSet();
    final list = SearchPlanner.themes.where((id) =>
        ids.contains(id) || SearchPlanner.labelOf(id).replaceAll('ё', 'е').contains(filter)).toList()
      ..sort((a, b) => SearchPlanner.labelOf(a).compareTo(SearchPlanner.labelOf(b)));
    return Scaffold(
      appBar: AppBar(title: Text('Каталог · ${SearchPlanner.themes.length}')),
      body: SafeArea(child: Column(children: [
        Padding(padding: const EdgeInsets.all(14), child: TextField(
          key: const Key('idea-filter'),
          decoration: const InputDecoration(hintText: 'Название или синоним'),
          onChanged: (v) => setState(() => filter = v.toLowerCase().replaceAll('ё', 'е').trim()),
        )),
        Padding(padding: const EdgeInsets.symmetric(horizontal: 16),
          child: Text('Нажмите на тему, чтобы добавить её к запросу. Можно сочетать условия словами «и», «или» и «без».',
            style: AppTheme.body(14, color: AppTheme.muted))),
        if (list.isEmpty) const Text('Совпадений нет'),
        Expanded(child: ListView.builder(itemCount: list.length, itemBuilder: (_, i) {
          final label = SearchPlanner.labelOf(list[i]);
          return ListTile(key: Key('idea-${list[i]}'), title: Text(label), trailing: const Icon(Icons.add),
              onTap: () => Navigator.pop(context, label));
        })),
      ])),
    );
  }
}

/// Варианты · Партия · Мастера.
class ScopeSegments extends StatelessWidget {
  const ScopeSegments({super.key, required this.value, required this.onChanged});
  final SearchScope value;
  final ValueChanged<SearchScope>? onChanged;

  static const labels = {SearchScope.engine: 'Варианты', SearchScope.game: 'Партия', SearchScope.masters: 'Мастера'};

  @override
  Widget build(BuildContext context) {
    return Container(
      height: 56,
      decoration: BoxDecoration(
        color: AppTheme.surface,
        borderRadius: BorderRadius.circular(AppTheme.radius),
        border: const Border.fromBorderSide(AppTheme.outline),
      ),
      child: ClipRRect(
        borderRadius: BorderRadius.circular(AppTheme.radius - 2.5),
        child: Row(
          children: [
            for (final (i, s) in SearchScope.values.indexed) ...[
              if (i > 0) const VerticalDivider(width: 2.5, thickness: 2.5, color: AppTheme.ink),
              Expanded(
                child: Material(
                  color: s == value ? AppTheme.blue : Colors.transparent,
                  child: InkWell(
                    key: Key('scope-${s.name}'),
                    onTap: onChanged == null || s == value
                        ? null
                        : () {
                            HapticFeedback.selectionClick();
                            onChanged!(s);
                          },
                    child: Center(
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        child: Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 6),
                          child: Text(
                            labels[s]!,
                            style: AppTheme.body(
                              18,
                              weight: FontWeight.w700,
                              color: s == value ? Colors.white : AppTheme.ink,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _QueryInput extends StatelessWidget {
  const _QueryInput({required this.controller, required this.scope, required this.onSubmit});

  final TextEditingController controller;
  final SearchScope scope;
  final void Function([String?]) onSubmit;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          TextField(
            key: const Key('query-field'),
            controller: controller,
            autofocus: true,
            minLines: 2,
            maxLines: 4,
            textInputAction: TextInputAction.search,
            onSubmitted: (_) => onSubmit(),
            style: AppTheme.body(20, weight: FontWeight.w700),
            decoration: InputDecoration(hintText: SearchScreen.hints[scope], suffixIcon: IconButton(
              key: const Key('idea-catalogue'),
              tooltip: 'Каталог идей',
              icon: const Icon(Icons.menu_book_outlined),
              onPressed: () async {
                final term = await Navigator.of(context).push<String>(
                  MaterialPageRoute(builder: (_) => const _IdeaCatalogue()),
                );
                if (term == null || !context.mounted) return;
                final old = controller.text.trim();
                final value = old.isEmpty ? term : '$old и $term';
                controller.value = TextEditingValue(text: value, selection: TextSelection.collapsed(offset: value.length));
              },
            )),
          ),
          const SizedBox(height: 12),
          FilledButton.icon(
            key: const Key('search-button'),
            onPressed: () => onSubmit(),
            icon: const Icon(Icons.search, size: 22),
            label: const Text('Найти'),
            style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(50)),
          ),
          const SizedBox(height: 18),
          Text(
            'Например',
            style: AppTheme.body(15, color: AppTheme.muted, weight: FontWeight.w700),
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              for (final e in SearchScreen.examples[scope]!) ActionChip(label: Text(e), onPressed: () => onSubmit(e)),
              // A move of this position goes after it: fill, do not search.
              ActionChip(
                key: const Key('why-not-example'),
                avatar: const Icon(Icons.help_outline, size: 20),
                label: const Text('почему нельзя …?'),
                onPressed: () => controller.value = const TextEditingValue(
                  text: 'почему нельзя ',
                  selection: TextSelection.collapsed(offset: 14),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

/// «Модель поняла запрос как „жертва коня + атака на короля“ · сторона: белые»:
/// what was understood in quotes, the side after them.
String _understood(String reading, bool byModel) {
  final i = reading.indexOf(' · ');
  final what = i < 0 ? reading : reading.substring(0, i);
  final rest = i < 0 ? '' : reading.substring(i);
  return '${byModel ? 'Модель поняла' : 'Понял'} запрос как „$what“$rest';
}

class _QueryTitle extends StatelessWidget {
  const _QueryTitle({required this.query, required this.reading, required this.byModel, required this.onEdit});
  final String query;
  final String? reading;
  final bool byModel;
  final VoidCallback onEdit;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 4),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          InkWell(
            key: const Key('query-title'),
            onTap: onEdit,
            borderRadius: BorderRadius.circular(12),
            child: Text('«$query»', style: AppTheme.body(27, weight: FontWeight.w800, height: 1.2)),
          ),
          if (reading != null)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(
                _understood(reading!, byModel),
                key: const Key('plan-meaning'),
                style: AppTheme.body(17, color: AppTheme.muted),
              ),
            ),
        ],
      ),
    );
  }
}

/// Big percent, what is being done and a strip of cells: positions of the
/// game (found / checked / now / ahead) or steps of a search in the
/// position.
class _ProgressCard extends StatelessWidget {
  const _ProgressCard();

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final percent = c.searchPercent ?? 0;
    final scan = c.scanProgress;
    final stage =
        c.searchStage ??
        switch (c.phase) {
          SearchPhase.fetching => 'Запрос к базе мастеров',
          SearchPhase.ranking => context.read<LlmRegistry>().current?.name ?? 'Ранжирование',
          _ => 'Поиск',
        };
    final position = scan == null ? null : 'Позиция ${math.min(scan.$1 + 1, scan.$2)} из ${scan.$2}';
    return Container(
      margin: const EdgeInsets.fromLTRB(16, 16, 16, 8),
      padding: const EdgeInsets.fromLTRB(22, 18, 18, 20),
      decoration: BoxDecoration(color: AppTheme.surface, borderRadius: BorderRadius.circular(28)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: FittedBox(
                  fit: BoxFit.scaleDown,
                  alignment: Alignment.centerLeft,
                  child: Text(
                    '$percent %',
                    key: const Key('search-percent'),
                    style: AppTheme.big(60, color: AppTheme.blue),
                  ),
                ),
              ),
              const SizedBox(width: 12),
              OutlinedButton(key: const Key('cancel-search'), onPressed: c.cancelSearch, child: const Text('Отменить')),
            ],
          ),
          const SizedBox(height: 10),
          Text.rich(
            key: const Key('search-stage'),
            TextSpan(
              children: [
                if (position != null) ...[
                  TextSpan(
                    text: position,
                    style: const TextStyle(fontWeight: FontWeight.w800, color: AppTheme.ink),
                  ),
                  const TextSpan(text: ' · '),
                ],
                TextSpan(text: stage),
              ],
            ),
            style: AppTheme.body(17, color: AppTheme.muted),
          ),
          const SizedBox(height: 16),
          if (scan != null)
            _Cells(total: scan.$2, done: scan.$1, found: c.scanFound)
          else
            _Cells(total: c.searchSteps.length, done: c.searchStep ?? 0, found: const {}, labels: c.searchSteps),
          const SizedBox(height: 12),
          Wrap(
            spacing: 12,
            runSpacing: 6,
            children: [
              if (scan != null) const _Legend(color: AppTheme.blue, label: 'найдено'),
              _Legend(color: const Color(0xFF8D939F), label: scan != null ? 'проверено' : 'пройдено'),
              const _Legend(color: AppTheme.ink, label: 'сейчас'),
              const _Legend(color: Color(0xFFDCDFE6), label: 'впереди'),
            ],
          ),
        ],
      ),
    );
  }
}

class _Cells extends StatelessWidget {
  const _Cells({required this.total, required this.done, required this.found, this.labels});
  final int total;
  final int done;
  final Set<int> found;
  final List<String>? labels;

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, box) {
        const gap = 5.0;
        final n = math.max(1, total);
        final w = ((box.maxWidth - gap * (n - 1)) / n).clamp(3.0, 40.0);
        return SizedBox(
          height: 46,
          child: Row(
            key: const Key('progress-cells'),
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              for (var i = 0; i < n; i++) ...[if (i > 0) const SizedBox(width: gap), _cell(i, w)],
            ],
          ),
        );
      },
    );
  }

  Widget _cell(int i, double w) {
    final isFound = found.contains(i);
    final now = i == done;
    final color = isFound
        ? AppTheme.blue
        : now
        ? AppTheme.ink
        : i < done
        ? const Color(0xFF8D939F)
        : const Color(0xFFDCDFE6);
    final cell = AnimatedContainer(
      duration: const Duration(milliseconds: 200),
      width: w,
      height: isFound ? 42 : (now ? 34 : 24),
      decoration: BoxDecoration(color: color, borderRadius: BorderRadius.circular(math.min(8, w / 2))),
    );
    final label = labels?[i];
    return label == null ? cell : Tooltip(message: label, child: cell);
  }
}

class _Legend extends StatelessWidget {
  const _Legend({required this.color, required this.label});
  final Color color;
  final String label;

  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      Container(
        width: 16,
        height: 16,
        decoration: BoxDecoration(color: color, borderRadius: BorderRadius.circular(4)),
      ),
      const SizedBox(width: 6),
      Text(
        label,
        style: AppTheme.body(15, color: AppTheme.muted, weight: FontWeight.w600),
      ),
    ],
  );
}

/// Banners, the header «Найдено…», quick filters and the cards.
class _Results extends StatelessWidget {
  const _Results();

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final outcome = c.outcome;
    final moments = c.moments;
    final matches = c.visibleMatches;
    final visibleMoments = c.visibleMoments;
    final hiddenByFilters =
        c.filters.any &&
        ((outcome != null && outcome.matches.isNotEmpty && matches.isEmpty) ||
            (moments != null && moments.isNotEmpty && visibleMoments.isEmpty));
    final exact = outcome?.exact != false;
    final count = moments != null ? visibleMoments.length : matches.length;
    final showHeader = !c.searching && (outcome != null || moments != null);
    final live = c.searching && c.scope == SearchScope.game ? c.liveMoments : const <GameMoment>[];

    return SliverMainAxisGroup(
      slivers: [
        if (c.searchError != null)
          SliverToBoxAdapter(
            child: InfoBanner(color: AppTheme.red, text: c.searchError!),
          ),
        if (c.agentRoute case final r? when !c.searching && r.note != null)
          SliverToBoxAdapter(
            child: InfoBanner(
              key: const Key('agent-route-note'),
              color: AppTheme.blue,
              text: '${r.note} Ищу варианты по описанию.',
            ),
          )
        else if (c.agentRoute case final r? when !c.searching && r.byModel)
          SliverToBoxAdapter(child: AgentRouteLine(route: r)),
        if (!c.searching && (c.answering || c.agentAnswer != null))
          SliverToBoxAdapter(
            child: AgentAnswerCard(answer: c.agentAnswer, loading: c.answering),
          ),
        if (c.refining)
          SliverToBoxAdapter(
            child: InfoBanner(
              key: const Key('refining-note'),
              color: AppTheme.blue,
              text: 'Варианты подобраны по признакам; модель пишет названия и пояснения — карточки обновятся сами.',
            ),
          ),
        if (outcome?.fallbackReason != null)
          SliverToBoxAdapter(
            child: InfoBanner(
              color: AppTheme.blue,
              text: 'Модель недоступна (${outcome!.fallbackReason}) — ранжировано по признакам.',
            ),
          ),
        if (outcome?.planNote != null)
          SliverToBoxAdapter(
            child: InfoBanner(
              color: AppTheme.blue,
              text: 'Модель не составила задание (${outcome!.planNote}) — Stockfish искал по распознанным темам.',
            ),
          ),
        if (c.whyNotResult != null && !c.searching) SliverToBoxAdapter(child: WhyNotCard(result: c.whyNotResult!)),
        if (c.noveltyResult case final hunt? when !c.searching) ...[
          for (final note in hunt.notes)
            SliverToBoxAdapter(
              child: InfoBanner(color: AppTheme.orange, text: note),
            ),
          if (hunt.novelties.isEmpty)
            const SliverToBoxAdapter(
              child: InfoBanner(color: AppTheme.orange, text: 'Корректных ходов-кандидатов не нашлось.'),
            ),
          SliverList.builder(
            itemCount: hunt.novelties.length,
            itemBuilder: (context, i) => NoveltyCard(novelty: hunt.novelties[i], index: i),
          ),
        ],
        if (c.plansResult case final plans? when !c.searching) ...[
          SliverToBoxAdapter(
            child: Column(children: [
              PlanTree(result: plans),
              if (plans.practicalNote case final note?)
                InfoBanner(key: const Key('plans-practical-note'), color: AppTheme.blue, text: note),
              for (final (i, plan) in plans.plans.indexed) PlanCard(plan: plan, index: i),
            ]),
          ),
        ],
        if (outcome != null && outcome.intents.isEmpty && outcome.matches.isNotEmpty && !c.searching)
          const SliverToBoxAdapter(child: InfoBanner(color: AppTheme.orange,
            text: 'Тему запроса не удалось подтвердить. Показаны общие варианты. Уточните цель или выберите пример.')),
        if (outcome != null && outcome.exact == false && outcome.matches.isNotEmpty && !c.searching)
          SliverToBoxAdapter(
            child: InfoBanner(
              key: const Key('nearest-banner'),
              color: AppTheme.orange,
              text:
                  'Точного совпадения нет. Условия поиска — '
                  '${QueryIntent.describe(outcome.intents.where((i) => i.weight >= 0.7))}. Ближайшие:',
            ),
          ),
        if (showHeader)
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(16, 18, 16, 4),
              child: Text(
                moments != null ? _moments(count) : (exact ? _lines(count) : 'Ближайшие варианты'),
                key: const Key('results-header'),
                style: AppTheme.big(20),
              ),
            ),
          ),
        // A game search shows what it has found while it goes on.
        if (live.isNotEmpty) ...[
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(16, 18, 16, 4),
              child: Text(_moments(live.length), key: const Key('results-header'), style: AppTheme.big(20)),
            ),
          ),
          SliverList.builder(
            itemCount: live.length,
            itemBuilder: (context, i) => MomentCard(moment: live[i], index: i),
          ),
        ],
        if (showHeader && (count > 0 || hiddenByFilters)) const SliverToBoxAdapter(child: _Filters()),
        if (c.scope == SearchScope.masters && c.mastersInfo != null && outcome != null)
          SliverToBoxAdapter(child: _MastersMoves(info: c.mastersInfo!)),
        if (outcome != null && moments == null) ...[
          if (matches.isEmpty && !hiddenByFilters && !c.searching)
            SliverToBoxAdapter(
              child: _Empty(
                outcome.intents.isEmpty
                    ? 'Ничего не найдено'
                    : 'Ничего не найдено: ${QueryIntent.describe(outcome.intents)}',
              ),
            ),
          SliverList.builder(
            itemCount: matches.length,
            itemBuilder: (context, i) => MatchCard(match: matches[i], exact: exact),
          ),
          if (outcome.examined.isNotEmpty && !c.searching)
            SliverToBoxAdapter(
              child: Padding(
                key: const Key('examined'),
                padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
                child: Text(
                  '${outcome.plannedByModel ? 'По заданию модели' : 'По запросу'} Stockfish отдельно проверил: '
                  '${outcome.examined.join(', ')}'
                  '${outcome.rethought.isEmpty ? '' : '. Увидев проверку, модель добавила: ${outcome.rethought.join(', ')}'}',
                  style: AppTheme.body(15, color: AppTheme.muted),
                ),
              ),
            ),
        ],
        if (moments != null) ...[
          if (moments.isEmpty) const SliverToBoxAdapter(child: _Empty('В партии таких моментов не найдено')),
          SliverList.builder(
            itemCount: visibleMoments.length,
            itemBuilder: (context, i) => MomentCard(moment: visibleMoments[i], index: i),
          ),
        ],
        if (hiddenByFilters)
          SliverToBoxAdapter(
            child: _Empty('Всё скрыто фильтрами', action: ('Сбросить', () => c.setFilters(ResultFilters.none))),
          ),
      ],
    );
  }

  static String _plural(int n, String one, String few, String many) {
    final m10 = n % 10, m100 = n % 100;
    if (m10 == 1 && m100 != 11) return one;
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
    return many;
  }

  static String _moments(int n) => n == 0
      ? 'Моментов нет'
      : '${_plural(n, 'Найден', 'Найдено', 'Найдено')} $n ${_plural(n, 'момент', 'момента', 'моментов')}';

  static String _lines(int n) => n == 0
      ? 'Вариантов нет'
      : '${_plural(n, 'Найден', 'Найдено', 'Найдено')} $n ${_plural(n, 'вариант', 'варианта', 'вариантов')}';
}

class _Filters extends StatelessWidget {
  const _Filters();

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final f = c.filters;
    Widget chip(String key, String label, bool on, ValueChanged<bool> set) =>
        FilterChip(key: Key(key), label: Text(label), selected: on, showCheckmark: false, onSelected: set);
    return SizedBox(
      height: 56,
      child: ListView(
        scrollDirection: Axis.horizontal,
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 4),
        children: [
          chip('filter-not-worse', 'не хуже −0,5', f.notWorse, (v) => c.setFilters(f.copyWith(notWorse: v))),
          const SizedBox(width: 8),
          chip('filter-short', 'до 8 ходов', f.short, (v) => c.setFilters(f.copyWith(short: v))),
          const SizedBox(width: 8),
          chip('filter-forcing', 'форсированные', f.forcing, (v) => c.setFilters(f.copyWith(forcing: v))),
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
      height: 76,
      child: ListView.separated(
        scrollDirection: Axis.horizontal,
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
        itemCount: info.moves.length,
        separatorBuilder: (_, _) => const SizedBox(width: 8),
        itemBuilder: (context, i) {
          final m = info.moves[i];
          final total = m.white + m.draws + m.black;
          return Material(
            color: AppTheme.surface,
            borderRadius: BorderRadius.circular(16),
            child: InkWell(
              borderRadius: BorderRadius.circular(16),
              onTap: () {
                final move = Move.parse(m.uci);
                if (move != null) c.playMove(move);
              },
              child: Container(
                width: 96,
                padding: const EdgeInsets.fromLTRB(12, 8, 12, 10),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Text(m.san, style: AppTheme.notation.copyWith(fontSize: 18, fontWeight: FontWeight.w800)),
                        const Spacer(),
                        Text(_count(m.total), style: AppTheme.body(13, color: AppTheme.muted)),
                      ],
                    ),
                    const Spacer(),
                    if (total > 0)
                      ClipRRect(
                        borderRadius: BorderRadius.circular(3),
                        child: SizedBox(
                          height: 6,
                          child: Row(
                            children: [
                              if (m.white > 0)
                                Expanded(
                                  flex: m.white,
                                  child: Container(color: AppTheme.grey),
                                ),
                              if (m.draws > 0)
                                Expanded(
                                  flex: m.draws,
                                  child: Container(color: AppTheme.faint),
                                ),
                              if (m.black > 0)
                                Expanded(
                                  flex: m.black,
                                  child: Container(color: AppTheme.ink),
                                ),
                            ],
                          ),
                        ),
                      ),
                  ],
                ),
              ),
            ),
          );
        },
      ),
    );
  }

  static String _count(int n) => n >= 1000 ? '${(n / 1000).toStringAsFixed(n >= 10000 ? 0 : 1)}k' : '$n';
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
          child: Text(text, style: AppTheme.body(17, color: AppTheme.muted)),
        ),
        if (action != null) TextButton(onPressed: action!.$2, child: Text(action!.$1)),
      ],
    ),
  );
}

class InfoBanner extends StatelessWidget {
  const InfoBanner({super.key, required this.color, required this.text});
  final Color color;
  final String text;

  @override
  Widget build(BuildContext context) {
    return Container(
      margin: const EdgeInsets.fromLTRB(16, 10, 16, 2),
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 12),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.10),
        borderRadius: BorderRadius.circular(18),
        border: Border(left: BorderSide(color: color, width: 5)),
      ),
      child: Text(text, style: AppTheme.body(16, weight: FontWeight.w600)),
    );
  }
}
