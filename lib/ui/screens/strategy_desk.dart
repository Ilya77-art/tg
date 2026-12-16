import 'dart:math' as math;

import 'package:chessground/chessground.dart';
import 'package:dartchess/dartchess.dart' show Move,Side;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/cancel_token.dart';
import '../../core/chess/line_validator.dart';
import '../../core/plans/compass.dart';
import '../../core/plans/plan_comparer.dart';
import '../../core/plans/strategy_goal.dart';
import '../../core/plans/strategy_review.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/chess_text.dart';
import '../widgets/board_view.dart';
import 'line_study_screen.dart';

enum ReviewTab {
  plans('Планы'), replies('Ответы'), order('Порядок'), compare('Сравнить');
  const ReviewTab(this.title);
  final String title;
}

class StrategyDesk extends StatefulWidget {
  const StrategyDesk(this.controller,{super.key,this.result,this.index=0,this.compare=false});
  final AnalysisController controller;
  final CompassResult? result;
  final int index;
  final bool compare;
  static Future<void> open(BuildContext context,AnalysisController controller,
      {CompassResult? result,int index=0,bool compare=false}) =>
    Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>StrategyDesk(controller,
        result:result,index:index,compare:compare)));

  @override
  State<StrategyDesk> createState()=>_DeskState();
}

class _DeskState extends State<StrategyDesk> {
  late final c=widget.controller;
  late final fen=c.fen;
  late bool flipped=c.flipped;
  late ReviewTab tab=widget.compare?ReviewTab.compare:ReviewTab.plans;
  final feed=ScrollController();
  PlanStudy? study;
  Map<PlanChoice,Resilience> get checks=>study!.checks;
  Map<PlanChoice,List<MoveOrder>> get orders=>study!.orders;
  List<PlanChoice> get options=>study?.choices??const [];
  late StrategyGoal goal;
  int a=0,b=1,ply=0;
  bool wide=false;
  PlanRisk? appliedStyle;
  PlanChoice get left=>options[a];
  PlanChoice get right=>options[b];
  bool get dual=>tab==ReviewTab.compare && options.length>1;
  PlanDuel get duel=>PlanDuel(left,right);
  ValidatedLine? inspected;
  String? caption;
  ValidatedLine get line=>inspected??left.line;
  int get limit=>dual?duel.limit:line.san.length;
  CancelToken? token;
  String progress='';
  String? error;
  bool get busy=>token!=null;
  static const tint=Color(0xFFEDF0FF);
  static const green=Color(0xFF117055);
  static const amber=Color(0xFF985306);

  @override
  void initState(){
    super.initState();
    if(widget.result case final r?) {
      _load(r);
    } else {
      WidgetsBinding.instance.addPostFrameCallback((_) {if(mounted) _find();});
    }
  }

  @override
  void dispose(){
    token?.cancel();
    feed.dispose();
    super.dispose();
  }

  void _load(CompassResult result) {
    if(result.options.isEmpty || result.options.any((o)=>o.path.line.startFen!=fen)) {
      error='Нет подходящих вариантов для этой позиции.';
      return;
    }
    study=PlanStudy.of(result);
    c.remember('Стратегии · ${result.goal.text}',answer:[for(final o in result.options) '${o.plan.title} · ${o.plan.idea}'].join('\n'),
      lines:[for(final o in result.options) o.path.line]);
    goal=result.goal;
    a=widget.index.clamp(0,options.length-1);
    b=a==0?1:0;
    _reset();
  }

  void _reset(){
    inspected=null;
    caption=null;
    ply=dual?math.min(6,limit):math.min(left.pivot+1,limit);
    if(feed.hasClients) feed.jumpTo(0);
  }

  void _inspect(ValidatedLine l,int n,String title) {
    setState((){
      inspected=l;
      caption=title;
      ply=n.clamp(0,l.san.length);
    });
  }

  Future<void> _run(Future<void> Function(Compass) task) async {
    if(busy) return;
    final t=CancelToken();
    setState((){token=t; progress='Подготовка'; error=null;});
    try {
      if(c.fen!=fen) throw const FormatException('Позиция изменилась. Откройте планы заново.');
      if(AnalysisController.gameOverOf(fen) case final end?) throw FormatException(end.text);
      await c.inStrategy(t,(lab)=>task(Compass(lab,(message){
        if(mounted && !t.isCancelled) setState(()=>progress=message);
      })));
    } on FormatException catch(e) {
      error=e.message;
    } catch(e) {
      error=e is StateError?e.message:'Движок не закончил проверку. Повторите расчёт.';
    } finally {
      if(mounted) setState((){
        token=null;
        if(t.isCancelled) error='Расчёт остановлен.';
      });
    }
  }

