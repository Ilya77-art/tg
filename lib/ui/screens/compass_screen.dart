import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../core/cancel_token.dart';
import '../../core/chess/line_validator.dart';
import '../../core/plans/compass.dart';
import '../../core/features/position_feature_extractor.dart';
import '../../core/plans/plan_comparer.dart';
import '../../core/plans/strategy_goal.dart';
import '../../core/search/why_not.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/chess_text.dart';
import '../../state/study_log.dart';
import 'line_study_screen.dart';
import 'position_screen.dart';
import 'strategy_desk.dart';
import '../../core/plans/position_lens.dart';
import '../widgets/desktop_host.dart';
import '../widgets/board_view.dart';
import 'strategy_screen.dart';

/// Open on the controller's position. No operation changes the user's game.
class CompassScreen extends StatefulWidget {
  const CompassScreen(this.controller,this.initial,{super.key});
  final AnalysisController controller;
  final String initial;

  static Future<void> open(BuildContext context, AnalysisController controller, [String query='']) =>
      DesktopHost.open(context, DeskTool.plans, CompassScreen(controller,query));

  @override
  State<CompassScreen> createState()=>_CompassState();
}

enum _Section { plan, tree, compare }

class _CompassState extends State<CompassScreen> {
  _Section section = _Section.plan;
  late final c=widget.controller;
  late final fen=c.fen;
  late final field=TextEditingController(text:widget.initial);
  final scroll=ScrollController();
  CancelToken? job;
  String progress='';
  String? error;
  CompassResult? result;
  int selected=0, ply=0;
  ValidatedLine? shown;
  String caption='';
  StrategyGoal? parsed;
  PlanRisk? level;
  List<ReplyNode> trail=[];
  PathResult? alternative;
  bool get busy=>job!=null;
  StrategyOption get option=>result!.options[selected];
  StrategyGoal get goal=>result!.goal;
  static const shortcuts = [
    ('tree', Icons.account_tree_outlined, 'Дерево решений', 'Проверить ответы соперника', 'Дерево решений'),
    ('hidden', Icons.lightbulb_outline, 'Скрытые ресурсы', 'Найти неочевидные возможности', 'Скрытые ресурсы'),
    ('easy', Icons.check_circle_outline, 'Простой план', 'Легче найти следующие ходы', 'Простой в исполнении план'),
    ('pressure', Icons.bolt_outlined, 'Давление', 'Сложнее защищаться сопернику', 'Психологическое давление'),
  ];

  @override
  void initState() {
    super.initState();
    if(widget.initial.isNotEmpty) WidgetsBinding.instance.addPostFrameCallback((_) {if(mounted) _find();});
  }

  @override
  void dispose() {
    job?.cancel();
    scroll.dispose();
    field.dispose();
    super.dispose();
  }

  Future<void> _run(Future<void> Function(Compass) task) async {
    if(busy) return;
    _top();
    final token=CancelToken();
    setState(() {job=token; progress='Подготовка'; error=null;});
    try {
      if(c.fen!=fen) throw const FormatException('Позиция изменилась. Откройте расчёт заново.');
      if(AnalysisController.gameOverOf(fen) case final end?) throw FormatException(end.text);
      await c.inStrategy(token,(lab)=>task(Compass(lab,(message) {
        if(mounted && !token.isCancelled) setState(()=>progress=message);
      })));
    } on FormatException catch(e) {
      error=e.message;
    } catch(e) {
      error=e is StateError ? e.message : 'Движок не закончил расчёт. Попробуйте ещё раз.';
    } finally {
      if(mounted) setState(() { job=null; if(token.isCancelled) error='Расчёт остановлен.'; });
    }
  }

  void _top() {
    if(scroll.hasClients) scroll.animateTo(0,duration:const Duration(milliseconds:200),curve:Curves.easeOut);
  }

