import 'dart:math' as math;

import 'package:chessground/chessground.dart' hide Piece;
import 'package:dartchess/dartchess.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/cancel_token.dart';
import '../../core/chess/line_validator.dart';
import '../../core/plans/plan_comparer.dart';
import '../../core/plans/strategy_lab.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'line_study_screen.dart';
import '../widgets/desktop_host.dart';
import 'compass_screen.dart';
import '../widgets/board_view.dart';

enum StudyTab {
  plan('План'), replies('Соперник'), test('Мой план'), chat('Диалог');
  const StudyTab(this.label);
  final String label;
}

class StrategyScreen extends StatefulWidget {
  const StrategyScreen(this.controller, {super.key, this.study, this.index, this.initial = StudyTab.plan, this.query = ''});
  final AnalysisController controller;
  final int? index;
  final ValidatedLine? study;
  final StudyTab initial;
  final String query;

  static Future<void> open(BuildContext context, AnalysisController c,
      {int? index, ValidatedLine? study, StudyTab tab = StudyTab.plan, String query = ''}) {
    if (study == null && (tab==StudyTab.chat || tab==StudyTab.replies)) {
      return LineStudyScreen.open(context,c,page:tab==StudyTab.chat ? StudyPage.chat : StudyPage.opponent);
    }
    return DesktopHost.open(context, DeskTool.study,
          StrategyScreen(c, index: index, study: study, initial: study==null ? tab : StudyTab.chat, query: query));
  }

  @override
  State<StrategyScreen> createState() => _StrategyState();
}

class _StrategyState extends State<StrategyScreen> {
  late final c = widget.controller;
  late final root = c.fen;
  late final dialog = PlanDialogue(root);
  late StudyTab tab = widget.initial;
  final goal = TextEditingController(), moves = TextEditingController(), question = TextEditingController();
  final scroll = ScrollController();
  final layers = <MapLayer>{MapLayer.route, MapLayer.key};
  static const colors = [AppTheme.blue, AppTheme.orange, AppTheme.red, AppTheme.green, Color(0xFF7836BC)];
  final cache = <(int, PlanRisk), Horizon>{};
  PlanComparison? comparison;
  int index = 0, ply = 0;
  List<CounterPlan>? replies;
  PlanCheck? check;
  int replyAt = 0;
  ValidatedLine? replyLine;
  PlanRisk risk = PlanRisk.medium;
  CancelToken? token;
  String? error;
  String progress = '';
  bool get busy => token != null;
  Plan get plan => comparison!.plans[index];
  PlanRoute get route => plan.routes[risk.index];
  Horizon? get horizon => cache[(index, risk)];
  ValidatedLine get path => horizon?.line ?? route.line;
  String get title => '${plan.title} · ${route.goal}';
  String get aim => '$title. ${plan.idea} ${route.steps}';
  ValidatedLine? get display => switch (tab) {
    StudyTab.chat => dialog.branch,
    StudyTab.test => check?.line,
    StudyTab.replies when replyLine != null => replyLine,
    _ => comparison == null ? null : path,
  };

  @override
  void initState() {
    super.initState();
    if(widget.study case final line?) {
      final task=CounterPlan(line).idea;
      dialog.select(line,aim:task.idea,risk:task.routes[task.risk.index].watch);
      return;
    }
    WidgetsBinding.instance.addPostFrameCallback((_) { if (mounted) _init(); });
  }

  @override
  void dispose() {
    token?.cancel();
    for (final input in [goal, moves, question]) { input.dispose(); }
    scroll.dispose();
    super.dispose();
  }

  void _report(String s) {
    if (mounted) setState(() => progress = s);
  }

  Future<void> _run(String message, Future<void> Function(StrategyLab) task) async {
    if (busy) return;
    final t = CancelToken();
    setState(() {
      token = t;
      error = null;
      progress = message;
    });
    try {
      if (c.fen != root) throw const FormatException('Позиция изменилась. Откройте разбор заново.');
      if (AnalysisController.gameOverOf(root) case final end?) throw FormatException(end.text);
      await c.inStrategy(t, task);
    } on FormatException catch (e) {
      error = e.message;
    } catch (e) {
      error = e is StateError ? e.message : 'Не удалось завершить расчёт. Попробуйте ещё раз.';
    } finally {
      if (mounted) setState(() {
        token = null;
        if (t.isCancelled) error = 'Расчёт остановлен.';
      });
    }
  }

