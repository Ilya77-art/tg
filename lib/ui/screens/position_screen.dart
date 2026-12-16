import 'dart:math' as math;

import 'package:chessground/chessground.dart' hide Piece;
import 'package:dartchess/dartchess.dart' show Move, Side, Square;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/cancel_token.dart';
import '../../core/chess/line_validator.dart';
import '../../core/features/position_delta.dart';
import '../../core/plans/compass.dart';
import '../../core/plans/position_lens.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/chess_text.dart';
import '../widgets/board_view.dart';
import 'line_study_screen.dart';

enum LensTab {
  summary('Суть'), pieces('Фигуры'), structure('Пешки'), trades('Размены'), target('Цель');
  const LensTab(this.title);
  final String title;
}

class PositionScreen extends StatefulWidget {
  const PositionScreen(this.controller,{super.key,this.initial=LensTab.summary});
  final AnalysisController controller;
  final LensTab initial;
  static Future<void> open(BuildContext context,AnalysisController c,{LensTab tab=LensTab.summary}) =>
      Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>PositionScreen(c,initial:tab)));
  @override
  State<PositionScreen> createState()=>_PositionState();
}

class _PositionState extends State<PositionScreen> {
  late final c=widget.controller;
  late final lens=PositionLens(c.fen);
  late PositionReport report=PositionReport(lens,c.engineLines);
  late bool flipped=c.flipped;
  late LensTab page=widget.initial;
  final scroll=ScrollController();
  CancelToken? token;
  String progress='', note='';
  String? error;
  bool expanded=false, wide=false;
  int ply=0;
  ValidatedLine? active;
  Activity? selected;
  RouteEvidence? route;
  static const tint=Color(0xFFEEF1FF);
  static const positive=Color(0xFF147147);
  static const warning=Color(0xFF91530A);

