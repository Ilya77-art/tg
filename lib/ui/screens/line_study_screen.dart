import 'dart:math' as math;

import 'package:chessground/chessground.dart';
import 'package:dartchess/dartchess.dart' show Side, Move;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/cancel_token.dart';
import '../../core/chess/line_validator.dart';
import '../../core/plans/compass.dart';
import '../../core/plans/strategy_goal.dart';
import '../../core/plans/strategy_lab.dart';
import '../../core/plans/study_session.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/board_view.dart';
import '../widgets/desktop_host.dart';
import '../widgets/chess_text.dart';
import '../../state/study_log.dart';

enum StudyPage { chat, opponent, changes }

/// This route owns the comparison cursor. The source game is never played
/// forward, even while the user is exploring an alternative in the chat.
class LineStudyScreen extends StatefulWidget {
  const LineStudyScreen(this.controller,{super.key,this.seed,this.request,
    this.start=0,this.cost=0,this.initial=StudyPage.chat});
  final AnalysisController controller;
  final ValidatedLine? seed;
  final StrategyGoal? request;
  final int start,cost;
  final StudyPage initial;

  static Future<void> open(BuildContext context, AnalysisController c,
      {ValidatedLine? line, StrategyGoal? goal,int start=0,int cost=0,StudyPage page=StudyPage.chat}) {
    final current=line ?? c.previewLine ?? c.engineLines.firstOrNull;
    final seed=current!=null && current.startFen==c.fen && !current.truncated && !current.isEmpty ? current : null;
    final embedded=DesktopHost.read(context)?.compare;
    final view=LineStudyScreen(c,
      seed:seed,request:goal,initial:page,start:start>0 ? start : seed!=null && identical(seed,c.previewLine) ? c.previewPly : 0,
      cost:cost);
    if(embedded!=null) {
      embedded(view);
      return Future.value();
    }
    return Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>view));
  }

  @override
  State<LineStudyScreen> createState()=>_LineStudyState();
}

class _LineStudyState extends State<LineStudyScreen> {
  late final c=widget.controller;
  late final root=c.fen;
  late bool flip=c.flipped;
  late StudyPage page=widget.initial;
  final input=TextEditingController();
  final inputFocus=FocusNode();
  final feed=ScrollController();
  StudySession? data;
  StudySession get s=>data!;
  CancelToken? token;
  String? error;
  String progress='';
  bool get busy=>token!=null;
  bool wide=false;
  static const pale=Color(0xFFEEF1FF);