  Future<void> _init() async {
    final q = widget.query.trim();
    if (tab == StudyTab.test) {
      if (q.isEmpty) return;
      final list = PlanDialogue.tokens(q);
      if (list.every(PlanDialogue.looksLikeMove)) {
        moves.text = q;
      } else {
        goal.text = q;
      }
      await _verify();
      return;
    }
    await _run('Сравниваю планы', (lab) async {
      try { await c.style.read(); } catch (_) {}
      if (lab.cancel.isCancelled) return;
      final old = c.plansResult;
      final result = old != null && old.fen == root ? old : await lab.compare(root, c.style.preference, _report);
      if (!mounted || lab.cancel.isCancelled) return;
      c.remember('Разбор планов',answer:result.recommendation,lines:[for(final p in result.plans)p.line]);
      comparison = result;
      index = widget.index ?? result.plans.indexOf(result.recommended);
      final preferred = result.sharpness?.onlyMove == true || plan.line.score.isMate
          ? null : result.preference ?? c.style.preference;
      final regular = plan.routes.where((r) => r.cost == 0).firstOrNull?.style ?? PlanRisk.medium;
      risk = widget.index != null ? c.selectedRoute(index).style :
          preferred != null && plan.routes[preferred.index].matchesStyle &&
          (plan.routes[preferred.index].cost ?? 0) <= 35 ? preferred : regular;
      dialog.select(route.line);
      if (tab == StudyTab.replies) {
        await _counter(lab, 0);
      } else if (tab == StudyTab.plan) {
        await _extend(lab);
      }
    });
  }

  Future<void> _extend(StrategyLab lab) async {
    final key = (index, risk);
    final h = cache[key] ?? await Horizon.build(route.line, lab.analyse, lab.config, lab.cancel,
        progress: (n) => _report('Строю план · $n из 15'));
    if (!mounted || lab.cancel.isCancelled) return;
    cache[key] = h;
    dialog.select(h.line);
  }

  Future<void> _counter(StrategyLab lab, int at) async {
    _report('Сравниваю ответы на ${path.san[at]}');
    final r = await CounterPlan.after(path.fens[at], lab.analyse, lab.config, lab.cancel);
    if (!mounted || lab.cancel.isCancelled) return;
    replies = r;
    replyLine = r.isEmpty ? path : ValidatedLine(
      lineId: path.lineId, startFen: root, score: r.first.line.score, depth: r.first.line.depth,
      truncated: false, uci: [...path.uci.take(at + 1), ...r.first.line.uci],
      san: [...path.san.take(at + 1), ...r.first.line.san],
      fens: [...path.fens.take(at + 1), ...r.first.line.fens]);
    replyAt = at;
    ply = at + 1;
    layers..clear()..add(MapLayer.reply);
  }

  void _choose(int n, PlanRisk level) {
    setState(() {
      index = n;
      risk = level;
      replies = null;
      replyLine = null;
      replyAt = ply = 0;
      error = null;
      dialog.select(path);
      dialog.history.clear();
    });
    if (tab == StudyTab.replies) {
      _run('Ищу ответы', (lab) => _counter(lab, 0));
    } else {
      _run('Продлеваю расчёт', _extend);
    }
  }