  Future<void> _find() async {
    if(busy) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final tab=LensTab.values.where((v)=>v.name==PositionLens.topic(field.text)).firstOrNull;
    if(tab!=null) {
      await PositionScreen.open(context,c,tab:tab);
      return;
    }
    final note=c.remember(field.text.trim().isEmpty?'Подобрать планы':field.text.trim());
    setState(() {result=null; shown=null; parsed=null;});
    await _run((engine) async {
      final g=StrategyGoal.parse(field.text);
      if(field.text.trim().isNotEmpty && !g.hasGoal && !g.prefersPractical && g.style==null &&
          g.limitCp==null && g.preferred.isEmpty && !StrategyGoal.routes(field.text)) {
        throw const FormatException('Не понял цель. Выберите пример или укажите фигуру и поле.');
      }
      parsed=g;
      try { await c.style.read(); } catch (_) {}
      final data=await engine.run(fen,g,preference:c.style.preference);
      if(!mounted || engine.lab.cancel.isCancelled) return;
      result=data;
      note.answer=[data.diagnosis,for(final o in data.options) '${o.plan.title} · ${o.plan.idea}'].join('\n');
      note.lines=[for(final o in data.options) o.path.line];
      c.journal.save();
      if(data.options.isNotEmpty) {
        _choose(0);
        if(g.text.toLowerCase().startsWith('дерево')) section=_Section.tree;
        if(g.pressure || g.easy) section=_Section.compare;
      }
    });
  }

  void _choose(int i) {
    selected=i;
    level=null;
    alternative=null;
    trail=[];
    _show(option.path, 'Основная защита');
  }

  void _preview(ValidatedLine line, int index) {
    DesktopHost.read(context)?.focusBoard();
    c.previewStudy(line,index);
  }