  @override
  void initState(){
    super.initState();
    if(widget.seed case final seed?) {
      data=StudySession(seed,request:widget.request,start:widget.start,cost:widget.cost);
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if(!mounted) return;
      if(data==null) { _load(); }
      else if(page==StudyPage.opponent) { _probe(); }
    });
  }

  @override
  void dispose(){
    token?.cancel();
    input.dispose();
    inputFocus.dispose();
    feed.dispose();
    super.dispose();
  }

  void _report(String text) {
    if(mounted && busy) setState(()=>progress=text);
  }

  void _top(){
    if(feed.hasClients) feed.jumpTo(0);
  }

  Future<void> _run(String message,Future<void> Function(StrategyLab) task) async {
    if(busy) return;
    setState((){token=CancelToken(); progress=message; error=null;});
    final t=token!;
    try {
      if(c.fen!=root) throw const FormatException('Позиция изменилась. Откройте разбор заново.');
      if(AnalysisController.gameOverOf(root) case final end?) throw FormatException(end.text);
      await c.inStrategy(t,task);
    } on FormatException catch(e) {
      error=e.message;
    } catch(e) {
      error=e is StateError ? e.message.toString() : 'Не удалось рассчитать ход. Выберите другую ветку или повторите запрос.';
    } finally {
      if(mounted) {
        setState((){
          token=null;
          if(t.isCancelled) error='Расчёт остановлен.';
        });
        _top();
      }
    }
  }

  Future<void> _load() async {
    await _run('Ищу продолжение', (lab) async {
      final choices=await Compass(lab,_report).variations(root);
      if(choices.isEmpty) throw const FormatException('Здесь нет продолжения.');
      if(mounted && !lab.cancel.isCancelled) data=StudySession(choices.first,request:widget.request);
    });
    if(mounted && data!=null && page==StudyPage.opponent) _probe();
  }

  void _probe()=>_run('Проверяю ответы на ${s.anchorLabel}',
      (lab)=>s.investigate(lab,report:_report));

  void _page(StudyPage next) {
    if (busy) return;
    setState((){page=next; error=null;});
    _top();
    if(next==StudyPage.opponent && s.replies.isEmpty) _probe();
  }

  void _ask(String text) {
    if(busy || text.trim().isEmpty) return;
    inputFocus.unfocus();
    _run('Проверяю вариант', (lab) async {
      final note=c.remember(text,lines:[s.line],ply:s.ply);
      final reply=await s.ask(text,lab,style:c.style.summary);
      if(!mounted || lab.cancel.isCancelled) return;
      note.answer=reply;
      note.lines=[s.line];
      note.ply=s.ply;
      c.journal.save();
      if(mounted && !lab.cancel.isCancelled && text==input.text) input.clear();
    });
  }

  void _seek(int n) {
    if(busy || data==null) return;
    final old=s.anchor;
    setState((){
      error=null;
      s.seek(n);
    });
    if(page==StudyPage.opponent && old!=s.anchor) _probe();
  }

  void _undo() {
    setState((){
      error=null;
      s.undo();
    });
    _top();
    if(page==StudyPage.opponent && s.replies.isEmpty) _probe();
  }

  Widget _text(String label,{double size=14,Color color=AppTheme.ink,bool bold=false,int? max}) =>
      Text(label,maxLines:max,overflow:max==null ? null : TextOverflow.ellipsis,
        style:AppTheme.body(size,color:color,weight:bold?FontWeight.w800:FontWeight.w500));

  Widget _card(Widget child,{Color color=Colors.white,double padding=14}) =>
      Container(padding:EdgeInsets.all(padding),decoration:BoxDecoration(
          color:color,borderRadius:BorderRadius.circular(16)),child:child);

  Widget _head(double width)=>Material(color:Colors.white,child:SizedBox(height:52,
    child:Row(children:[
      IconButton(key:const Key('study-close'),tooltip:'К партии',
        onPressed:_close,icon:const Icon(Icons.arrow_back)),
      Expanded(child:Text('Две доски',maxLines:1,overflow:TextOverflow.ellipsis,style:AppTheme.big(width<460?15:18))),
      if(width>=710 && data!=null) ...[
        _text('Разбор за ${s.turn}',color:AppTheme.muted,bold:true),
        const SizedBox(width:16),
      ],
      if(data!=null) ...[
        IconButton(key:const Key('study-undo'),tooltip:'К предыдущей ветке',
            onPressed:busy || !s.canUndo ? null : _undo,icon:const Icon(Icons.undo)),
        IconButton(key:const Key('study-flip'),tooltip:'Перевернуть обе доски',
            onPressed:()=>setState(()=>flip=!flip),icon:const Icon(Icons.swap_vert)),
        if(width>=600) TextButton.icon(
          onPressed:busy ? null : _preview,icon:const Icon(Icons.play_arrow,size:18),
          label:const Text('На главную доску'))
        else IconButton(onPressed:busy?null:_preview,tooltip:'На главную доску',icon:const Icon(Icons.play_arrow)),
      ],
      const SizedBox(width:6),
    ])));

  void _close(){
    final embedded=DesktopHost.read(context)?.compare;
    if(embedded!=null) {embedded(null);} else {Navigator.of(context).pop();}
  }

  void _preview(){
    if(c.fen==root) c.previewStudy(s.line,s.ply);
    _close();
  }

  Widget _board(int n,bool left,double length) {
    final caption=left ? (n==0?'Исходная':'Закреплено') : 'Вариант';
    return SizedBox(width:length,child:Column(mainAxisSize:MainAxisSize.min,children:[
      SizedBox(height:wide?34:27,child:Row(children:[
        Expanded(child:_text(caption,bold:true,size:wide?15:12,max:1,color:left?AppTheme.ink:AppTheme.blue)),
        _text(n==0?'':s.label(n),size:wide?14:11,bold:true,color:AppTheme.muted),
      ])),
      ClipRRect(borderRadius:BorderRadius.circular(8),child:StaticChessboard(
        key:Key(left?'before-board':'after-board'),size:length,fen:s.fenAt(n),
        orientation:flip?Side.black:Side.white,
        settings:StaticChessboardSettings.fromBoardSettings(BoardView.settings),
        lastMove:n==0 ? null : Move.parse(s.line.uci[n-1]),
      )),
    ]));
  }

  Widget _boards(double maxHeight) => LayoutBuilder(builder:(_,box){
    final gap=wide?16.0:8.0;
    final length=math.max(62.0,math.min((box.maxWidth-gap)/2,maxHeight));
    return Row(mainAxisAlignment:MainAxisAlignment.center,crossAxisAlignment:CrossAxisAlignment.start,children:[
      _board(s.pin,true,length),SizedBox(width:gap),_board(s.ply,false,length),
    ]);
  });

  Widget _transport()=>Row(children:[
    IconButton(key:const Key('pin-position'),tooltip:s.pin>0?'Вернуть исходную позицию':'Закрепить позицию слева',
      icon:Icon(s.pin==0?Icons.push_pin_outlined:Icons.push_pin,size:19,color:s.pin==0?AppTheme.muted:AppTheme.blue),
      onPressed:busy || (s.ply==0 && s.pin==0) ? null : (){
        setState(()=>s.pin=s.pin==0?s.ply:0);
        if(s.pin>0) c.remember('Закреплено · ${s.label(s.pin)}',lines:[s.line],ply:s.pin,pinned:true);
      }),
    IconButton(key:const Key('step-back'),tooltip:'На ход назад',icon:const Icon(Icons.chevron_left),
      onPressed:busy || s.ply<=s.pin ? null : ()=>_seek(s.ply-1)),
    Expanded(child:SliderTheme(data:SliderTheme.of(context).copyWith(trackHeight:4,
        thumbShape:const RoundSliderThumbShape(enabledThumbRadius:6)),child:Slider(
      key:const Key('line-slider'),value:s.ply.toDouble(),min:s.pin.toDouble(),max:s.line.san.length.toDouble(),
      onChangeEnd:(_){if(page==StudyPage.opponent && s.replies.isEmpty && !busy) _probe();},
      onChanged:busy ? null : (v)=>setState(()=>s.seek(v.round()))))),
    _text('${s.ply} / ${s.line.san.length}',size:12,bold:true),
    IconButton(key:const Key('step-forward'),tooltip:'Следующий ход',icon:const Icon(Icons.chevron_right),
      onPressed:busy || s.ply>=s.line.san.length ? null : ()=>_seek(s.ply+1)),
    IconButton(key:const Key('line-end'),tooltip:'В конец',icon:const Icon(Icons.last_page),
      onPressed:busy || s.ply>=s.line.san.length ? null : ()=>_seek(s.line.san.length)),
  ]);

  Widget _notation()=>SizedBox(height:38,child:ListView.separated(
    key:const Key('study-line'),scrollDirection:Axis.horizontal,itemCount:s.line.san.length,
    separatorBuilder:(_,_)=>const SizedBox(width:4),
    itemBuilder:(_,i)=>Center(child:Material(
      borderRadius:BorderRadius.circular(7),
      color:s.ply==i+1 ? AppTheme.blue : i==s.anchor ? pale : Colors.transparent,
      child:InkWell(key:Key('study-move-$i'),onTap:busy || i+1<s.pin ? null : ()=>_seek(i+1),
        borderRadius:BorderRadius.circular(7),
        child:Padding(padding:const EdgeInsets.symmetric(horizontal:8,vertical:6),
          child:_text(s.label(i+1),size:13,bold:true,color:s.ply==i+1 ? Colors.white :
              i+1<s.pin ? AppTheme.faint : i==s.anchor ? AppTheme.blue : AppTheme.ink))),
    ))));

  Widget _changes() {
    final facts=s.comparison;
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      Text('Что изменилось',style:AppTheme.big(15)),
      const SizedBox(height:8),
      _text(facts.summary),
      const SizedBox(height:8),
      for(final row in facts.rows)
        Padding(padding:const EdgeInsets.symmetric(vertical:4),child:Row(children:[
          Expanded(child:_text(row.$1,size:13,color:AppTheme.muted)),
          SizedBox(width:56,child:Center(child:_text(row.$2,size:13,bold:true))),
          const Icon(Icons.arrow_forward,size:15,color:AppTheme.faint),
          SizedBox(width:56,child:Center(child:_text(row.$3,size:13,bold:true,
              color:row.$2==row.$3?AppTheme.ink:AppTheme.blue))),
        ])),
      const SizedBox(height:6),
      _text('Пары значений приведены за белых / чёрных. В центре считаются атакуемые поля d4, e4, d5 и e5. Прикрытие — число пешек перед королём.',size:12,color:AppTheme.muted),
    ]);
  }

  Widget _tabs()=>Row(children:[
    for(final t in StudyPage.values)
      Expanded(child:Padding(padding:const EdgeInsets.symmetric(horizontal:2),child:Material(
        color:page==t ? AppTheme.blue : AppTheme.background,borderRadius:BorderRadius.circular(10),
        child:InkWell(key:Key('room-${t.name}'),onTap:busy ? null : ()=>_page(t),
          borderRadius:BorderRadius.circular(10),child:SizedBox(height:38,child:Center(child:FittedBox(
            fit:BoxFit.scaleDown,child:Padding(padding:const EdgeInsets.symmetric(horizontal:6),
              child:_text(const ['Диалог','Соперник','Изменения'][t.index],size:13,bold:true,
                color:page==t?Colors.white:AppTheme.ink))))))))),
  ]);

  List<Widget> _chat() => [
    if(s.goal.description.isNotEmpty) ...[
      _text(s.goal.description,size:13,color:AppTheme.blue,bold:true),const SizedBox(height:12),
    ],
    if(s.history.isEmpty) ...[
      Text('Обсудить план',style:AppTheme.big(16)),
      const SizedBox(height:8),
      _text('Выберите ход под досками или спросите, как изменится игра при другом ответе.'),
    ],
    Wrap(spacing:6,runSpacing:4,children:[
      for(final prompt in ['Что изменилось?', 'Что задумал соперник?', 'Сделай надёжнее', 'А без размена ферзей?', 'Что дальше?'])
        ActionChip(label:_text(prompt,size:13,bold:true),onPressed:busy?null:()=>_ask(prompt)),
    ]),
    for(final (index,h) in s.history.reversed.indexed) ...[
      const SizedBox(height:12),
      Align(alignment:Alignment.centerRight,child:_card(_text(h.$1,bold:true),color:pale,padding:10)),
      const SizedBox(height:8),
      ChessText((DesktopHost.of(context)?.detail??c.journal.detail)==Detail.brief?h.$2.split('. ').first:h.$2,c,
        key:Key('study-answer-$index'),line:s.line,style:AppTheme.body(14)),
      if(c.journal.detail==Detail.expert && index==0)
        _text('${s.line.formatted()} · ${s.line.score.format()} · глубина ${s.line.depth}'),
      const Divider(height:18),
    ],
    if(c.llm.current case final model? when !model.isLocal)
      _text('Для свободных вопросов ${model.name} получает факты разбора и до четырёх предыдущих реплик.',size:12,color:AppTheme.muted),
  ];

  List<Widget> _opponent()=>[
    Text('Ответы на ${s.anchorLabel}',style:AppTheme.big(16)),
    const SizedBox(height:6),
    _text('Выберите свой ход для анализа. Оценки Stockfish даны за белых.',size:13,color:AppTheme.muted),
    Wrap(spacing:5,children:[
      for(var i=0;i<s.line.san.length;i+=2)
        ChoiceChip(key:Key('probe-$i'),selected:i==s.anchor,showCheckmark:false,label:Text(s.label(i+1)),
          onSelected:busy ? null : (_){
            setState(()=>s.setAnchor(i));
            _probe();
          }),
    ]),
    if(!busy && s.replies.isEmpty && error==null) _text('Игра завершена. Выберите более ранний ход.'),
    for(final (i,item) in s.replies.indexed) ...[
      const Divider(height:18),
      Row(children:[
        Expanded(child:_text('${i+1}. ${item.reply.line.san.first}',bold:true,size:16)),
        _text('${item.reply.line.score.format()}  ·  глубина ${item.reply.line.depth}',color:AppTheme.blue,size:13,bold:true),
      ]),
      const SizedBox(height:4),
      _text(item.reply.goal,bold:true),
      _text(item.reply.defence),
      if(item.continuity.isNotEmpty) _text(item.continuity,color:AppTheme.muted),
      if(item.fit.isNotEmpty) _text(item.fit,color:AppTheme.blue,size:13),
      if(item.choice case final choice?) _text(choice.explain,size:12,color:AppTheme.muted),
      Align(alignment:Alignment.centerLeft,child:TextButton.icon(
        key:Key('explore-reply-$i'),icon:const Icon(Icons.call_split,size:17),label:const Text('Показать и обсудить'),
        onPressed:busy ? null : (){
          setState((){
            s.record('А если ${item.reply.line.san.first}?',item.summary);
            s.choose(item);
            c.remember('А если ${item.reply.line.san.first}?',answer:item.summary,lines:[s.line],ply:s.ply);
            page=StudyPage.chat;
          });
          _top();
        })),
    ],
  ];

  Widget _input()=>TextField(key:const Key('room-question'),controller:input,focusNode:inputFocus,
    enabled:!busy,minLines:1,maxLines:3,style:AppTheme.body(14),
    onSubmitted:_ask,textInputAction:TextInputAction.send,
    decoration:InputDecoration(isDense:true,hintText:'А если он сыграет…',
      suffixIcon:IconButton(key:const Key('room-send'),tooltip:'Спросить',
        icon:const Icon(Icons.send_rounded,color:AppTheme.blue),onPressed:()=>_ask(input.text))));

  Widget _side()=>_card(Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
    _tabs(),
    const SizedBox(height:8),
    _text('Развилка после ${s.anchorLabel}',color:AppTheme.blue,bold:true,size:13,max:1),
    if (busy) _loading(),
    Expanded(child:SingleChildScrollView(controller:feed,padding:const EdgeInsets.only(top:10,bottom:10),child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      if(error!=null) _text(error!,color:AppTheme.red),
      if(page==StudyPage.chat) ..._chat(),
      if(page==StudyPage.opponent) ..._opponent(),
      if(page==StudyPage.changes) _changes(),
    ]))),
    if(page==StudyPage.chat) _input(),
  ]),padding:wide?14:9);

  Widget _loading()=>Column(mainAxisSize:MainAxisSize.min,children:[
    const LinearProgressIndicator(minHeight:2),
    TextButton(onPressed:()=>token?.cancel(),child:Text('$progress · Стоп',maxLines:1,overflow:TextOverflow.ellipsis)),
  ]);

  Widget _content(BoxConstraints box) {
    wide=box.maxWidth>=940 && box.maxHeight>=455;
    if(data==null) return Center(child:SizedBox(width:300,child:busy?_loading():
        Column(mainAxisSize:MainAxisSize.min,children:[
          _text(error??'Загружаю позицию…'),
          if(error!=null) TextButton(onPressed:_load,child:const Text('Повторить')),
        ])));
    if(!wide) {
      final room=box.maxHeight;
      return Column(children:[
        if(room>=455) _card(Column(children:[
          _boards(math.min(280.0,math.max(112.0,room*.34))),
          _transport(),
          if(room>=540) _notation(),
        ]),padding:6),
        if(room>=455) const SizedBox(height:7),
        Expanded(child:_side()),
      ]);
    }
    final plan=s.idea;
    return Row(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      Expanded(child:Column(children:[
        _card(Column(mainAxisSize:MainAxisSize.min,children:[
          _boards(math.max(160.0,box.maxHeight-305)),
          _transport(),_notation(),
        ]),padding:12),
        const SizedBox(height:10),
        Expanded(child:_card(SingleChildScrollView(child:Column(
          crossAxisAlignment:CrossAxisAlignment.stretch,children:[
          Text(plan.title,style:AppTheme.big(16)),
          const SizedBox(height:6),
          ChessText(plan.idea,c,line:s.line,style:AppTheme.body(14)),
          const Divider(height:20),
          _text(s.comparison.summary,color:AppTheme.muted),
        ])))),
      ])),
      const SizedBox(width:12),
      SizedBox(width:(box.maxWidth*.30).clamp(345.0,465.0),child:_side()),
    ]);
  }

  @override
  Widget build(BuildContext context)=>Focus(
    autofocus:true,
    onKeyEvent:(_,event){
      if(data==null || busy || inputFocus.hasFocus || event is KeyUpEvent) return KeyEventResult.ignored;
      final key=event.logicalKey;
      if(key!=LogicalKeyboardKey.arrowLeft && key!=LogicalKeyboardKey.arrowRight) return KeyEventResult.ignored;
      _seek(s.ply+(key==LogicalKeyboardKey.arrowLeft ? -1 : 1));
      return KeyEventResult.handled;
    },
    child:Scaffold(
    backgroundColor:AppTheme.background,
    body:SafeArea(child:LayoutBuilder(builder:(_,box)=>Column(children:[
      if(box.maxHeight>340) _head(box.maxWidth),
      Expanded(child:Padding(padding:EdgeInsets.all(box.maxWidth>900?12:6),
        child:LayoutBuilder(builder:(_,area)=>_content(area)))),
    ])))));
}