  void _switch(StudyTab next) {
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      error = null;
      tab = next;
      layers..clear()..add(next == StudyTab.replies || next == StudyTab.chat && dialog.opponent
          ? MapLayer.reply : MapLayer.route);
      ply = next == StudyTab.chat ? dialog.cursor : next == StudyTab.replies ? replyAt + 1 : 0;
      if (display == null) ply = 0;
      if (tab == StudyTab.replies && replies == null) ply = 0;
    });
    if (comparison == null && (tab == StudyTab.plan || tab == StudyTab.replies || dialog.branch == null && tab == StudyTab.chat)) {
      _init();
    } else if (tab == StudyTab.replies && replies == null) {
      _run('Ищу ответы', (lab) => _counter(lab, 0));
    } else if (tab == StudyTab.plan && horizon == null) {
      _run('Продлеваю расчёт', _extend);
    }
  }

  Future<void> _verify() async {
    FocusManager.instance.primaryFocus?.unfocus();
    final own = PlanDialogue.tokens(moves.text);
    final note=c.remember(['Проверка плана',goal.text.trim(),moves.text.trim()].where((v)=>v.isNotEmpty).join(' · '));
    setState(() { check = null; ply = 0; });
    await _run('Проверяю ваши ходы против ответов Stockfish', (lab) async {
      final result = await lab.check(root, goal: goal.text.trim(), moves: own);
      if (!mounted || lab.cancel.isCancelled) return;
      note.answer=result.summary;
      note.lines=[result.line];
      c.journal.save();
      check = result;
      dialog.select(result.line, aim: result.summary, risk: result.summary);
      dialog.lastGoal = result.goal;
      dialog.history.clear();
    });
  }

  void _ask(String text) {
    if (text.trim().isEmpty || busy || dialog.branch == null) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final note=c.remember(text,lines:[dialog.branch!],ply:dialog.cursor);
    _run('Проверяю вариант', (lab) async {
      final reply=await dialog.ask(text, lab, style: c.style.summary,
          plan: comparison == null ? check?.summary ?? dialog.focus ?? '' : aim,
          watch: comparison == null ? check?.summary ?? dialog.warning ?? '' : route.watch);
      if (!mounted || lab.cancel.isCancelled) return;
      note.answer=reply;
      note.lines=[dialog.branch!];
      note.ply=dialog.cursor;
      c.journal.save();
      question.clear();
      ply = dialog.cursor;
    });
  }

  void _jump(int n) {
    setState(() {
      ply = n;
      if (tab == StudyTab.chat) dialog.cursor = ply;
    });
  }

  void _top() {
    if (scroll.hasClients) scroll.animateTo(0, duration: const Duration(milliseconds: 220), curve: Curves.easeOut);
  }

  Widget _board(ValidatedLine l) {
    final fen = ply == 0 ? l.startFen : l.fens[ply - 1];
    final reverse = tab == StudyTab.chat && dialog.opponent;
    final marks = strategyMap(l, ply).map((m) {
      if (!reverse || (m.layer != MapLayer.route && m.layer != MapLayer.reply)) return m;
      return (layer: m.layer == MapLayer.reply ? MapLayer.route : MapLayer.reply,
          from: m.from, to: m.to, note: m.note);
    }).where((m) => layers.contains(m.layer)).toList();
    final size = math.min(MediaQuery.sizeOf(context).width - 32, 406.0);
    return Column(children: [
      ClipRRect(borderRadius: BorderRadius.circular(14), child: StaticChessboard(
        key: const Key('strategy-map'), size: size, fen: fen, orientation: c.flipped ? Side.black : Side.white,
        settings: StaticChessboardSettings.fromBoardSettings(BoardView.settings),
        lastMove: ply == 0 ? null : Move.parse(l.uci[ply - 1]),
        shapes: <Shape>{
          for (final m in marks)
            if (m.to == null) Circle(color: colors[m.layer.index], orig: m.from, scale: .75)
            else Arrow(color: colors[m.layer.index], orig: m.from, dest: m.to!, scale: .8),
        },
      )),
      Row(children: [
        IconButton(onPressed: ply == 0 || busy ? null : () => _jump(0), icon: const Icon(Icons.first_page)),
        IconButton(onPressed: ply == 0 || busy ? null : () => _jump(ply - 1), icon: const Icon(Icons.chevron_left)),
        Expanded(child: Text(ply == 0 ? 'Начало' : '${SanFormatter.moveLabel(l.startFen, ply - 1)} ${l.san[ply - 1]}',
            textAlign: TextAlign.center, style: AppTheme.notation)),
        IconButton(key: const Key('study-next'), onPressed: busy || ply >= l.uci.length ? null : () => _jump(ply + 1),
            icon: const Icon(Icons.chevron_right)),
        IconButton(onPressed: busy || ply >= l.uci.length ? null : () => _jump(l.uci.length), icon: const Icon(Icons.last_page)),
      ]),
      Wrap(spacing: 5, children: [
        for (final layer in MapLayer.values)
          FilterChip(key: Key('layer-${layer.name}'), selected: layers.contains(layer), showCheckmark: false,
              avatar: Icon(Icons.circle, size: 15, color: colors[layer.index]),
              label: Text(layer.label), onSelected: (add) => setState(() {
                if (add) { layers.add(layer); } else { layers.remove(layer); }
              })),
      ]),
      if (marks.isNotEmpty) Text(marks.map((m) => m.note).join('  ·  '), style: AppTheme.body(14)),
      if (layers.contains(MapLayer.breaks)) _hint('Показаны возможные контакты пешек. Проверьте их через «Мой план».'),
      if (marks.isEmpty) _hint('Нет отметок для выбранных слоёв в этой позиции.'),
    ]);
  }

  Widget _hint(String text) => Padding(padding: const EdgeInsets.symmetric(vertical: 6),
      child: Text(text, style: AppTheme.body(14, color: AppTheme.muted)));
  Widget _box(String title, List<Widget> children) => Container(
    margin: const EdgeInsets.only(top: 12), padding: const EdgeInsets.all(14),
    decoration: BoxDecoration(color: AppTheme.surface, borderRadius: BorderRadius.circular(16)),
    child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      Text(title, style: AppTheme.body(17, weight: FontWeight.w800)), const SizedBox(height: 6), ...children,
    ]),
  );

  List<Widget> _selectors() => [
    Wrap(spacing: 6, children: [
      for (final (n, p) in comparison!.plans.indexed)
        ChoiceChip(label: Text('План ${p.letter}'), selected: index == n, showCheckmark: false,
            onSelected: busy ? null : (_) => _choose(n, risk)),
    ]),
    Text(title, style: AppTheme.body(17, weight: FontWeight.w800)),
    Wrap(spacing: 6, children: [
      for (final r in PlanRisk.values)
        ChoiceChip(label: Text(const ['Низкий', 'Средний', 'Высокий'][r.index]), selected: r == risk,
            showCheckmark: false, onSelected: busy ? null : (_) => _choose(index, r)),
    ]),
    _hint('Риск на входе · ${plan.risk.label}. Выше выбирается риск продолжения.'),
    _hint(route.status),
  ];

  List<Widget> _stages() => [
    _box('Оценка позиции', [
      Text(comparison!.diagnosis), _hint(comparison!.recommendation),
      if (c.style.preference != null) Text(c.style.summary, style: AppTheme.body(14)),
    ]),
    _box('Цель · ${route.goal}', [Text(plan.idea), _hint(route.steps), Text(route.watch)]),
    if (horizon case final h?) ...[
      _hint('${h.stop} · своих ходов ${h.turns}. Это пример при показанных ответах.'),
      for (final stage in h.stages)
        _box(stage.title, [
          Text(stage.detail),
          _hint(stage.change),
          TextButton(onPressed: () { _jump(stage.ply); _top(); },
              child: Text('К позиции · ${SanFormatter.moveLabel(path.startFen, stage.ply)} ${path.san[stage.ply]}')),
        ]),
    ],
    _box('Весь вариант', [Text(path.formatted(), style: AppTheme.notation)]),
  ];

  List<Widget> _opponent() => [
    _hint('Выберите свой ход. Движок проверит до трёх ответов из позиции после него.'),
    Wrap(spacing: 6, children: [
      for (var n = 0; n < path.san.length; n += 2)
        ChoiceChip(selected: replyAt == n, showCheckmark: false, label: Text('${SanFormatter.moveLabel(root,n)} ${path.san[n]}'),
          onSelected: busy ? null : (_) => _run('Ищу ответы', (lab) => _counter(lab, n))),
    ]),
    if (replies?.isEmpty == true) _hint('Продолжения нет. Проверьте, не завершилась ли партия.'),
    for (final (n, r) in (replies ?? const <CounterPlan>[]).indexed)
      _box('${n == 0 ? 'Основной ответ' : 'Альтернатива'} · ${r.line.san.first}', [
        Text(r.goal), _hint(r.defence),
        Text(r.line.formatted(maxPlies: 6), style: AppTheme.notation),
        TextButton(onPressed: busy ? null : () {
          dialog.select(r.line, theirTurn: true, aim: r.goal, risk: r.defence);
          dialog.history.clear();
          _switch(StudyTab.chat);
          _top();
        }, child: const Text('Разобрать эту ветку')),
      ]),
  ];

  List<Widget> _verifyPanel() => [
    _hint('Укажите идею словами, ходы или оба поля. Вводите только свои ходы через пробел. За соперника отвечает Stockfish.'),
    TextField(key: const Key('own-goal'), controller: goal, enabled: !busy,
        decoration: const InputDecoration(labelText: 'Цель', hintText: 'Сдвоить ладьи без жертвы')),
    const SizedBox(height: 8),
    TextField(key: const Key('own-moves'), controller: moves, enabled: !busy,
        decoration: const InputDecoration(labelText: 'До 15 своих ходов', hintText: 'e4 Nf3 Bc4')),
    const SizedBox(height: 10),
    FilledButton(key: const Key('verify-plan'), onPressed: busy ? null : _verify, child: const Text('Проверить план')),
    if (check case final result?) ...[
      _box('Разбор замысла', [Text(result.summary), _hint(result.line.formatted()),
        TextButton(onPressed: () {
          dialog.select(result.line, aim: result.summary, risk: result.summary);
          dialog.lastGoal = result.goal;
          _switch(StudyTab.chat);
          _top();
        }, child: const Text('Обсудить результат'))]),
      for (final (n, s) in result.steps.indexed)
        _box(s.headline, [
          if (s.refutation.isNotEmpty) Text('Ответ · ${s.refutation}'),
          for (final reason in s.reasons.take(2)) _hint(reason.text),
          if (s.san != s.bestSan) Text('Сильнее по расчёту · ${s.best.formatted(maxPlies: 6)}'),
          TextButton(onPressed: () { _jump(n * 2); _top(); }, child: const Text('К этому решению')),
        ]),
    ],
  ];

  List<Widget> _chat() => [
    _hint('Задайте вопрос о позиции на доске.'),
    if (c.llm.current case final model? when !model.isLocal)
      _hint('Для уточнения свободных вопросов используем ${model.name}. Ему доступны факты этой ветки и до четырёх предыдущих вопросов с ответами.'),
    TextField(key: const Key('study-question'), controller: question, enabled: !busy,
        onSubmitted: _ask, textInputAction: TextInputAction.send,
        decoration: InputDecoration(hintText: 'А если он сыграет c5?', suffixIcon: IconButton(
            key: const Key('study-send'), icon: const Icon(Icons.send), onPressed: () => _ask(question.text)))),
    Wrap(spacing: 5, children: [
      for (final prompt in ['Что дальше?', 'Почему?', 'Чем угрожает соперник?', 'Где слабости?', 'Какой риск?', 'Мой стиль'])
        ActionChip(label: Text(prompt), onPressed: busy ? null : () => _ask(prompt)),
    ]),
    if (dialog.history.isNotEmpty) _box(dialog.history.last.$1, [Text(dialog.history.last.$2)]),
  ];

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: DesktopHost.of(context)!=null ? null : AppBar(title: Text('Стратегия', style: AppTheme.big(20))),
    body: SafeArea(child: SingleChildScrollView(controller: scroll, padding: const EdgeInsets.fromLTRB(16, 2, 16, 30),
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Wrap(spacing: 6, children: [
            for (final t in StudyTab.values)
              ChoiceChip(key: Key('study-${t.name}'), selected: tab == t, label: Text(t.label),
                showCheckmark: false, onSelected: busy ? null : (_) => _switch(t)),
          ]),
          if (tab == StudyTab.plan && DesktopHost.of(context)==null)
            OutlinedButton(onPressed: busy?null:()=>CompassScreen.open(context,c),
                child: const Text('Компас · дерево и поиск по цели')),
          if (busy) ...[
            const LinearProgressIndicator(),
            TextButton(onPressed: token!.cancel, child: Text('$progress · Стоп')),
          ],
          if (error != null) ...[
            Text(error!, style: AppTheme.body(15, color: AppTheme.red)),
            if (tab != StudyTab.test && !busy)
              TextButton(onPressed: comparison == null ? _init : () => _switch(tab), child: const Text('Повторить')),
          ],
          if (comparison != null && (tab == StudyTab.plan || tab == StudyTab.replies)) ..._selectors(),
          if (display case final current? when current.startFen==root)
            TextButton.icon(key:const Key('open-line-study'),icon:const Icon(Icons.compare_outlined),
              label:const Text('Две доски и диалог'),
              onPressed:busy ? null : ()=>LineStudyScreen.open(context,c,line:current,start:ply)),
          if (tab == StudyTab.chat && dialog.branch != null) ..._chat(),
          if (display case final line?) _board(line),
          if (tab == StudyTab.chat)
            for (final turn in dialog.history.reversed.skip(1)) _box(turn.$1, [Text(turn.$2)]),
          if (tab == StudyTab.test) ..._verifyPanel(),
          if (comparison != null && tab == StudyTab.plan) ..._stages(),
          if (comparison != null && tab == StudyTab.replies) ..._opponent(),
        ]))),
  );
}