  void _show(PathResult path,String title,{PlanRisk? style}) {
    section=_Section.plan;
    level=style;
    alternative=path;
    shown=path.line;
    caption=title;
    if(style!=null || title!='Основная защита') {
      c.remember('${option.plan.title} · ${style?.label??title}',answer:option.plan.idea,lines:[path.line]);
    }
    ply=goal.future ? path.line.uci.length : 0;
    if (DesktopHost.read(context)?.active == DeskTool.plans) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && shown==path.line && result!=null && DesktopHost.read(context)?.active==DeskTool.plans) {
          _preview(path.line,ply);
        }
      });
    }
  }

  bool _withinGoal(PlanRoute route) => route.pivot != null &&
      (goal.latest == null || route.pivot! < goal.latest! * 2) &&
      (goal.limitCp == null || option.path.cost + (route.cost ?? 0) <= goal.limitCp!);

  String _status(PlanRoute route) {
    if (route.conditional) return route.status;
    if (goal.latest != null && route.pivot! >= goal.latest!*2) return 'Развилка позже указанного срока';
    if (!_withinGoal(route)) return 'Превышает допустимую потерю оценки';
    return route.status;
  }

  void _selectLevel(PlanRisk risk) {
    final r=option.plan.routes[risk.index];
    if(!_withinGoal(r)) {
      setState(() {
        trail=[];
        _show(option.path,'Общая линия',style:risk);
      });
      return;
    }
    _run((engine) async {
      final path=await engine.assess(r.line,goal,option.path.cost+(r.cost??0),minPlies:r.pivot!+1);
      if(!mounted || engine.lab.cancel.isCancelled) return;
      trail=[];
      _show(path,r.evidence?.risk?.label ?? 'Вариант продолжения',style:risk);
      _top();
    });
  }

  Future<void> _deeper(ReplyNode node) async {
    if(node.children.isEmpty) {
      await _run((engine) async {
        final next=await engine.expand(node,goal);
        if(mounted && !engine.lab.cancel.isCancelled) node.children.addAll(next);
      });
    }
    if(!mounted || node.children.isEmpty) return;
    setState(() {
      level=null;
      alternative=null;
      trail.add(node);
      _show(node.path,node.condition);
      section=_Section.tree;
      ply=node.index+2;
    });
    _top();
  }

  void _desk({bool compare=false}) {
    StrategyDesk.open(context,c,result:result,index:result==null?0:selected,compare:compare);
  }

  Widget _body(String s,{Color? color}) => Padding(padding:const EdgeInsets.symmetric(vertical:4),
      child:ChessText(s,c,line:shown,fen:fen,style:AppTheme.body(15,color:color??AppTheme.ink)));
  Widget _title(String s)=>Padding(padding:const EdgeInsets.only(top:14,bottom:6),
      child:Text(s,style:AppTheme.big(16)));
  Widget _card(List<Widget> children)=>Container(
    margin:const EdgeInsets.symmetric(vertical:6),padding:const EdgeInsets.all(14),
    decoration:BoxDecoration(color:AppTheme.surface,borderRadius:BorderRadius.circular(16)),
    child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:children),
  );

  Widget _studyButton(ValidatedLine line) => TextButton.icon(
    key:const Key('compare-plan'),icon:const Icon(Icons.compare_outlined,size:17),
    label:const Text('Две доски и диалог'),
    onPressed:busy?null:()=>LineStudyScreen.open(context,c,line:line,goal:goal,
      start:identical(c.previewLine,line) ? c.previewPly : ply,
      cost:(alternative ?? option.path).cost));

  Widget _replay(ValidatedLine line) {
    if (DesktopHost.of(context)!=null) {
      return ListenableBuilder(listenable:c, builder:(_,_) => Wrap(spacing:4,runSpacing:4,children:[
        for (final (i,san) in line.san.indexed)
          TextButton(
            key:Key('plan-ply-$i'),
            onPressed:() => _preview(line,i+1),
            style:TextButton.styleFrom(
              backgroundColor:identical(c.previewLine,line) && c.previewPly==i+1 ? AppTheme.blue:AppTheme.grey,
              foregroundColor:identical(c.previewLine,line) && c.previewPly==i+1 ? Colors.white:AppTheme.ink,
              minimumSize:const Size(32,32),tapTargetSize:MaterialTapTargetSize.shrinkWrap,
              padding:const EdgeInsets.symmetric(horizontal:7),
            ),
            child:Text('${i==0 || !SanFormatter.moveLabel(line.startFen,i).endsWith("...") ? SanFormatter.moveLabel(line.startFen,i) : ""}$san',style:const TextStyle(fontSize:14)),
          ),
        _studyButton(line),
        TextButton.icon(onPressed:busy?null:()=>StrategyScreen.open(context,c,study:line),
            icon:const Icon(Icons.map_outlined,size:16), label:const Text('На карту')),
      ]));
    }
    final size=math.min(394.0,MediaQuery.sizeOf(context).width-32);
    return Column(children:[
      _body('$caption · ${ply==0 ? "начало" : "${SanFormatter.moveLabel(fen,ply-1)} ${line.san[ply-1]}"}'),
      Center(child:MiniBoard(key:const Key('compass-map'),size:size,fen:ply==0?fen:line.fens[ply-1],
        flipped:c.flipped,lastMove:ply==0?null:line.uci[ply-1],arrow:ply<line.uci.length?line.uci[ply]:null)),
      Row(children:[
        IconButton(icon:const Icon(Icons.first_page),onPressed:ply==0?null:()=>setState(()=>ply=0)),
        IconButton(icon:const Icon(Icons.chevron_left),onPressed:ply==0?null:()=>setState(()=>ply--)),
        Expanded(child:Text('$ply / ${line.uci.length}',textAlign:TextAlign.center)),
        IconButton(icon:const Icon(Icons.chevron_right),onPressed:ply==line.uci.length?null:()=>setState(()=>ply++)),
        IconButton(icon:const Icon(Icons.last_page),onPressed:ply==line.uci.length?null:()=>setState(()=>ply=line.uci.length)),
      ]),
      _studyButton(line),
      Text(line.formatted(),style:AppTheme.notation),
      TextButton(onPressed:busy?null:()=>StrategyScreen.open(context,c,study:line),
          child:const Text('Обсудить на стратегической карте')),
    ]);
  }

  String _score(int n)=>n==0?'—':'$n/10';
  Widget _metric(String label,int n,Color color)=>Row(children:[
    Expanded(flex:5,child:Text(label,style:AppTheme.body(14))),
    Expanded(flex:4,child:LinearProgressIndicator(value:n/10,color:color,backgroundColor:AppTheme.grey)),
    const SizedBox(width:8),
    Text(_score(n),style:AppTheme.body(14,weight:FontWeight.w800)),
  ]);

  Widget _fit(PathResult test)=>Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
    if(goal.hasGoal || goal.preferred.isNotEmpty || goal.limitCp!=null) ...[
      _body(test.status,color:test.main.exact ? AppTheme.green:AppTheme.orange),
      if(test.main.detail.isNotEmpty) _body(test.main.detail),
    ],
    if(test.backup case final reserve?)
      _body('Запасной план · ${reserve.exact?"подтверждён":"не подтверждён"}\n${reserve.detail}'),
    if(test.cost>0) _body('Суммарная потеря в проверенных решениях · ${pawnsText(test.cost)}'),
  ]);

  Widget _reply(ReplyNode n) {
    final l=n.path.line;
    final expandable=n.index+2<l.uci.length && trail.length<3;
    return _card([
      Text(n.condition,style:AppTheme.body(17,weight:FontWeight.w800)),
      _body('${n.answer.goal} · ${n.answer.line.score.format()} за белых'),
      if(l.san.length>n.index+1 && n.answer.line.san.length>1 && l.san[n.index+1]==n.answer.line.san[1])
        _body(n.answer.defence),
      _fit(n.path),
      if(n.reserveLine case final reserve?) ...[
        _body('Другой путь после того же ответа · ${reserve.line.formatted()}',color:AppTheme.green),
        TextButton(onPressed:busy?null:() {
          setState(() { _show(reserve,'Запасной план'); });
          _top();
        },child:const Text('Показать запасной план')),
      ],
      _body('Ваш выбор · ${n.own.explain}',color:AppTheme.muted),
      if(n.following.examined>0) _body('Следующая защита · ${n.following.explain}',color:AppTheme.muted),
      Wrap(spacing:6,children:[
        TextButton(onPressed:busy?null:() {
          setState(() { _show(n.path,n.condition); if(!goal.future) ply=n.index+1; });
          _top();
        },child:const Text('На доску')),
        if(expandable) OutlinedButton(onPressed:busy?null:()=>_deeper(n),child:const Text('Развернуть ответы')),
      ]),
    ]);
  }

  late final diagnosis = AnalysisController.gameOverOf(fen)?.text ?? PositionLens(fen).question;
  ValidatedLine? inspected;
  Plan? suggestion;

  Widget _brief() => ListenableBuilder(listenable:c, builder:(_,_) {
    final preview = c.previewLine != null;
    final line = c.engineOn && !c.analysing && c.fen==fen ? c.engineLines.firstOrNull : null;
    if (!identical(line,inspected)) {
      inspected = line;
      suggestion = null;
      if (line != null && line.startFen==fen && !line.isEmpty && !line.truncated) {
        final facts = const PositionFeatureExtractor().extract(line);
        suggestion = PlanComparer.plans(fen,[line],[facts]).firstOrNull;
      }
    }
    return Container(
      key:const Key('position-brief'),
      margin:const EdgeInsets.only(top:6,bottom:12),
      padding:const EdgeInsets.fromLTRB(13,11,13,10),
      decoration:BoxDecoration(color:const Color(0xFFEDF0FF),borderRadius:BorderRadius.circular(13)),
      child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
        InkWell(key:const Key('position-question'),onTap:()=>PositionScreen.open(context,c),
          child:Row(children:[
            Expanded(child:Text(preview?'Исходная позиция':'Главный вопрос',style:AppTheme.big(14,color:AppTheme.blue))),
            const Icon(Icons.chevron_right,color:AppTheme.blue),
          ])),
        const SizedBox(height:5),
        ChessText(diagnosis,c,fen:fen,style:AppTheme.body(14)),
        if (suggestion case final plan?) ...[
          const Divider(height:16),
          Text('Идея Stockfish · глубина ${plan.line.depth}',style:AppTheme.body(12,color:AppTheme.muted)),
          Text(plan.title,style:AppTheme.body(14,weight:FontWeight.w800)),
          const SizedBox(height:4),
          if(c.journal.detail!=Detail.brief) ChessText(plan.idea,c,line:plan.line,style:AppTheme.body(13,color:AppTheme.muted)),
          if(c.journal.detail==Detail.expert) for(final l in c.engineLines.take(3))
            ChessText('${l.score.format()} · ${l.formatted(maxPlies:8)}',c,line:l,style:AppTheme.body(13)),
          Align(alignment:Alignment.centerLeft,child:TextButton.icon(
            key:const Key('brief-play'),
            onPressed:()=>_preview(plan.line,1),
            icon:const Icon(Icons.play_arrow,size:17),
            label:Text('На доску · ${plan.line.san.take(3).join(" ")}',overflow:TextOverflow.ellipsis),
          )),
        ],
      ]),
    );
  });

  Widget _reading() => ValueListenableBuilder<TextEditingValue>(
    valueListenable:DesktopHost.of(context)?.question??field,
    builder:(_,value,_) {
      if (value.text.trim().isEmpty || busy) return const SizedBox.shrink();
      String label;
      try {
        label = StrategyGoal.parse(value.text).description;
        if (label.isEmpty) return const SizedBox.shrink();
      } on FormatException catch (e) {
        label = e.message;
      }
      return Padding(key:const Key('goal-reading'),padding:const EdgeInsets.only(top:8),
        child:Text(label,style:AppTheme.body(13,color:AppTheme.blue,weight:FontWeight.w700)));
    },
  );

  Widget _defences(StrategyOption o) => _card([
    Text('Проверка ответов',style:AppTheme.body(16,weight:FontWeight.w800)),
    if(goal.hasGoal) _body(o.coverage),
    for(final n in o.replies)
      Material(color:Colors.transparent,child:ListTile(
        dense:true,contentPadding:EdgeInsets.zero,
        key:Key('defence-${n.answer.line.uci.first}'),
        leading:Icon(Icons.call_split,color:AppTheme.blue,size:19),
        title:Text(n.condition,style:AppTheme.body(14,weight:FontWeight.w800)),
        subtitle:Text(goal.hasGoal
            ? n.path.main.exact ? 'Цель сохраняется'
              : n.path.rescued || n.reserveLine!=null ? 'Есть запасной план'
              : 'Цель не подтверждена'
            : n.answer.goal,style:AppTheme.body(13,color:AppTheme.muted)),
        trailing:const Icon(Icons.chevron_right,size:18),
        onTap:busy ? null : () {
          setState(() {
            final back = !n.path.main.exact && !n.path.rescued ? n.reserveLine : null;
            final path = back ?? n.path;
            _show(path,back==null ? n.condition : 'Запасной план');
            if (!goal.future) ply=math.min(n.index+2,path.line.uci.length);
          });
          _top();
        },
      )),
    Text('Проверены выбранные ответы Stockfish. Другие защиты возможны.',style:AppTheme.body(12,color:AppTheme.muted)),
  ]);

  List<Widget> _analysis(CompassResult r) {
    if(r.options.isEmpty) return [_body('Подходящего продолжения не найдено.')];
    final o=option, p=o.plan;
    final branches=trail.isEmpty ? o.replies:trail.last.children;
    return [
      if(!r.confirmed) _body('Полного совпадения нет. Ниже ближайшие проверенные варианты.',color:AppTheme.orange),
      Wrap(spacing:6,children:[
        for(final (i,choice) in r.options.indexed)
          ChoiceChip(key:Key('compass-option-$i'),showCheckmark:false,selected:i==selected,
            label:Text('${choice.plan.line.san.first} · ${choice.plan.line.score.format()}'),
            onSelected:busy?null:(_)=>setState(()=>_choose(i))),
      ]),
      const SizedBox(height:8),
      Row(children:[
        for(final tab in _Section.values)
          Expanded(flex:tab==_Section.tree ? 5 : tab==_Section.compare ? 4 : 3,
            child:Padding(padding:const EdgeInsets.symmetric(horizontal:2),child:Material(
              color:section==tab ? AppTheme.blue : AppTheme.grey,
              borderRadius:BorderRadius.circular(12),
              child:InkWell(
                key:Key('compass-tab-${tab.name}'),
                borderRadius:BorderRadius.circular(12),
                onTap:busy ? null : ()=>setState(()=>section=tab),
                child:Semantics(selected:section==tab,button:true,
                  child:SizedBox(height:48,child:Center(child:Padding(
                    padding:const EdgeInsets.symmetric(horizontal:6),
                    child:FittedBox(fit:BoxFit.scaleDown,child:Text(
                      const ['План','Дерево решений','Сравнить'][tab.index],
                      style:AppTheme.body(14,weight:FontWeight.w800,color:section==tab ? Colors.white:AppTheme.ink),
                    )),
                  ))),
                ),
              ),
            )),
          ),
      ]),
      if(section==_Section.plan) ...[
      const SizedBox(height:10),
      Text(p.title,style:AppTheme.body(17,weight:FontWeight.w800)),
      LineExplanation(c,shown??p.line,p.idea),
      Text('На входе · ${p.risk.label}',style:AppTheme.body(13,color:AppTheme.muted)),
      _title('Риск продолжения'),
      Wrap(spacing:6,children:[
        for(final risk in PlanRisk.values)
          ChoiceChip(key:Key('risk-${risk.name}'),selected:level==risk,showCheckmark:false,
            label:Text(const ['Низкий','Средний','Высокий'][risk.index]),
            onSelected:busy?null:(_)=>_selectLevel(risk)),
      ]),
      if(level case final risk?) _card([
        Text(_status(p.routes[risk.index]),style:AppTheme.body(14,weight:FontWeight.w800,color:AppTheme.blue)),
        if (_withinGoal(p.routes[risk.index]) || p.routes[risk.index].conditional) ...[
          _body(p.routes[risk.index].goal),
          if(c.journal.detail!=Detail.brief)...[_body(p.routes[risk.index].steps),_body(p.routes[risk.index].watch)],
        ] else _body('Оставил основную линию, чтобы сохранить условия поиска.'),
      ]) else
        _body('Продолжений в пределах срока и оценки · ${p.routes.where(_withinGoal).length} из 3. '
          'Риск оценивается по потерям, шахам, взятиям и прикрытию короля.',color:AppTheme.muted),
      Align(alignment:Alignment.centerLeft,child:TextButton.icon(
        key:const Key('review-plan'),onPressed:busy?null:()=>_desk(),
        icon:const Icon(Icons.fact_check_outlined,size:17),label:const Text('Устойчивость и порядок ходов'))),
      if(shown case final line?) _replay(line),
      _card([
        if(goal.style != null && goal.style != p.risk)
          _body('На входе риск отличается от запрошенного.',color:AppTheme.orange),
        _body('На доске · $caption',color:AppTheme.muted),
        _fit(alternative??o.path),
        if(o.resources.isNotEmpty) _body('Ресурсы основной линии · ${o.resources.join(', ')}',color:AppTheme.blue),
        if(o.resources.isEmpty && goal.resources) _body('Явного скрытого ресурса в этой линии не найдено.'),
        _metric('Ваша сложность',o.myDifficulty,AppTheme.blue),
        _metric('Сложность защиты',o.defenceDifficulty,AppTheme.orange),
        _metric('Давление',o.pressure,AppTheme.red),
        _body(o.opponent?.explain??'',color:AppTheme.muted),
        if(goal.fallback.isNotEmpty && !o.hasReserve)
          _body('Запасной план не найден ни в одной проверенной ветке.',color:AppTheme.orange),
      ]),
      if(o.replies.isNotEmpty) _defences(o),
      ],
      if(section==_Section.tree) ...[
      _body('Ответы на ${trail.isEmpty ? p.line.san.first : trail.last.path.line.san[trail.last.index+1]} · расчёт Stockfish, оценки за белых.'),
      if(trail.isNotEmpty) ...[
        _body(trail.map((n)=>n.condition).join(' → ')),
        TextButton(onPressed:busy?null:() {
          setState(() {
            trail.removeLast();
            _show(trail.isEmpty?o.path:trail.last.path,'Возврат к развилке');
            section=_Section.tree;
            _top();
          });
        },child:const Text('Назад к развилке')),
      ],
      if(branches.isEmpty) _body('Ветка завершена.'),
      for(final n in branches) _reply(n),
      ],
      if(section==_Section.compare) ...[
      _title('Сравнение вариантов'),
      FilledButton.icon(key:const Key('compare-on-boards'),onPressed:busy?null:()=>_desk(compare:true),
        icon:const Icon(Icons.compare_outlined),label:const Text('Сравнить на досках')),
      for(final (i,v) in r.options.indexed)
        _card([
          Text('${v.plan.firstMove} · ${v.plan.line.score.format()} · ${v.plan.risk.label}',style:AppTheme.body(16,weight:FontWeight.w800)),
          _body(v.plan.title),
          if(goal.hasGoal) _body(v.coverage),
          _metric('Исполнение',v.myDifficulty,AppTheme.blue),
          _metric('Защита',v.defenceDifficulty,AppTheme.orange),
          _metric('Давление',v.pressure,AppTheme.red),
          TextButton(onPressed:busy?null:(){setState(()=>_choose(i));_top();},child:const Text('Открыть вариант')),
        ]),
      ],
      _body('${r.diagnosis}\nПроверено первых ходов · ${r.examined}. Сложность учитывает выбор ходов, разрыв оценок и заметность ответа. Давление учитывает повторные точные защиты и двойные угрозы. Прочерк означает нехватку вариантов. Баллы приблизительны.',color:AppTheme.muted),
    ];
  }

  @override
  Widget build(BuildContext context)=>Scaffold(
    appBar:DesktopHost.of(context)!=null && result==null ? null : AppBar(
      toolbarHeight:DesktopHost.of(context)==null ? null : 42,
      title:Text(DesktopHost.of(context)==null ? 'Планы · Компас' : 'Варианты',style:AppTheme.big(16)),
      actions:[
        if(result==null)
          TextButton(key:const Key('plan-desk'),onPressed:busy?null:()=>_desk(),child:const Text('Стратегии'))
        else if(result!.options.isNotEmpty)
          IconButton(key:const Key('plan-desk'),tooltip:'Стратегии и сравнение',onPressed:busy?null:()=>_desk(),
            icon:const Icon(Icons.account_tree_outlined)),
        if(result!=null)
          TextButton.icon(
            key:const Key('compass-reset'),
            onPressed:busy ? null : () {
              if (identical(c.previewLine,shown)) c.closePreview();
              setState(() {
                result=null;
                parsed=null;
                error=null;
                field.clear();
                DesktopHost.read(context)?.question?.clear();
              });
              _top();
            },
            icon:const Icon(Icons.refresh),
            label:const Text('Заново'),
          ),
      ],
    ),
    body:SafeArea(child:SingleChildScrollView(controller:scroll,padding:const EdgeInsets.fromLTRB(16,6,16,32),
      child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
        if(result==null) ...[
          if(DesktopHost.of(context)!=null) _brief() else ...[
            _body('Укажите цель на 1–15 ходов или сразу подберите планы для позиции.'),
            const SizedBox(height:12),
          ],
          if(DesktopHost.of(context)==null) TextField(key:const Key('compass-query'),controller:field,enabled:!busy,minLines:1,maxLines:4,
            textInputAction:TextInputAction.search,onSubmitted:(_)=>_find(),
            decoration:InputDecoration(labelText:'Ваша цель',hintText:'Через 4 хода конь на e5',
              suffixIcon:ValueListenableBuilder<TextEditingValue>(
                valueListenable:field,
                builder:(_,value,_)=>value.text.isEmpty ? const SizedBox.shrink() : IconButton(
                    tooltip:'Очистить',icon:const Icon(Icons.close),onPressed:busy ? null : field.clear),
              ))),
          const SizedBox(height:10),
          if(!busy) FilledButton.icon(key:const Key('compass-go'),onPressed:(){
            final top=DesktopHost.read(context)?.question;
            if(top!=null) field.text=top.text;
            _find();
          },
              icon:const Icon(Icons.explore_outlined),label:const Text('Подобрать планы')),
          _reading(),
        ] else if(field.text.isNotEmpty)
          TextButton.icon(key:const Key('compass-edit'),icon:const Icon(Icons.edit_outlined),
            onPressed:busy ? null : () {
              if (identical(c.previewLine,shown)) c.closePreview();
              DesktopHost.read(context)?.question?.text=field.text;
              setState(() {result=null;parsed=null;error=null;});
            },
            label:Text(field.text,maxLines:2,overflow:TextOverflow.ellipsis)),
        if(busy) ...[
          const LinearProgressIndicator(),
          TextButton(onPressed:job!.cancel,child:Text('$progress · Стоп')),
        ],
        if(error!=null) _body(error!,color:AppTheme.red),
        if(parsed!=null && parsed!.description.isNotEmpty) _body(parsed!.description,color:AppTheme.muted),
        if(result==null && !busy) ...[
          _title('Быстрый анализ'),
          for(final (id,icon,label,detail,query) in shortcuts)
            Padding(padding:const EdgeInsets.only(top:6),child:Material(
              color:AppTheme.surface,borderRadius:BorderRadius.circular(14),
              child:ListTile(
                key:Key('compass-start-$id'),
                shape:RoundedRectangleBorder(borderRadius:BorderRadius.circular(14)),
                leading:Icon(icon,color:AppTheme.blue),
                title:Text(label,style:AppTheme.body(16,weight:FontWeight.w800)),
                subtitle:Text(detail,style:AppTheme.body(14,color:AppTheme.muted)),
                trailing:const Icon(Icons.chevron_right),
                onTap:(){field.text=query;DesktopHost.read(context)?.question?.text=query;_find();},
              ),
            )),
        ],
        if(result case final r?) ..._analysis(r),
      ]),
    )),
  );
}