  @override
  void initState() {
    super.initState();
    _reset();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if(mounted && report.first==null && !lens.pos.isGameOver) _analyse();
    });
  }

  @override
  void dispose(){
    token?.cancel();
    scroll.dispose();
    super.dispose();
  }

  void _reset(){
    active=report.first;
    ply=0;
    route=null;
    selected=null;
    note='Исходная позиция';
    if(page==LensTab.pieces && report.candidate!=null) _piece(report.candidate!);
    if(page==LensTab.target && active!=null){
      ply=report.targetPly;
      note='Целевая позиция · после ${_label(active!,ply)}';
    }
    if(page==LensTab.trades && report.trades.isNotEmpty){
      final t=report.trades.first;
      active=t.line;
      ply=t.ply;
      note=t.title;
    }
  }

  void _piece(Activity p) {
    selected=p;
    route=report.bestRoute(p);
    active=route?.line;
    ply=0;
    note=route==null?p.title:'${p.title} · ${route!.title}';
  }

  String _label(ValidatedLine l,int n)=>'${SanFormatter.moveLabel(l.startFen,n-1)} ${l.san[n-1]}';

  void _show(ValidatedLine l,int n,{String? title}){
    setState((){
      active=l;
      selected=null;
      route=null;
      ply=n.clamp(0,l.uci.length);
      note=title ?? (ply==0?'Исходная позиция':'После ${_label(l,ply)}');
    });
  }

  Future<void> _analyse() async {
    if(token!=null || lens.pos.isGameOver) return;
    final job=CancelToken();
    setState((){token=job; progress='Подготовка'; error=null;});
    try {
      if(c.fen!=lens.fen) throw StateError('Позиция изменилась. Откройте разбор заново.');
      final result=await c.inStrategy(job,(lab)=>PositionReport.probe(lens,Compass(lab,(text){
        if(mounted && !job.isCancelled) setState(()=>progress=text);
      })));
      if(!mounted || job.isCancelled || c.fen!=lens.fen) return;
      setState((){
        report=result;
        expanded=true;
        _reset();
      });
      if(scroll.hasClients) scroll.jumpTo(0);
    } catch(e) {
      error=e is StateError ? e.message : 'Не удалось проверить варианты. Повторите расчёт.';
    } finally {
      if(mounted) setState((){
        token=null;
        if(job.isCancelled) error='Расчёт остановлен. Сохранены предыдущие данные.';
      });
    }
  }

  Widget _text(String text,{double size=14,bool bold=false,Color color=AppTheme.ink,int? max}) =>
    max==null && text.length>26 ? ChessText(text,c,line:active,fen:lens.fen,style:AppTheme.body(size,color:color,weight:bold?FontWeight.w800:FontWeight.w500)):
    Text(text,style:AppTheme.body(size,color:color,weight:bold?FontWeight.w800:FontWeight.w500),
        maxLines:max,overflow:max==null?null:TextOverflow.ellipsis);

  Widget _card(List<Widget> children,{Color color=Colors.white})=>Container(
    padding:EdgeInsets.all(wide?16:12),margin:const EdgeInsets.only(bottom:10),
    decoration:BoxDecoration(color:color,borderRadius:BorderRadius.circular(15)),
    child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:children));

  Widget _title(String text)=>Padding(padding:const EdgeInsets.only(bottom:8),
      child:Text(text,style:AppTheme.big(wide?16:14)));

  Widget _badge(Support level)=>_text(level.label,size:12,bold:true,color:switch(level) {
    Support.guess=>warning, Support.failed=>AppTheme.red,
    Support.repeated=>positive, _=>AppTheme.blue,
  });

  Widget _line(ValidatedLine l,int n,{String? label,Key? key})=>Padding(
    padding:const EdgeInsets.only(top:6),
    child:Material(color:identical(active,l)&&ply==n?tint:AppTheme.background,
      borderRadius:BorderRadius.circular(9),child:InkWell(key:key,borderRadius:BorderRadius.circular(9),
      onTap:()=>_show(l,n),child:Padding(padding:const EdgeInsets.symmetric(horizontal:10,vertical:9),
        child:Row(children:[
          const Icon(Icons.play_arrow_rounded,color:AppTheme.blue,size:18),
          const SizedBox(width:5),
          Expanded(child:_text(label??l.formatted(maxPlies:math.max(4,n)),size:13,bold:true,max:3)),
          const SizedBox(width:6),
          _text(l.score.format(),size:13,bold:true,color:AppTheme.blue),
        ])))));

  List<Widget> _summary()=>[
    _card([
      _text('ГЛАВНЫЙ ВОПРОС',size:11,bold:true,color:AppTheme.blue),
      const SizedBox(height:6),
      Text(report.question,style:AppTheme.big(wide?19:15)),
      if(!lens.pos.isGameOver) ...[
        const SizedBox(height:9),
        _text(report.contrast,color:AppTheme.muted),
      ],
      if(report.first case final best?) _line(best,1,key:const Key('lens-best')),
      if(report.lines.length>1) _line(report.lines[1],1),
    ],color:tint),
    if(report.chain.isNotEmpty) _card([
      _title('Как развивается игра'),
      _text('Выберите ход, чтобы увидеть его последствия на доске.',size:13,color:AppTheme.muted),
      for(final step in report.chain) ...[
        const Divider(height:16),
        Material(color:Colors.transparent,child:InkWell(key:Key('lens-step-${step.ply}'),
          onTap:()=>_show(step.line,step.ply),
          child:Padding(padding:const EdgeInsets.symmetric(vertical:4),child:Row(
            crossAxisAlignment:CrossAxisAlignment.start,children:[
            SizedBox(width:wide?116:88,child:_text(step.label,size:13,bold:true,
                color:step.ply.isOdd?AppTheme.blue:AppTheme.muted)),
            Expanded(child:Text(step.note,style:AppTheme.body(13))),
            Icon(Icons.chevron_right,size:18,color:step.line==active && step.ply==ply?AppTheme.blue:AppTheme.faint),
          ])))),
      ],
    ]),
    _card([
      _title('Баланс сил'),
      _text(lens.balance,bold:true),
      for(final side in [Side.white,Side.black]) ...[
        const SizedBox(height:10),
        _text(side==Side.white?'Белые':'Чёрные',bold:true,color:AppTheme.blue),
        _text(lens.features(side)),
      ],
    ]),
    if(report.lines.length>2) _card([
      _title('Другие продолжения'),
      for(final l in report.lines.skip(2)) _line(l,1),
    ]),
  ];

  List<Widget> _pieces()=>[
    if(lens.pieces.isEmpty) _card([_text('На этой стороне остались только король и, возможно, пешки.')])
    else ...[
      _card([
        _title('Какую фигуру улучшить'),
        _badge(Support.guess),
        const SizedBox(height:6),
        _text('Первый кандидат · ${report.candidate!.title}',bold:true),
        if(report.bestRoute(report.candidate!)==null)
          _text('Это оценка по положению фигур. Маршрут улучшения пока не найден.',size:13,color:AppTheme.muted),
        const SizedBox(height:10),
        _text('Оценка учитывает подвижность относительно типа фигуры, защиту и контроль центра. Связки и тактику проверяйте по вариантам.',size:13,color:AppTheme.muted),
        const SizedBox(height:8),
        Wrap(spacing:6,runSpacing:4,children:[
          for(final p in lens.pieces) ChoiceChip(key:Key('piece-${p.square.name}'),
            label:_text(p.title,size:13,bold:true,color:p==selected?Colors.white:AppTheme.ink),selected:p==selected,showCheckmark:false,
            onSelected:(_)=>setState(()=>_piece(p))),
        ]),
      ]),
      if(selected case final p?) _card([
        _title(p.title),
        _text(p.detail),
        if(route case final r?) ...[
          const Divider(height:22),
          _badge(Support.line),
          _text(r.title,bold:true,size:17),
          _text(r.detail),
          _line(r.line,r.ply,key:const Key('lens-route')),
        ] else ...[
          const SizedBox(height:10),
          _text('В проверенных линиях нет маршрута с ростом активности этой фигуры.',color:AppTheme.muted),
        ],
      ]),
      if(report.routes.isNotEmpty) _card([
        _title('Возможные маршруты'),
        for(final r in _distinctRoutes()) _line(r.line,r.ply,label:'${r.piece.title} · ${r.title}'),
      ]),
    ],
  ];

  Iterable<RouteEvidence> _distinctRoutes() sync* {
    final seen=<String>{};
    for(final r in report.routes){
      if(seen.add(r.title)) yield r;
      if(seen.length>=6) return;
    }
  }

  List<Widget> _structure()=>[
    _card([
      _title(lens.structure?.name??'Пешечная структура'),
      _badge(Support.board),
      for(final s in [lens.us,lens.them]) ...[
        const SizedBox(height:10),
        _text(s==Side.white?'Белые':'Чёрные',bold:true),
        _text(lens.pawns(s)),
        if(lens.structure!=null) ...[
          const SizedBox(height:6),
          _text('Типовой план · ${lens.plan(s)}',color:AppTheme.muted),
        ],
      ],
      const SizedBox(height:10),
      _text('Типовые планы относятся к рисунку пешек. Их применимость зависит от положения фигур.',size:12,color:warning),
    ]),
    if(report.lines.isNotEmpty) _card([
      _title('Что меняется в расчёте'),
      for(final l in report.lines.take(4)) ...[
        _line(l,math.min(8,l.san.length)),
        const SizedBox(height:6),
        _text(_change(l,math.min(8,l.san.length)),size:13,color:AppTheme.muted),
      ],
    ]),
  ];

  String _change(ValidatedLine l,int n){
    final d=PositionDelta.compute(l.startFen,l.fens[n-1]);
    final changes=<String>[
      if(d.structureAfter!=null && d.structureAfter!=d.structureBefore) 'Новая структура · ${d.structureAfter}.',
      if(d.filesOpened.isNotEmpty) 'Открылись линии · ${d.filesOpened.join(", ")}.',
      for(final s in [d.white,d.black])
        for(final pair in [('проходные',s.before.passed,s.after.passed),('изолированные',s.before.isolated,s.after.isolated),('сдвоенные',s.before.doubled,s.after.doubled)])
          if(pair.$2.join()!=pair.$3.join()) '${s.white?"Белые":"Чёрные"} · ${pair.$1} · ${pair.$2.isEmpty?"—":pair.$2.join(", ")} → ${pair.$3.isEmpty?"—":pair.$3.join(", ")}.',
    ];
    return changes.isEmpty?'Открытые линии и перечисленные типы пешек без новых изменений.':changes.join(' ');
  }

  List<Widget> _trades()=>[
    _card([
      _title('Что даёт размен'),
      _text('Сравниваем линии до одного и того же хода. Оценка относится ко всему варианту. Учитываются взятие и немедленное ответное взятие на том же поле.',size:13,color:AppTheme.muted),
      if(report.trades.isEmpty) ...[
        const SizedBox(height:8),
        _text('В расчёте нет таких разменов с участием фигур.',bold:true),
      ],
    ]),
    for(final t in report.trades.take(10)) _card([
      _title(t.title),
      _badge(Support.line),
      _line(t.line,t.ply,label:t.line.formatted(maxPlies:t.ply)),
      const SizedBox(height:8),
      _text(_change(t.line,t.ply),size:13,color:AppTheme.muted),
      if(report.alternative(t) case final other?) ...[
        const SizedBox(height:10),
        _text('К этому моменту обе фигуры ещё на доске',bold:true,size:13),
        _line(other,t.ply,label:other.formatted(maxPlies:t.ply)),
      ],
      const SizedBox(height:10),
      _text(report.verdict(t),bold:true),
    ]),
  ];

  List<Widget> _target()=>[
    if(report.first case final best?) ...[
      _card([
        _title('К какой позиции стремиться'),
        if(report.goal case final r?) ...[
          _badge(report.support),
          const SizedBox(height:6),
          _text('${r.piece.title} · ${r.title}',size:16,bold:true),
          _text(r.detail),
        ] else _text('Устойчивого улучшения подвижности не найдено. Показан итог расчёта.',color:AppTheme.muted),
        const SizedBox(height:8),
        _text('Расстановка после ${_label(best,report.targetPly)}',bold:true),
        _text(report.destination,size:13),
        _line(best,report.targetPly,key:const Key('lens-target-line')),
        const SizedBox(height:8),
        _text(_change(best,report.targetPly),size:13,color:AppTheme.muted),
      ]),
      _card([
        _title('Что зависит от соперника'),
        if(report.responses.isEmpty) _text(expanded?'Нет продолжений после первого хода.':'Нажмите «Проверить», чтобы пересчитать ответы на первый ход.')
        else ...[
          if(report.goal case final r?) _text('Проверяем, остаётся ли ${r.piece.title.split(" ").first.toLowerCase()} на ${r.after.square.name} к тому же моменту. Совпадений · ${report.matches} из ${report.responses.length}.')
          else _text('Возможные продолжения после ${best.san.first}.'),
          for(final branch in report.responses) ...[
            const Divider(height:18),
            _text(_label(branch,2),bold:true),
            if(report.goal!=null) _text(switch(report.reaches(branch)) {
              true=>'Фигура на целевом поле',
              false=>'Расстановка отличается',
              null=>'Линия короче срока проверки',
            },color:AppTheme.muted,size:13),
            _line(branch,math.min(branch.san.length,report.targetPly)),
          ],
          const SizedBox(height:10),
          _text('Несовпадение в одной линии не исключает других путей к цели.',size:12,color:AppTheme.muted),
        ],
      ]),
    ] else _card([_text('Для показа расстановки нужен рассчитанный вариант.')]),
  ];

  Widget _tabs()=>Container(padding:const EdgeInsets.all(4),decoration:BoxDecoration(
      color:Colors.white,borderRadius:BorderRadius.circular(13)),
    child:Row(children:[
      for(final tab in LensTab.values) Expanded(
        child:Material(color:page==tab?AppTheme.blue:Colors.white,borderRadius:BorderRadius.circular(9),
          child:InkWell(key:Key('lens-${tab.name}'),onTap:(){
            setState((){page=tab; _reset();});
            if(scroll.hasClients) scroll.jumpTo(0);
          },borderRadius:BorderRadius.circular(9),
          child:SizedBox(height:wide?39:34,child:Center(child:FittedBox(
            fit:BoxFit.scaleDown,child:Padding(padding:const EdgeInsets.symmetric(horizontal:4),
              child:_text(tab.title,size:wide?14:13,bold:true,color:page==tab?Colors.white:AppTheme.ink)))))))),
    ]));

  Widget _details()=>Column(children:[
    _tabs(),
    const SizedBox(height:10),
    Expanded(child:ListView(controller:scroll,padding:EdgeInsets.zero,children:[
      if(error!=null) _card([_text(error!,color:AppTheme.red)]),
      ...switch(page){
        LensTab.summary=>_summary(),LensTab.pieces=>_pieces(),LensTab.structure=>_structure(),
        LensTab.trades=>_trades(),LensTab.target=>_target(),
      },
      _text('Оценки Stockfish за белых. Подсветка и подписи относятся к выбранной линии. Выводы ограничены глубиной и числом проверенных вариантов.',size:12,color:AppTheme.muted),
      const SizedBox(height:14),
    ])),
  ]);

  Widget _board(double size) {
    final l=active;
    final n=ply;
    final path=route?.path??const <Square>[];
    return Column(mainAxisSize:MainAxisSize.min,children:[
      if(wide) Padding(padding:const EdgeInsets.only(bottom:10),child:Row(children:[
        Expanded(child:_text(note,size:15,bold:true,max:1)),
        _text(n.isEven?lens.turn:lens.us==Side.white?'Ход чёрных':'Ход белых',size:13,color:AppTheme.muted),
      ])),
      ClipRRect(borderRadius:BorderRadius.circular(10),child:StaticChessboard(
        key:const Key('insight-board'),size:size,fen:n==0?lens.fen:l!.fens[n-1],
        orientation:flipped?Side.black:Side.white,
        settings:StaticChessboardSettings.fromBoardSettings(BoardView.settings),
        lastMove:n==0?null:Move.parse(l!.uci[n-1]),
        shapes:<Shape>{
          if(n==0 && selected!=null) Circle(color:AppTheme.blue,orig:selected!.square,scale:.82),
          if(n==0) for(var i=1;i<path.length;i++)
            Arrow(color:AppTheme.blue,orig:path[i-1],dest:path[i],scale:.8),
          if(n==1 && page==LensTab.summary && l!=null)
            for(final arrow in report.defenders(l)) Arrow(color:positive,orig:arrow.$1,dest:arrow.$2,scale:.82),
          if(n==0 && page==LensTab.summary)
            for(final p in lens.loose) Circle(color:AppTheme.red,orig:p.square,scale:.82),
        },
      )),
      Row(children:[
        IconButton(tooltip:'К началу',onPressed:n==0?null:()=>_show(l!,0),icon:const Icon(Icons.first_page)),
        IconButton(tooltip:'Назад',onPressed:n==0?null:()=>_show(l!,n-1),icon:const Icon(Icons.chevron_left)),
        Expanded(child:Center(child:_text(n==0?'Исходная':_label(l!,n),bold:true,max:1))),
        IconButton(tooltip:'Вперёд',onPressed:l==null || n>=l.uci.length?null:()=>_show(l,n+1),icon:const Icon(Icons.chevron_right)),
        IconButton(tooltip:'В конец',onPressed:l==null || n>=l.uci.length?null:()=>_show(l,l.uci.length),icon:const Icon(Icons.last_page)),
      ]),
      if(wide && l!=null) ...[
        _text(l.formatted(maxPlies:20),size:13,color:AppTheme.muted,max:2),
        const SizedBox(height:6),
      ],
    ]);
  }

  Widget _header(double width)=>Material(color:Colors.white,child:Row(children:[
    IconButton(key:const Key('lens-close'),onPressed:()=>Navigator.of(context).pop(),
        tooltip:'К партии',icon:const Icon(Icons.arrow_back)),
    Expanded(child:Row(children:[
      Flexible(child:Text('Позиция',style:AppTheme.big(width<460?15:19),maxLines:1,overflow:TextOverflow.ellipsis)),
      if(width>=910) ...[
        Expanded(flex:3,child:Align(alignment:Alignment.centerRight,
            child:_text(report.first==null?lens.turn:'Stockfish · глубина ${report.first!.depth} · вариантов ${report.lines.length}',
                color:AppTheme.muted,size:13,bold:true,max:1))),
        const SizedBox(width:8),
      ],
    ])),
    IconButton(tooltip:'Перевернуть',onPressed:()=>setState(()=>flipped=!flipped),icon:const Icon(Icons.swap_vert)),
    if(active case final l?) Tooltip(message:'Две доски и диалог',child:TextButton(key:const Key('lens-compare'),
      onPressed:token!=null?null:()=>LineStudyScreen.open(context,c,line:l,start:ply==0?1:ply),
      style:TextButton.styleFrom(minimumSize:const Size(44,40)),
      child:width<760?const Icon(Icons.compare_outlined):const Text('Две доски и диалог'))),
    if(!lens.pos.isGameOver) Padding(padding:const EdgeInsets.symmetric(horizontal:6),
      child:Tooltip(message:token==null?'Проверить варианты Stockfish':'Остановить расчёт',
        child:FilledButton(key:const Key('lens-probe'),onPressed:token==null?_analyse:()=>token?.cancel(),
          style:FilledButton.styleFrom(minimumSize:const Size(42,40),
              padding:EdgeInsets.symmetric(horizontal:width<430?8:14)),
          child:width<430 ? Icon(token==null?Icons.fact_check_outlined:Icons.stop)
              :_text(token!=null?'Стоп':expanded?'Обновить':'Проверить',size:14,color:Colors.white,bold:true)))),
  ]));

  Widget _area(BoxConstraints box) {
    final w=box.maxWidth,h=box.maxHeight;
    wide=w>=840 && h>=460;
    if(wide) {
      final size=math.min(w*.51-26,h-163);
      return Row(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
        Container(width:size+24,padding:const EdgeInsets.all(12),
          decoration:BoxDecoration(color:Colors.white,borderRadius:BorderRadius.circular(16)),
          child:_board(size)),
        const SizedBox(width:14),
        Expanded(child:_details()),
      ]);
    }
    if(w>=600 && h<460 && h>=220) {
      final size=math.min(w*.4,h-50);
      return Row(children:[SizedBox(width:math.max(212.0,size),child:_board(size)),
        const SizedBox(width:10),Expanded(child:_details())]);
    }
    return Column(children:[
      if(h>=430) _board(math.min(w,math.min(335.0,h*.41))),
      Expanded(child:_details()),
    ]);
  }

  @override
  Widget build(BuildContext context)=>Focus(autofocus:true,onKeyEvent:(_,event) {
    final l=active;
    if(l==null || event is KeyUpEvent) return KeyEventResult.ignored;
    if(event.logicalKey==LogicalKeyboardKey.arrowRight) {
      _show(l,ply+1);
    } else if(event.logicalKey==LogicalKeyboardKey.arrowLeft) {
      _show(l,ply-1);
    } else {
      return KeyEventResult.ignored;
    }
    return KeyEventResult.handled;
  },child:Scaffold(backgroundColor:AppTheme.background,
    body:SafeArea(child:Column(children:[
      _header(MediaQuery.sizeOf(context).width),
      if(token!=null) ...[
        const LinearProgressIndicator(minHeight:2),
        _text(progress,size:12,color:AppTheme.blue,max:1),
      ],
      Expanded(child:Padding(padding:EdgeInsets.all(MediaQuery.sizeOf(context).width>800?14:8),
        child:LayoutBuilder(builder:(_,box)=>_area(box)))),
    ]))));
}