  Future<void> _find()=>_run((engine) async {
    PlanRisk? preference;
    try {
      await c.style.read();
      preference=c.style.preference;
    } catch (_) { /* Optional profile. */ }
    if(engine.lab.cancel.isCancelled) return;
    final result=await engine.run(fen,StrategyGoal.parse(''),preference:preference);
    appliedStyle=preference;
    if(mounted && !engine.lab.cancel.isCancelled) _load(result);
  });

  void _change(ReviewTab next){
    if(busy) return;
    setState((){tab=next;error=null;_reset();});
    if(tab==ReviewTab.order && !orders.containsKey(left)) _verify();
    if(tab==ReviewTab.replies && !checks.containsKey(left)) _verify();
  }

  void _verify()=>_run((engine) async {
    final todo=[left,if(dual) right];
    for(final current in todo){
      final review=StrategyReview(engine,current,goal);
      if(tab==ReviewTab.order) {
        final data=await review.order();
        if(mounted && !engine.lab.cancel.isCancelled) orders[current]=data;
      } else {
        if(dual && checks.containsKey(current)) continue;
        final data=await review.test();
        if(mounted && !engine.lab.cancel.isCancelled) checks[current]=data;
      }
    }
  });

  void _select(int i,{bool second=false}) {
    if(busy) return;
    final picked=options[i];
    c.remember(picked.plan.title,answer:picked.plan.idea,lines:[picked.line]);
    setState((){
      if(second) {
        if(i==a) a=b;
        b=i;
      } else {
        if(i==b) b=a;
        a=i;
      }
      error=null;
      _reset();
    });
  }

  void _pick(PlanRoute? r) {
    if(busy) return;
    if(r==null || r.conditional){
      setState((){
        if(left.route!=null) study!.replace(a,PlanChoice.main(left.option));
        error=null;
        _reset();
      });
      return;
    }
    _run((engine) async {
      final result=await PlanChoice.select(engine,left.option,r,goal);
      if(mounted && !engine.lab.cancel.isCancelled) {
        c.remember('${left.plan.title} · ${r.style.label}',answer:r.watch,lines:[result.line]);
        study!.replace(a,result);
        _reset();
      }
    });
  }

  Widget _text(String s,{double size=14,bool bold=false,Color color=AppTheme.ink,int? max}) =>
    max==null && s.length>30 && options.isNotEmpty ? ChessText(s,c,line:line,style:AppTheme.body(size,color:color,weight:bold?FontWeight.w800:FontWeight.w500)):
    Text(s,maxLines:max,overflow:max==null?null:TextOverflow.ellipsis,
      style:AppTheme.body(size,color:color,weight:bold?FontWeight.w800:FontWeight.w500));
  Widget _title(String s)=>Padding(padding:const EdgeInsets.only(bottom:7),
      child:Text(s,style:AppTheme.big(wide?16:14)));
  Widget _card(List<Widget> children,{Color color=Colors.white})=>Container(
      padding:EdgeInsets.all(wide?15:11),margin:const EdgeInsets.only(bottom:10),
      decoration:BoxDecoration(color:color,borderRadius:BorderRadius.circular(14)),
      child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:children));
  Widget _button(String s,VoidCallback action,{Key? key})=>TextButton(
      key:key,onPressed:busy?null:action,
      child:_text(s,bold:true,color:AppTheme.blue,size:13));

  Widget _line(ValidatedLine l,int n,String title,{Key? key})=>Padding(
      padding:const EdgeInsets.only(top:6),child:Material(
          color:identical(inspected,l)?tint:AppTheme.background,
          borderRadius:BorderRadius.circular(10),child:InkWell(key:key,
          onTap:()=>_inspect(l,n,title),borderRadius:BorderRadius.circular(10),
          child:Padding(padding:const EdgeInsets.all(9),child:Row(children:[
            const Icon(Icons.play_arrow,size:17,color:AppTheme.blue),
            const SizedBox(width:4),
            Expanded(child:_text(l.formatted(maxPlies:math.max(n,6)),size:13,bold:true,max:3)),
          ])))));

  Widget _choices({bool second=false})=>Wrap(spacing:5,runSpacing:4,children:[
    for(final (i,o) in options.indexed)
      ChoiceChip(key:Key('pick-${second?"b":"a"}-$i'),showCheckmark:false,selected:(second?b:a)==i,
        label:_text('${o.plan.line.san.first}  ${o.plan.line.score.format()}',size:12,bold:true,
          color:(second?b:a)==i?Colors.white:AppTheme.ink),
        selectedColor:second?green:AppTheme.blue,onSelected:busy?null:(_)=>_select(i,second:second)),
  ]);

  List<Widget> _plans(){
    final p=left.plan;
    final groups=<String,List<int>>{};
    for(final (i,o) in options.indexed) {
      final key=o.plan.kind=='line'?o.plan.title:o.plan.kind;
      groups.putIfAbsent(key,()=>[]).add(i);
    }
    return [
      _card([
        _title('Стратегические идеи'),
        if(appliedStyle case final style?)
          _text('При близкой оценке учитываем ваш стиль · ${style.label}',size:13,color:AppTheme.blue),
        for(final group in groups.values) ...[
          for(final i in group)
            Material(color:i==a?tint:Colors.white,borderRadius:BorderRadius.circular(10),
              child:InkWell(key:Key('strategy-$i'),onTap:busy?null:()=>_select(i),
                child:Padding(padding:const EdgeInsets.symmetric(horizontal:9,vertical:10),child:Row(children:[
                  Icon(i==a?Icons.radio_button_checked:Icons.radio_button_unchecked,
                      size:17,color:i==a?AppTheme.blue:AppTheme.faint),
                  const SizedBox(width:8),
                  Expanded(child:_text(options[i].plan.title.contains(options[i].plan.firstMove)
                      ?options[i].plan.title:'${options[i].plan.firstMove} · ${options[i].plan.title}',
                      size:13,bold:true,color:i==a?AppTheme.blue:AppTheme.ink)),
                  const SizedBox(width:4),
                  _text(options[i].plan.line.score.format(),size:13,bold:true),
                ])))),
          if(group.length>1) _text('Общий мотив · разные первые ходы',size:12,color:AppTheme.muted),
        ],
        if(options.length==1) _text('Под условия подходит только один первый ход.',color:AppTheme.muted),
      ]),
      _card([
        _title(p.title),_text(p.idea),
        const SizedBox(height:8),
        _text('Первый ход · ${p.risk.label}',bold:true,color:AppTheme.blue,size:13),
        if(goal.description.isNotEmpty) _text(goal.description,size:13,color:AppTheme.muted),
        if(!left.path.main.exact) _text(left.path.main.detail,color:amber,size:13),
        if(left.route!=null) _button('Вернуться к основной линии',()=>_pick(null)),
        const Divider(height:18),
        _text('Три продолжения',bold:true,size:15),
        for(final r in p.routes) _risk(r),
      ]),
      _text('Риск продолжения оценивается по цене хода в развилке, шахам, обменам, материалу и прикрытию короля. Оценки Stockfish указаны за белых.',size:12,color:AppTheme.muted),
    ];
  }

  Widget _risk(PlanRoute r) {
    final reason=PlanChoice.unavailable(left.option,r,goal);
    final selected=left.route==r;
    final color=[green,amber,AppTheme.red][r.style.index];
    return Padding(padding:const EdgeInsets.only(top:8),child:Material(
      color:selected?tint:AppTheme.background,borderRadius:BorderRadius.circular(11),
      child:InkWell(key:Key('branch-${r.style.name}'),onTap:busy||reason!=null?null:()=>_pick(r),
        borderRadius:BorderRadius.circular(11),child:Padding(padding:const EdgeInsets.all(10),
        child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
          Row(children:[
            Expanded(child:_text(const ['Низкий риск','Средний риск','Высокий риск'][r.style.index],size:12,color:color,bold:true)),
            if(reason==null) Flexible(child:_text(r.branchMove??'',size:13,bold:true,max:1)),
            if(reason==null) Icon(selected?Icons.check:Icons.chevron_right,size:17,color:AppTheme.blue),
          ]),
          _text(r.goal,bold:true,size:14),
          _text(reason??r.status,size:12,color:AppTheme.muted),
          if(selected) ...[
            const SizedBox(height:6),
            _text(r.steps.split('Возможный ответ').length>1?'Возможный ответ${r.steps.split('Возможный ответ').last}':r.steps,size:13),
            _text(r.watch,size:13,color:AppTheme.muted),
          ],
          if(r.conditional) _text(r.watch.split('. ').last,size:13),
        ])))));
  }

  List<Widget> _replies(){
    final r=checks[left];
    if(r==null) return [if(!busy) _button('Проверить ответы',_verify)];
    final next=left.pivot+2;
    return [
      _card([
        _title('Устойчивость после ${left.label}'),
        if(next<left.line.san.length) _text('Намеченный ход · ${moveAt(left.line,next)}',bold:true),
        if(r.checks.isEmpty) _text('Игра завершена.')
        else ...[
          _text('Ход или цель сохраняются · ${r.ratio}',bold:true,color:AppTheme.blue),
          if(r.warning case final warning?) _text('Первая развилка · ${warning.reply}. ${warning.detail}',size:13),
          const SizedBox(height:6),
          _text('Считаем ответы в пределах 0,60 от лучшей защиты. Сохраняем ход, если он уступает до 0,35 и выполняет условия. Это доля проверенных ответов.',color:AppTheme.muted,size:12),
        ],
      ],color:tint),
      for(final (i,test) in r.checks.indexed) _card([
        Row(children:[
          Expanded(child:_text(test.reply,bold:true,size:16)),
          Flexible(child:_text(test.decision.label,bold:true,size:13,color:test.held?green:amber)),
        ]),
        _text(test.styles.isEmpty?'Защита':test.styles.join(' · '),color:AppTheme.blue,size:12,bold:true),
        if(!test.credible) _text('Слабее лучшей защиты на ${cpText(test.replyCost)}. В долю не входит.',size:12,color:amber),
        const SizedBox(height:6),
        _text(test.detail),
        _line(test.line,next+1,test.reply,key:Key('response-$i')),
        if(test.original case final original?) ...[
          const SizedBox(height:7),
          _text('Если продолжить по старому плану',size:12,color:AppTheme.muted),
          _line(original,next+1,'Прежний план'),
        ],
      ]),
    ];
  }

  List<Widget> _order()=>[
    _card([
      _title('Какие ходы нельзя откладывать'),
      _text('Сравниваем до трёх ваших решений. При перестановке движок заново выбирает ответ соперника. Потери считаются в пешках по каждому решению.',color:AppTheme.muted,size:13),
      if(!busy && !orders.containsKey(left)) _button('Проверить порядок',_verify),
    ]),
    for(final m in orders[left]??const <MoveOrder>[]) _card([
      _text('${moveAt(m.line,m.ply)} · ${m.title}',size:15,bold:true,color:AppTheme.blue),
      const SizedBox(height:6),
      _text(m.detail),
      _line(m.line,m.ply+1,'В заданном порядке'),
      if(m.other case final other?) ...[
        const SizedBox(height:6),
        _text('Другая возможность',size:12,color:AppTheme.muted),
        _line(other,m.ply+1,'Альтернатива'),
      ],
      if(m.swap case final text?) ...[
        const Divider(height:18),_text('Если поменять местами',bold:true),_text(text),
        if(m.reversed case final reverse?) _line(reverse,m.ply+3,'Перестановка'),
      ],
    ]),
  ];

  List<Widget> _compare(){
    if(!dual) return [_card([_text('Для сравнения нужны два разных первых хода. Попробуйте ослабить условия поиска.')])];
    final d=duel;
    return [
      _card([
        _text('А · ${left.title}',bold:true,color:AppTheme.blue),
        _choices(),
        const Divider(height:14),
        _text('Б · ${right.title}',bold:true,color:green),
        _choices(second:true),
      ]),
      _card([
        _title('Сравнение планов'),
        _text(d.contrast),
        const SizedBox(height:8),
        for(final row in d.rows(dual?ply:0,checks[left],checks[right])) ...[
          if(row.$1=='Материал за вас') ...[
            const Divider(height:18),
            _text('На выбранном полуходе · $ply',bold:true,size:12),
          ],
          Padding(padding:const EdgeInsets.symmetric(vertical:4),child:Row(children:[
            Expanded(flex:5,child:_text(row.$1,size:13,color:AppTheme.muted)),
            Expanded(flex:3,child:Center(child:_text(row.$2,size:13,color:AppTheme.blue,bold:true))),
            Expanded(flex:3,child:Center(child:_text(row.$3,size:13,color:green,bold:true))),
          ])),
        ],
        if(!checks.containsKey(left) || !checks.containsKey(right))
          _button('Проверить оба плана',_verify,key:const Key('verify-both')),
        for(final entry in [('А',left),('Б',right)])
          if(checks[entry.$2]?.warning case final w?) _text('${entry.$1} · ${w.reply}. ${w.detail}',size:13),
        const Divider(height:16),
        _text('Сложность и давление относятся к первому ходу. Прочерк означает нехватку данных. Доски синхронны до конца более короткой линии.',size:12,color:AppTheme.muted),
      ]),
    ];
  }

  Widget _tabs()=>Container(padding:const EdgeInsets.all(4),decoration:BoxDecoration(
      color:Colors.white,borderRadius:BorderRadius.circular(13)),child:Row(children:[
      for(final item in ReviewTab.values) Expanded(
        child:Material(color:tab==item?AppTheme.blue:Colors.white,borderRadius:BorderRadius.circular(9),
          child:InkWell(key:Key('review-${item.name}'),onTap:busy?null:()=>_change(item),
          borderRadius:BorderRadius.circular(9),
          child:SizedBox(height:wide?39:34,child:Center(child:FittedBox(
            fit:BoxFit.scaleDown,child:Padding(padding:const EdgeInsets.symmetric(horizontal:4),
              child:_text(item.title,size:wide?14:13,bold:true,color:tab==item?Colors.white:AppTheme.ink)))))))),
  ]));

  Widget _panel()=>Column(children:[
    _tabs(),const SizedBox(height:10),
    Expanded(child:ListView(controller:feed,padding:EdgeInsets.zero,children:[
      if(error!=null) _card([_text(error!,color:AppTheme.red)]),
      ...switch(tab){
        ReviewTab.plans=>_plans(), ReviewTab.replies=>_replies(),
        ReviewTab.order=>_order(), ReviewTab.compare=>_compare(),
      },
      const SizedBox(height:10),
    ])),
  ]);

  Widget _board(ValidatedLine l,double side,bool second) {
    final color=second?green:AppTheme.blue;
    final id=second?'Б':'А';
    final last=ply==0?null:Move.parse(l.uci[ply-1]);
    return SizedBox(width:side,child:Column(mainAxisSize:MainAxisSize.min,children:[
      SizedBox(height:wide?34:26,child:Row(children:[
        Expanded(child:_text(dual?'$id · ${second?right.title:left.title}':caption??left.title,
            bold:true,color:color,size:wide?14:12,max:1)),
        const SizedBox(width:4),
        Flexible(child:_text(ply==0?'Старт':moveAt(l,ply-1),size:wide?13:11,bold:true,max:1)),
      ])),
      ClipRRect(borderRadius:BorderRadius.circular(9),child:StaticChessboard(
        key:Key(second?'plan-board-b':'plan-board-a'),size:side,
        orientation:flipped?Side.black:Side.white,fen:ply==0?fen:l.fens[ply-1],
        settings:StaticChessboardSettings.fromBoardSettings(BoardView.settings),lastMove:last,
      )),
      if(wide) SizedBox(height:34,child:Align(alignment:Alignment.centerLeft,
        child:_text(l.formatted(maxPlies:math.max(6,ply)),size:13,bold:true,color:color,max:1))),
    ]));
  }

  void _seek(int n)=>setState(()=>ply=n.clamp(0,limit));
  Widget _boards(double max)=>LayoutBuilder(builder:(_,box){
    final side=math.min(dual?(box.maxWidth-10)/2:box.maxWidth,max);
    return Column(mainAxisSize:MainAxisSize.min,children:[
      Row(mainAxisAlignment:MainAxisAlignment.center,children:[
        _board(line,side,false),
        if(dual) ...[const SizedBox(width:10),_board(right.line,side,true)],
      ]),
      Row(children:[
        IconButton(tooltip:'В начало',onPressed:ply==0?null:()=>_seek(0),icon:const Icon(Icons.first_page)),
        IconButton(tooltip:'Назад',onPressed:ply==0?null:()=>_seek(ply-1),icon:const Icon(Icons.chevron_left)),
        Expanded(child:Slider(key:const Key('review-slider'),value:ply.toDouble(),min:0,max:limit.toDouble(),
            onChanged:(v)=>_seek(v.round()))),
        _text('$ply / $limit',size:12,bold:true),
        IconButton(key:const Key('review-next'),tooltip:'Дальше',onPressed:ply==limit?null:()=>_seek(ply+1),icon:const Icon(Icons.chevron_right)),
        if(box.maxWidth>=360) IconButton(tooltip:'В конец',onPressed:ply==limit?null:()=>_seek(limit),icon:const Icon(Icons.last_page)),
      ]),
      if(wide && dual) ...[
        const Divider(height:16),
        _text(duel.split==0?'В пределах сравнения ходы совпадают.':
          'Первая разница · ${moveAt(left.line,duel.split-1)} или ${moveAt(right.line,duel.split-1)}',size:14,bold:true),
        _button('К первой разнице',()=>_seek(duel.split)),
      ],
    ]);
  });

  Widget _loading()=>Column(mainAxisSize:MainAxisSize.min,children:[
    const LinearProgressIndicator(minHeight:2),
    TextButton(onPressed:()=>token?.cancel(),child:Text('$progress · Стоп',maxLines:1,overflow:TextOverflow.ellipsis)),
  ]);

  Widget _area(BoxConstraints box){
    if(options.isEmpty) return Center(child:SizedBox(width:380,child:Column(mainAxisSize:MainAxisSize.min,children:[
      if(busy) _loading() else if(error!=null) ...[
        _text(error!,color:AppTheme.red),
        _button('Повторить',_find),
      ] else _text('Подбираю планы…'),
    ])));
    final w=box.maxWidth,h=box.maxHeight;
    wide=w>=840 && h>=460;
    if(wide) {
      final panel=dual?(w*.31).clamp(345.0,480.0):(w*.45).clamp(360.0,660.0);
      return Row(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
        Expanded(child:Container(decoration:BoxDecoration(color:Colors.white,borderRadius:BorderRadius.circular(16)),
          padding:const EdgeInsets.all(12),child:Center(child:_boards(h-(dual?245:155))))),
        const SizedBox(width:12), SizedBox(width:panel,child:_panel()),
      ]);
    }
    if(w>=600 && h<460 && h>=230) {
      final part=w*.49;
      return Row(children:[
        SizedBox(width:part,child:_boards(h-84)),
        const SizedBox(width:10),Expanded(child:_panel()),
      ]);
    }
    return Column(children:[
      if(h>=408) _boards(math.min(330.0,h*.39)),
      Expanded(child:_panel()),
    ]);
  }
  @override
  Widget build(BuildContext context)=>Focus(autofocus:true,onKeyEvent:(_,e){
    if(options.isEmpty || e is KeyUpEvent) return KeyEventResult.ignored;
    if(e.logicalKey==LogicalKeyboardKey.arrowRight) {
      _seek(ply+1);
    } else if(e.logicalKey==LogicalKeyboardKey.arrowLeft) {
      _seek(ply-1);
    } else {
      return KeyEventResult.ignored;
    }
    return KeyEventResult.handled;
  },child:Scaffold(backgroundColor:AppTheme.background,body:SafeArea(child:Column(children:[
    Material(color:Colors.white,child:Row(children:[
      IconButton(key:const Key('review-close'),tooltip:'К партии',
        onPressed:()=>Navigator.of(context).pop(),icon:const Icon(Icons.arrow_back)),
      Expanded(child:Text('Стратегии',style:AppTheme.big(wide?18:16),maxLines:1,overflow:TextOverflow.ellipsis)),
      if(options.isNotEmpty) ...[
        IconButton(tooltip:'Перевернуть',onPressed:()=>setState(()=>flipped=!flipped),icon:const Icon(Icons.swap_vert)),
        for(final second in [false,if(dual)true])
          SizedBox(width:dual?68:108,child:TextButton(key:Key(second?'discuss-b':'discuss-a'),
            style:TextButton.styleFrom(padding:const EdgeInsets.symmetric(horizontal:6)),
            onPressed:busy?null:()=>LineStudyScreen.open(context,c,line:second?right.line:line,goal:goal,
              start:math.max(1,ply),cost:(second?right:left).path.cost),
            child:FittedBox(fit:BoxFit.scaleDown,child:Text(dual?second?'Б · ИИ':'А · ИИ':'Обсудить')))),
      ],
    ])),
    if(busy && options.isNotEmpty) _loading(),
    Expanded(child:Padding(padding:EdgeInsets.all(MediaQuery.sizeOf(context).width>=860?14:7),
        child:LayoutBuilder(builder:(_,area)=>_area(area)))),
  ]))));
}
