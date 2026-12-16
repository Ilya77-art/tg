part of 'analysis_screen.dart';

/// Each document owns its move tree. A tab switch only changes the active
/// cursor, so analysis never overwrites another game's variations.
class _Document {
  _Document(this.tree, this.cursor, this.name, [this.source]);
  final GameTree tree;
  MoveNode cursor;
  final String name;
  final BookGame? source;
}

class _DesktopWorkspace extends StatefulWidget {
  const _DesktopWorkspace(this.controller);
  final AnalysisController controller;

  @override
  State<_DesktopWorkspace> createState() => _DesktopWorkspaceState();
}

class _DesktopWorkspaceState extends State<_DesktopWorkspace> {
  late final c = widget.controller;
  final docs = <_Document>[];
  late _Document doc;
  final pages = <DeskTool,Widget>{};
  final keys = <DeskTool,Key>{};
  final tabs = ScrollController();
  final boardFocus = FocusNode();
  final question=TextEditingController();
  final queryFocus=FocusNode();
  Widget? comparison;
  void _compare(Widget? view) {
    setState((){
      focusOnly=false;
      comparison=view==null?null:KeyedSubtree(key:UniqueKey(),child:view);
    });
    if(view==null) boardFocus.requestFocus();
  }

  void _boards() => LineStudyScreen.open(boardFocus.context!,c);

  DeskTool? active;
  bool initialized = false, focusOnly = false, importing = false;
  double boardRatio = .44, toolRatio = .295, engineRatio = .44;
  DesktopBook? imported;
  String? source;
  int number = 1;
  String pane = 'both';
  static const modes = {'both':'Нотация и движок','moves':'Только нотация','engine':'Только движок'};

  static const labels = {
    DeskTool.plans:'Планы', DeskTool.search:'Поиск', DeskTool.book:'База',
    DeskTool.study:'Разбор', DeskTool.coach:'Тренер',
  };
  static const icons = {
    DeskTool.plans:Icons.explore_outlined, DeskTool.search:Icons.search,
    DeskTool.book:Icons.storage_outlined, DeskTool.study:Icons.map_outlined,
    DeskTool.coach:Icons.school_outlined,
  };

  @override
  void initState() {
    super.initState();
    doc = _Document(c.tree,c.current,c.gameLabel ?? 'Партия 1');
    docs.add(doc);
    c.addListener(_changed);
    _restoreLayout();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (!initialized) {
      initialized = true;
      if (MediaQuery.sizeOf(context).width >= 1090) active = DeskTool.plans;
    }
  }

  @override
  void dispose() {
    c.removeListener(_changed);
    tabs.dispose();
    boardFocus.dispose();
    question.dispose();
    queryFocus.dispose();
    super.dispose();
  }

  Future<void> _restoreLayout() async {
    final store = c.session;
    if (store == null) return;
    try {
      final saved = await store.getString('desktop.layout.v2');
      final parts = (saved ?? await store.getString('desktop.layout.v1'))?.split(',');
      final values = parts?.take(3).map(int.parse).toList();
      if (mounted && values!=null && values.length==3) {
        setState(() {
          if (parts != null && parts.length == 5 && modes.containsKey(parts[3])) {
            pane = parts[3];
            active = DeskTool.values.where((t)=>t.name==parts[4]).firstOrNull;
          }
          boardRatio = values[0]/1000;
          toolRatio = values[1]/1000;
          engineRatio = values[2]/1000;
        });
      }
    } catch (_) { /* use initial layout */ }
  }

  void _saveLayout() {
    final data = [boardRatio,toolRatio,engineRatio].map((v)=>(v*1000).round()).join(',');
    c.session?.setString('desktop.layout.v2','$data,$pane,${active?.name??"-"}').catchError((Object _) {});
  }

  void _changed() {
    if (identical(doc.cursor,c.current) && identical(doc.tree,c.tree)) return;
    if (!identical(doc.tree,c.tree)) {
      doc = docs.where((d)=>identical(d.tree,c.tree)).firstOrNull ??
          _Document(c.tree,c.current,c.gameLabel ?? 'Партия ${++number}');
      if (!docs.contains(doc)) docs.add(doc);
      _revealTab();
    }
    doc.cursor=c.current;
    comparison=null;
    // Calculations belong to one board. Discard old tasks on any move.
    for (final tool in [DeskTool.plans,DeskTool.study,DeskTool.coach]) {
      pages.remove(tool);
      keys[tool]=UniqueKey();
    }
    if (active == DeskTool.study) active = DeskTool.plans;
    setState(() {});
  }

  void _revealTab() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !tabs.hasClients) return;
      final left = 188.0 * docs.indexOf(doc);
      final pos = tabs.position;
      final x = left < pos.pixels ? left :
          math.max(pos.pixels, left + 188 - pos.viewportDimension);
      tabs.jumpTo(x.clamp(0.0,pos.maxScrollExtent));
    });
  }

  void _select(_Document d) {
    boardFocus.requestFocus();
    if (doc!=d) {
      ScaffoldMessenger.of(context).hideCurrentSnackBar();
      c.activateGame(d.tree,d.cursor);
    }
  }

  Future<void> _closeTab(_Document d) async {
    if (d.tree.root.children.isNotEmpty || d.tree.rootFen!=GameTree().rootFen) {
      final ok=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
        title:const Text('Закрыть партию?'),
        content:Text('«${d.name}»\nНесохранённые изменения будут потеряны.'),
        actions:[
          TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
          TextButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Закрыть')),
        ],
      ));
      if(!mounted || ok!=true) return;
    }
    if(doc==d) {
      if(docs.length==1) {
        _new();
      } else {
        _select(docs[docs.indexOf(d)==0 ? 1 : docs.indexOf(d)-1]);
      }
    }
    setState(()=>docs.remove(d));
  }

  void _new() {
    final game=GameTree();
    _select(_Document(game,game.root,'Партия ${number+1}'));
  }

  void _openHit(BookHit hit) {
    final g=hit.game;
    _Document? target;
    MoveNode? matched;
    // Reuse a tab only if the matching line still exists. Do not silently
    // recreate a continuation that the player deleted while editing.
    for (final tab in docs.where((d) => identical(d.source,g))) {
      MoveNode? cursor = tab.tree.root;
      for (final move in g.moves.take(hit.ply)) {
        cursor = cursor?.children.where((n) => n.uci == move.uci).firstOrNull;
        if (cursor == null) break;
      }
      if (cursor != null) {
        target = tab;
        matched = cursor;
        break;
      }
    }
    if(target==null) {
      final tree=GameTree.fromPgn(g.tree.toPgn());
      target=_Document(tree,tree.root,g.title,g);
      docs.add(target);
      matched = hit.ply == 0 ? tree.root : tree.mainline()[hit.ply-1];
    }
    final node = matched!;
    if (target==doc) {
      if(c.previewLine!=null) c.closePreview();
      c.goTo(node);
    } else {
      target.cursor=node;
      _select(target);
    }
  }

  static Future<DesktopBook> _parse(String text) => Isolate.run(()=>DesktopBook.parse(text));

  Future<void> _openFile({bool asBook=false}) async {
    if(importing) return;
    setState(()=>importing=true);
    try {
      final file=await picker.openFile(acceptedTypeGroups:const [
        picker.XTypeGroup(label:'Шахматные партии и позиции',extensions:['pgn','fen','txt']),
      ]);
      if(!mounted || file==null) return;
      if(await file.length()>16*1024*1024) throw const FormatException('Для этого окна выберите файл до 16 МБ.');
      final input=utf8.decode(await file.readAsBytes()).trim();
      if(!mounted) return;
      if(AnalysisController.looksLikeFen(input)) {
        final error=c.loadFen(input.split('\n').first.trim());
        if(error!=null) throw FormatException(error);
        return;
      }
      final data=await _parse(input);
      if(!mounted) return;
      if(data.games.length==1 && !asBook && data.skipped==0) {
        final g=data.games.single;
        _openHit((game:g,ply:g.moves.length));
      } else {
        imported=data;
        source=file.name;
        _present(DeskTool.book,_book());
      }
    } catch(e) {
      if(mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content:Text(
        e is FormatException ? e.message : 'Не удалось прочитать файл. Выберите PGN или FEN в UTF-8.')));
    } finally {
      if(mounted) setState(()=>importing=false);
    }
  }

  DesktopBookPanel _book()=>DesktopBookPanel(
    imported:imported,source:source,onImport:()=>_openFile(asBook:true),open:_openHit,
  );

  Widget _page(DeskTool tool)=>switch(tool) {
    DeskTool.search=>const SearchScreen(),
    DeskTool.plans=>CompassScreen(c,''),
    DeskTool.book=>_book(),
    DeskTool.study=>StrategyScreen(c),
    DeskTool.coach=>CoachScreen(controller:c),
  };

  void _present(DeskTool tool,Widget panel) {
    boardFocus.requestFocus();
    setState(() {
      focusOnly=false;
      comparison=null;
      active=tool;
      pages[tool]=panel;
      keys[tool]=UniqueKey();
    });
    _saveLayout();
  }

  void _show(DeskTool? tool) {
    boardFocus.requestFocus();
    setState(() {
      focusOnly=false;
      comparison=null;
      active=tool;
      if(tool!=null) pages.putIfAbsent(tool,()=>_page(tool));
    });
    _saveLayout();
  }

  void _step(int delta) {
    boardFocus.requestFocus();
    if(c.previewLine!=null) {
      c.previewStep(delta);
    } else if(delta<0) {
      c.back();
    } else {
      c.forward();
    }
  }

  void _end(bool last) {
    final pv=c.previewLine;
    if(pv!=null) {
      c.previewGoTo(last?pv.san.length:0);
    } else if(last) {
      c.toEnd();
    } else {
      c.toStart();
    }
  }

  void _escape() {
    if(comparison!=null) {
      _compare(null);
    } else if(c.previewLine!=null) {
      c.closePreview();
    } else if(focusOnly) {
      setState(()=>focusOnly=false);
    } else {
      _show(null);
    }
  }

  void _setPane(String value) {
    setState(()=>pane=value);
    _show(MediaQuery.sizeOf(context).width < 1084 ? null : active);
  }

  void _resetLayout() {
    setState(() {
      boardRatio=.44; toolRatio=.295; engineRatio=.44; pane='both';
    });
    _show(MediaQuery.sizeOf(context).width>=1090 ? DeskTool.plans : null);
  }

  Future<void> _layoutMenu() async {
    final selection=await showDialog<String>(context:context,builder:(ctx)=>SimpleDialog(
      title:const Text('Рабочее место'),
      children:[
        for(final e in modes.entries)
          ListTile(key:Key('layout-${e.key}'),title:Text(e.value),selected:pane==e.key,
            trailing:pane==e.key?const Icon(Icons.check):null,onTap:()=>Navigator.pop(ctx,e.key)),
        const Divider(),
        ListTile(leading:const Icon(Icons.school_outlined),title:const Text('Тренировка без подсказок'),
          trailing:const Text('F11'),onTap:()=>Navigator.pop(ctx,'focus')),
        ListTile(key:const Key('reset-layout'),leading:const Icon(Icons.restore),
          title:const Text('Исходная раскладка'),onTap:()=>Navigator.pop(ctx,'reset')),
        const Padding(padding:EdgeInsets.symmetric(horizontal:24),child:Text('Размеры и выбор панелей сохраняются автоматически.')),
      ]));
    if(!mounted || selection==null) return;
    if(selection=='reset') return _resetLayout();
    if(selection=='focus') return _focus();
    _setPane(selection);
  }

  void _focus() {
    if(comparison!=null) _compare(null);
    boardFocus.requestFocus();
    setState(()=>focusOnly=!focusOnly);
  }

  void _mistake(int direction) {
    final moves = c.review?.marked() ?? [];
    if(moves.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content:Text('В проверенной части партии нет отмеченных ошибок.')));
      return;
    }
    final ply=c.current.ply;
    final target=direction>0
        ? moves.where((m)=>m.node.ply>ply).firstOrNull??moves.first
        : moves.reversed.where((m)=>m.node.ply<ply).firstOrNull??moves.last;
    if(c.previewLine!=null) c.closePreview();
    c.goTo(target.node);
    boardFocus.requestFocus();
  }

  Future<void> _commands() async {
    final commands=<String,VoidCallback>{
      'Журнал исследований    Ctrl+J':()=>_research(context,c),
      'Тренер · Мои партии и ошибки    Ctrl+T':()=>_show(DeskTool.coach),
      'Стратегии и сравнение    Ctrl+3':()=>StrategyDesk.open(context,c),
      'Позиция    Ctrl+1':()=>PositionScreen.open(context,c),
      'Две доски и диалог    Ctrl+2':_boards,
      'Следующая ошибка    F8':()=>_mistake(1),
      'Предыдущая ошибка    Shift+F8':()=>_mistake(-1),
      'Рабочее место · панели    Ctrl+L':_layoutMenu,
      'Доска без подсказок    F11':_focus,
      'Планы    Ctrl+P':()=>_show(DeskTool.plans),
      'Поиск идей    Ctrl+F':()=>_present(DeskTool.search,const SearchScreen(edit:true)),
      'База партий    Ctrl+D':()=>_show(DeskTool.book),
      'Открыть файл PGN или FEN    Ctrl+O':_openFile,
      'Новая партия    Ctrl+N':_new,
      'Сохранить партию    Ctrl+S':()=>PositionInputSheet.saveFile(context),
      'Перевернуть доску    Ctrl+B':c.flip,
      'Горячие клавиши':_help,
      'Настройки':()=>Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>const SettingsScreen())),
    };
    var query='';
    final choice=await showDialog<String>(context:context,builder:(ctx)=>StatefulBuilder(builder:(ctx,refresh){
      final items=commands.keys.where((s)=>s.toLowerCase().contains(query)).toList();
      return Dialog(child:SizedBox(width:510,height:470,child:Column(children:[
        Padding(padding:const EdgeInsets.all(14),child:TextField(
          key:const Key('command-search'),autofocus:true,
          decoration:const InputDecoration(prefixIcon:Icon(Icons.search),hintText:'Найти команду'),
          onChanged:(q)=>refresh(()=>query=q.trim().toLowerCase()),
          onSubmitted:(_){if(items.isNotEmpty) Navigator.pop(ctx,items.first);},
        )),
        if(items.isEmpty) const Text('Команда не найдена'),
        Expanded(child:ListView(key:ValueKey(query),children:[
          for(final (i,name) in items.indexed)
            ListTile(selected:i==0,selectedTileColor:const Color(0xFFEDF0FF),
              title:Text(name.split('    ').first),
              trailing:Text(name.split('    ').elementAtOrNull(1)??'',style:AppTheme.body(13,color:AppTheme.muted)),
              onTap:()=>Navigator.pop(ctx,name)),
        ])),
      ])));
    }));
    if(mounted && choice!=null) commands[choice]?.call();
  }

  void _help() => showDialog<void>(context:context,builder:(ctx)=>AlertDialog(
    title:const Text('Управление с клавиатуры'),
    content:const SingleChildScrollView(child:Text(
      'Ctrl + /     Вопрос по позиции\nCtrl + J     Исследования\nCtrl + K     Найти команду\nCtrl + L     Настроить панели\nF8 / Shift + F8     Следующая / предыдущая ошибка\n'
      '←  →   и колесо над доской     Ходы\nHome / End     Начало и конец\nEsc     Выйти из просмотра\n'
      'Ctrl + 1     Разбор позиции\nCtrl + 2     Две доски и диалог\nCtrl + 3     Стратегии и сравнение\nF11     Доска без подсказок\nCtrl + Tab     Следующая партия\nCtrl + N     Новая партия\n'
      'Ctrl + O / S     Открыть / сохранить\nCtrl + F     Поиск\nCtrl + P     Планы\n'
      'Ctrl + D     База партий\nCtrl + T     Тренер\nCtrl + B     Перевернуть доску\n\n'
      'Правая кнопка на ходе открывает комментарий.\nПравая кнопка на доске рисует стрелку или круг.')),
    actions:[TextButton(onPressed:()=>Navigator.pop(ctx),child:const Text('Закрыть'))],
  ));

  KeyEventResult _onKey(FocusNode _, KeyEvent event) {
    final current = FocusManager.instance.primaryFocus?.context;
    if (current?.findAncestorWidgetOfExactType<EditableText>() != null &&
        event.logicalKey != LogicalKeyboardKey.escape &&
        event.logicalKey != LogicalKeyboardKey.f11) {
      return KeyEventResult.ignored;
    }
    for (final entry in _bindings.entries) {
      if (entry.key.accepts(event, HardwareKeyboard.instance)) {
        entry.value();
        return KeyEventResult.handled;
      }
    }
    return KeyEventResult.ignored;
  }

  Map<ShortcutActivator,VoidCallback> get _bindings => {
    const SingleActivator(LogicalKeyboardKey.arrowLeft):()=>_step(-1),
    const SingleActivator(LogicalKeyboardKey.arrowRight):()=>_step(1),
    const SingleActivator(LogicalKeyboardKey.home):()=>_end(false),
    const SingleActivator(LogicalKeyboardKey.end):()=>_end(true),
    const SingleActivator(LogicalKeyboardKey.escape):_escape,
    const SingleActivator(LogicalKeyboardKey.f11):_focus,
    const SingleActivator(LogicalKeyboardKey.keyK,control:true):_commands,
    const SingleActivator(LogicalKeyboardKey.keyJ,control:true):()=>_research(context,c),
    const SingleActivator(LogicalKeyboardKey.slash,control:true):()=>queryFocus.requestFocus(),
    const SingleActivator(LogicalKeyboardKey.keyL,control:true):_layoutMenu,
    const SingleActivator(LogicalKeyboardKey.f8):()=>_mistake(1),
    const SingleActivator(LogicalKeyboardKey.f8,shift:true):()=>_mistake(-1),
    const SingleActivator(LogicalKeyboardKey.tab,control:true):()=>_select(docs[(docs.indexOf(doc)+1)%docs.length]),
    const SingleActivator(LogicalKeyboardKey.keyN,control:true):_new,
    const SingleActivator(LogicalKeyboardKey.digit3,control:true):()=>StrategyDesk.open(context,c),
    const SingleActivator(LogicalKeyboardKey.digit1,control:true):()=>PositionScreen.open(context,c),
    const SingleActivator(LogicalKeyboardKey.digit2,control:true):_boards,
    const SingleActivator(LogicalKeyboardKey.keyO,control:true):_openFile,
    const SingleActivator(LogicalKeyboardKey.keyS,control:true):()=>PositionInputSheet.saveFile(context),
    const SingleActivator(LogicalKeyboardKey.keyF,control:true):()=>_present(DeskTool.search,const SearchScreen(edit:true)),
    const SingleActivator(LogicalKeyboardKey.keyP,control:true):()=>_show(DeskTool.plans),
    const SingleActivator(LogicalKeyboardKey.keyD,control:true):()=>_show(DeskTool.book),
    const SingleActivator(LogicalKeyboardKey.keyT,control:true):()=>_show(DeskTool.coach),
    const SingleActivator(LogicalKeyboardKey.keyB,control:true):c.flip,
  };

  Widget _action(String id,IconData icon,String hint,VoidCallback? run,
      {String? label,bool selected=false,double size=34}) {
    final color=selected?Colors.white:run==null?AppTheme.faint:AppTheme.ink;
    return Tooltip(message:hint,waitDuration:const Duration(milliseconds:400),child:Material(
      color:selected?AppTheme.blue:Colors.transparent,borderRadius:BorderRadius.circular(9),
      child:InkWell(key:Key(id),onTap:run,borderRadius:BorderRadius.circular(9),
        child:Container(height:size,padding:EdgeInsets.symmetric(horizontal:label==null?7:10),
          child:Row(mainAxisSize:MainAxisSize.min,children:[
            Icon(icon,color:color,size:18),
            if(label!=null) ...[
              const SizedBox(width:6),
              Text(label,style:AppTheme.body(13,weight:FontWeight.w800,color:color)),
            ],
          ]))),
    ));
  }

  Future<void> _submit(BuildContext host,String raw) async {
    final q=raw.trim();
    if(q.isEmpty) return;
    boardFocus.requestFocus();
    final lower=q.toLowerCase().replaceAll('ё','е');
    if(RegExp(r'^(журнал|история|исследования)').hasMatch(lower)) {
      await _research(host,c);
      return;
    }
    if(RegExp(r'^(две доски|сравни позиции|диалог)').hasMatch(lower)) {
      c.remember(q);
      _boards();
      return;
    }
    if(RegExp(r'^(база партий|каталог партий)$').hasMatch(lower)) {
      _show(DeskTool.book);
      return;
    }
    if(RegExp(r'^стратегии[?!.]*$').hasMatch(lower)){
      StrategyDesk.open(host,c);
      return;
    }
    if(RegExp(r'^(тренер|тренировка|мои партии|мои ошибки|мой стиль|мой профиль)$').hasMatch(lower)){
      c.remember(q);
      _show(DeskTool.coach);
      return;
    }
    final topic=PositionLens.topic(q);
    if(topic!=null) {
      c.remember(q);
      await PositionScreen.open(host,c,tab:LensTab.values.byName(topic));
      return;
    }
    if(RegExp(r'^(?:кто (?:контролирует|атакует|защищает)|слабость поля|поле) ').hasMatch(lower)){
      final sq=RegExp('[a-h][1-8]').firstMatch(lower);
      if(sq!=null){
        c.remember(q);
        await inspectChess(host,c,c.fen,sq[0]!);
        return;
      }
    }
    final target=c.fen;
    final match=RegExp(r'(?:почему нельзя|можно ли|стоит ли|что если|проверь).*?(кон[ьяею]|ладь[яюе]|ферз[ьяе]|слон[ау]?|пешк[ауи]|корол[ьяю]) +(?:на +)?([a-hасе][1-8])').firstMatch(lower);
    if(match!=null){
      final square=match[2]!.replaceAll('е','e').replaceAll('с','c').replaceAll('а','a');
      final role=const {'кон':'knight','лад':'rook','фер':'queen','сло':'bishop','пеш':'pawn','кор':'king'}[match[1]!.substring(0,3)];
      final choices=MoveFactsAnalyzer.all(Chess.fromSetup(Setup.parseFen(target)))
          .where((m)=>m.role.name==role && m.to.name==square).toList();
      if(choices.isEmpty) {
        final reason='Такой ход на $square сейчас невозможен. Проверьте очередь хода, препятствия и шах.';
        c.remember(q,answer:reason);
        ScaffoldMessenger.of(host).showSnackBar(SnackBar(content:Text(reason)));
        await inspectChess(host,c,target,square);
        return;
      }
      final choice=choices.length==1?choices.first:await showDialog<MoveFacts>(context:host,builder:(ctx)=>SimpleDialog(
        title:const Text('Какой ход проверить?'),children:[
          for(final m in choices) ListTile(title:Text('${m.from.name} → ${m.to.name} · ${m.san}'),onTap:()=>Navigator.pop(ctx,m))
        ]));
      if(choice==null || !mounted || c.fen!=target) return;
      _present(DeskTool.search,const SearchScreen(submit:true));
      c.search(q,scope:SearchScope.engine,forcedMove:choice.uci);
      return;
    }
    if(!c.searching) c.setScope(SearchScope.engine);
    final move=RuleRouter.whyNotMove(q,target)??WhyNotService.parseMove(target,q);
    if(move!=null) {
      _present(DeskTool.search,const SearchScreen(submit:true));
      c.search(q,scope:SearchScope.engine,forcedMove:move);
      return;
    }
    _present(DeskTool.search,SearchScreen(initial:q,submit:true));
  }

  Widget _queryBar(BuildContext host,double width)=>Container(
    height:48,color:Colors.white,padding:const EdgeInsets.fromLTRB(12,0,12,6),
    child:Row(children:[
      Expanded(child:TextField(key:const Key('unified-query'),controller:question,focusNode:queryFocus,
        textInputAction:TextInputAction.search,onSubmitted:(q)=>_submit(host,q),
        style:AppTheme.body(15),decoration:InputDecoration(isDense:true,filled:true,
          fillColor:AppTheme.background,contentPadding:const EdgeInsets.symmetric(vertical:10),
          hintText:'Спросите о позиции, ходе или плане…',prefixIcon:const Icon(Icons.search,size:20),
          suffixIcon:IconButton(key:const Key('unified-submit'),tooltip:'Проверить',icon:const Icon(Icons.arrow_forward),
            onPressed:()=>_submit(host,question.text))))),
      const SizedBox(width:8),
      for(final d in Detail.values)
        _action('detail-${d.name}',[Icons.short_text,Icons.school_outlined,Icons.analytics_outlined][d.index],
          d.label,()=>setState(()=>c.setDetail(d)),selected:d==c.journal.detail,label:width>=970?d.label:null),
      _divider(),
      _action('pin-here',Icons.push_pin_outlined,'Закрепить позицию',()async{
        _bookmark(c);
        await c.journal.save();
        if(host.mounted) ScaffoldMessenger.of(host).showSnackBar(SnackBar(content:Text(
          c.journal.failed?'Не удалось сохранить позицию':'Позиция закреплена в журнале')));
      }),
      _action('journal',Icons.history,'История исследований · Ctrl+J',()=>_research(host,c),label:width>=1100?'Журнал':null),
    ]));

  Widget _toolbar(BuildContext host,double width) {
    final labelsOn=width>=1050;
    final large=width>=1300;
    final moves=host.select<AnalysisController,bool>((a)=>a.hasMoves);
    return Container(height:54,color:Colors.white,padding:const EdgeInsets.symmetric(horizontal:12),
      child:Row(children:[
        Expanded(child:Align(alignment:Alignment.centerLeft,child:FittedBox(fit:BoxFit.scaleDown,
          child:Row(mainAxisSize:MainAxisSize.min,children:[
        Container(width:32,height:32,alignment:Alignment.center,
          decoration:BoxDecoration(color:AppTheme.blue,borderRadius:BorderRadius.circular(10)),
          child:const Icon(Icons.explore_outlined,color:Colors.white,size:24)),
        if(width>=910) ...[const SizedBox(width:8),Text('ChessLens',style:AppTheme.big(17)),
          const SizedBox(width:8),Text('3.2 Preview 1',style:AppTheme.body(11,color:AppTheme.blue,weight:FontWeight.w800))],
        _divider(),
        _action('desktop-open',Icons.folder_open,'Открыть файл · Ctrl+O',importing?null:_openFile,
          label:large?'Открыть':null),
        _action('desktop-save',Icons.save_outlined,'Сохранить · Ctrl+S',()=>PositionInputSheet.saveFile(host),
          label:width>=1100 ? (moves?'Сохранить PGN':'Сохранить FEN'):null),
        _action('desktop-paste',Icons.content_paste,'Вставить FEN или PGN',()=>PositionInputSheet.show(host)),
        _divider(),
        for(final tool in [DeskTool.book,DeskTool.search,DeskTool.plans,DeskTool.study,DeskTool.coach])
          _action('desk-${tool.name}',icons[tool]!,labels[tool]!,
            ()=>_show(active==tool && !focusOnly ? null : tool),
            label:labelsOn || tool==DeskTool.plans || tool==DeskTool.search ? labels[tool]:null,
            selected:active==tool && !focusOnly,size:36),
        _action('open-strategies',Icons.account_tree_outlined,'Стратегии и сравнение · Ctrl+3',
          ()=>StrategyDesk.open(host,c),label:width>=1100?'Стратегии':null),
        _action('open-position',Icons.center_focus_strong_outlined,'Разобрать позицию · Ctrl+1',
          ()=>PositionScreen.open(host,c),label:'Позиция'),
        _action('open-two-boards',Icons.compare_outlined,'Две доски и диалог · Ctrl+2',
          ()=>LineStudyScreen.open(host,c),label:width>=980?'Две доски':null),
        ])))),
        _action('commands',Icons.manage_search,'Найти команду · Ctrl+K',_commands),
        _action('open-tools',Icons.grid_view_outlined,'Все инструменты',()=>_MenuSheet.show(host)),
        _action('desktop-keys',Icons.keyboard_outlined,'Горячие клавиши',_help),
        _action('desktop-settings',Icons.settings_outlined,'Настройки',
          ()=>Navigator.of(host).push(MaterialPageRoute<void>(builder:(_)=>const SettingsScreen()))),
      ]));
  }

  Widget _divider()=>const SizedBox(height:24,child:VerticalDivider(width:20,color:AppTheme.line));

  Widget _documents()=>Container(height:40,padding:const EdgeInsets.fromLTRB(12,4,10,0),
    child:Row(children:[
      ConstrainedBox(constraints:BoxConstraints(maxWidth:MediaQuery.sizeOf(context).width*.65),child:ListView.builder(
        key:const Key('document-tabs'),controller:tabs,scrollDirection:Axis.horizontal,
        shrinkWrap:true,itemCount:docs.length,itemExtent:188,
        itemBuilder:(_,i) {
          final d=docs[i], chosen=d==doc;
          return Padding(padding:const EdgeInsets.only(right:4),
            child:Material(color:chosen?AppTheme.surface:AppTheme.grey,borderRadius:BorderRadius.circular(9),
              child:InkWell(key:Key('game-tab-$i'),onTap:()=>_select(d),borderRadius:BorderRadius.circular(9),
                child:Row(children:[
                  const SizedBox(width:10),Icon(Icons.article_outlined,size:16,color:chosen?AppTheme.blue:AppTheme.muted),
                  const SizedBox(width:7),
                  Expanded(child:Tooltip(message:d.name,child:Text(d.name,overflow:TextOverflow.ellipsis,
                    style:AppTheme.body(13,weight:FontWeight.w800,color:chosen?AppTheme.blue:AppTheme.muted)))),
                  _action('close-game-$i',Icons.close,'Закрыть партию',()=>_closeTab(d),size:30),
                ]))));
        })),
      _action('new-game',Icons.add,'Новая партия · Ctrl+N',_new),
      const SizedBox(width:8),
      if(MediaQuery.sizeOf(context).width>=1000)
        Expanded(child:Text(c.gameLabel ?? '',style:AppTheme.body(12,color:AppTheme.muted),
          overflow:TextOverflow.ellipsis,textAlign:TextAlign.end)),
      if(MediaQuery.sizeOf(context).width<1000) const Spacer(),
      _action('prev-error',Icons.skip_previous,'Предыдущая ошибка · Shift+F8',()=>_mistake(-1)),
      _action('next-error',Icons.skip_next,'Следующая ошибка · F8',()=>_mistake(1)),
      _action('desktop-layout',Icons.dashboard_outlined,'Рабочее место · Ctrl+L',_layoutMenu),
    ]));

  Widget _grip(String id,bool vertical,ValueChanged<double> move) => MouseRegion(
    cursor:vertical?SystemMouseCursors.resizeColumn:SystemMouseCursors.resizeRow,
    child:GestureDetector(
      key:Key(id),behavior:HitTestBehavior.opaque,
      onHorizontalDragUpdate:vertical?(e)=>move(e.delta.dx):null,
      onHorizontalDragEnd:vertical?(_)=>_saveLayout():null,
      onVerticalDragUpdate:vertical?null:(e)=>move(e.delta.dy),
      onVerticalDragEnd:vertical?null:(_)=>_saveLayout(),
      child:SizedBox(width:vertical?12:null,height:vertical?null:12,
        child:Center(child:Container(
          width:vertical?3:34,height:vertical?34:3,
          decoration:BoxDecoration(color:const Color(0xFFC9CEDC),borderRadius:BorderRadius.circular(4)),
        ))),
    ),
  );

  Widget _board() => Consumer<AnalysisController>(builder:(context,a,_) {
    final pv=a.previewLine;
    final back=pv==null?a.canBack:a.previewPly>0;
    final forward=pv==null?a.canForward:a.previewPly<pv.san.length;
    final opening=a.opening;
    final turn=a.boardFen.split(' ')[1]=='w';
    final last=a.current;
    final title=pv!=null?'Просмотр варианта':opening?.title ?? (last.isRoot?'Исходная позиция':'Разбор партии');
    final caption=pv!=null?'${a.previewPly} / ${pv.san.length}' :
        last.isRoot?'Начало':'${SanFormatter.moveLabel(a.rootFen,last.ply-1)} ${last.san}';
    return Material(color:Colors.white,borderRadius:BorderRadius.circular(16),clipBehavior:Clip.antiAlias,
      child:LayoutBuilder(builder:(_,box) {
        final short=box.maxHeight<500;
        final room=box.maxHeight-(short?86:104)-(pv==null?0:80);
        final length=math.max(100.0,math.min(box.maxWidth-54,room));
        return Column(children:[
          SizedBox(height:short?38:46,child:Padding(padding:const EdgeInsets.symmetric(horizontal:12),
            child:Row(children:[
              if(pv==null && opening!=null) ...[
                Text(opening.eco,style:AppTheme.big(13,color:AppTheme.blue)),const SizedBox(width:6),
              ],
              Expanded(child:Text(title,maxLines:1,overflow:TextOverflow.ellipsis,style:AppTheme.big(14))),
              if(pv!=null)
                _action('desk-return',Icons.close,'Вернуться в партию · Esc',a.closePreview)
              else _action('flip-board',Icons.swap_vert,'Перевернуть · Ctrl+B',a.flip),
              _action('board-focus',focusOnly?Icons.fullscreen_exit:Icons.fullscreen,focusOnly?'Выйти из фокуса · F11':'Доска без подсказок · F11',_focus),
            ]))),
          Expanded(child:Center(child:Listener(
            onPointerDown:(_)=>boardFocus.requestFocus(),
            onPointerSignal:(e) {
              if(e is PointerScrollEvent && e.scrollDelta.dy!=0) _step(e.scrollDelta.dy.sign.toInt());
            },
            child:Padding(padding:const EdgeInsets.only(left:12),child:_BoardWithEval(size:length,hideHints:focusOnly)),
          ))),
          if(pv!=null && !focusOnly) const PreviewStrip(),
          SizedBox(height:short?44:54,child:Padding(padding:const EdgeInsets.symmetric(horizontal:7),
            child:Row(children:[
              _action('nav-start',Icons.first_page,'К началу · Home',back ? ()=>_end(false):null),
              _action('nav-back',Icons.chevron_left,'Назад · ←',back ? ()=>_step(-1):null),
              Expanded(child:Center(child:FittedBox(fit:BoxFit.scaleDown,child:Row(children:[
                Container(width:13,height:13,decoration:BoxDecoration(shape:BoxShape.circle,
                  border:Border.all(width:1.5,color:AppTheme.ink),color:turn?Colors.white:AppTheme.ink)),
                const SizedBox(width:7),
                Text(a.gameOver?.text ?? (turn?'Ход белых':'Ход чёрных'),style:AppTheme.body(13,weight:FontWeight.w800)),
                const SizedBox(width:10),
                Text(caption,style:AppTheme.body(13,color:AppTheme.blue,weight:FontWeight.w800)),
              ])))),
              _action('nav-forward',Icons.chevron_right,'Вперёд · →',forward ? ()=>_step(1):null),
              _action('nav-end',Icons.last_page,'В конец · End',forward ? ()=>_end(true):null),
            ]))),
        ]);
      }));
  });

  Widget _notation()=>Consumer<AnalysisController>(builder:(context,a,_) {
    final node=a.current;
    final count=a.tree.mainline().length;
    final review=a.review;
    final accuracy=review?.accuracy;
    final status=review!=null && review.complete && accuracy!=null && accuracy.$1!=null && accuracy.$2!=null
        ? 'Точность ${accuracy.$1!.round()} / ${accuracy.$2!.round()} %'
        : '${(count+1)~/2} ход.';
    return Material(key:const Key('game-panel'),color:Colors.white,borderRadius:BorderRadius.circular(16),
      clipBehavior:Clip.antiAlias,child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
        SizedBox(height:40,child:Padding(padding:const EdgeInsets.symmetric(horizontal:12),
          child:Row(children:[
            const Icon(Icons.format_list_numbered,size:18,color:AppTheme.blue),const SizedBox(width:7),
            Text('Партия',style:AppTheme.big(14)),const Spacer(),
            Flexible(flex:5,child:Text(status,maxLines:1,overflow:TextOverflow.ellipsis,
              style:AppTheme.body(12,color:AppTheme.muted,weight:FontWeight.w700))),
            if(a.undoLabel!=null) _action('undo-game',Icons.undo,'Отменить действие',a.undo),
          ]))),
        if(a.engineOn || (review?.done ?? 0)>0) const EvalGraph(height:38),
        Expanded(child:a.hasMoves
            ? const SingleChildScrollView(key:Key('notation'),child:MoveTreeView())
            : Center(child:Padding(padding:const EdgeInsets.symmetric(horizontal:18),
              child:Text('Сделайте ход или откройте партию',textAlign:TextAlign.center,
                style:AppTheme.body(14,color:AppTheme.muted))))),
        const Divider(height:1),
        Padding(padding:const EdgeInsets.fromLTRB(7,3,7,3),child:Row(children:[
          for(final nag in Nag.all)
            Expanded(child:Tooltip(message:const {1:'Хороший ход',2:'Ошибка',3:'Отличный ход',4:'Зевок',5:'Интересный ход',6:'Сомнительный ход'}[nag]!,
              child:InkWell(key:Key('desk-nag-$nag'),onTap:node.isRoot?null:()=>a.setNag(node,node.assessment==nag?null:nag),
                child:Container(height:32,alignment:Alignment.center,decoration:BoxDecoration(
                  color:node.assessment==nag?AppTheme.grey:null,borderRadius:BorderRadius.circular(7)),
                  child:Text(Nag.symbol(nag),style:AppTheme.body(16,color:node.isRoot?AppTheme.faint:AppTheme.nagColor(nag),
                    weight:FontWeight.w800)))))),
          _divider(),
          _action('desk-comment',Icons.edit_note,'Комментарий и варианты',
            node.isRoot?null:()=>NodeActionsSheet.show(context,node)),
          _action('desk-promote',Icons.vertical_align_top,'Сделать главным',
            node.isMainline?null:()=>a.promote(node)),
        ])),
      ]));
  });

  Widget _analysis() => LayoutBuilder(builder:(_,box) {
    final h=box.maxHeight;
    if(pane=='moves' || (pane=='both' && _bottom)) return _notation();
    if(pane=='engine') return const EngineLines(docked:true);
    if(h<280) return _notation();
    final engine=(h*engineRatio).clamp(114.0,h-166.0);
    return Column(children:[
      Expanded(child:_notation()),
      _grip('resize-engine',false,(d)=>setState(()=>engineRatio=((engine-d)/h).clamp(.22,.68))),
      SizedBox(height:engine,child:Column(children:[
        if(engine>=146) ...[const ChancesRow(compact:true),const SizedBox(height:6)],
        const Expanded(child:EngineLines(docked:true)),
      ])),
    ]);
  });

  Widget _dock()=>LayoutBuilder(builder:(host,box) {
    final current=active ?? DeskTool.plans;
    if(active!=null) pages.putIfAbsent(current,()=>_page(current));
    return Material(color:Colors.white,clipBehavior:Clip.antiAlias,borderRadius:BorderRadius.circular(16),
      child:Column(children:[
        Padding(padding:const EdgeInsets.fromLTRB(13,4,6,4),child:Row(children:[
          Icon(icons[current],color:AppTheme.blue,size:19),const SizedBox(width:8),
          Expanded(child:Text(switch (current) {
            DeskTool.plans=>'Помощник · Планы',
            DeskTool.book=>'База партий',
            DeskTool.search=>'Помощник · Ответ',
            _=>labels[current]!,
          },maxLines:1,overflow:TextOverflow.ellipsis,style:AppTheme.big(15))),
          _action('desk-close',Icons.close,'Скрыть панель',()=>_show(null)),
        ])),
        const Divider(height:1),
        Expanded(child:MediaQuery(
          data:MediaQuery.of(host).copyWith(size:Size(box.maxWidth,box.maxHeight-43)),
          child:Theme(data:Theme.of(host).copyWith(
            visualDensity:VisualDensity.compact,
            scaffoldBackgroundColor:const Color(0xFFFAFBFE),
            inputDecorationTheme:Theme.of(host).inputDecorationTheme.copyWith(
              contentPadding:const EdgeInsets.symmetric(horizontal:14,vertical:14),
              enabledBorder:OutlineInputBorder(borderRadius:BorderRadius.circular(12),borderSide:const BorderSide(color:AppTheme.line)),
              focusedBorder:OutlineInputBorder(borderRadius:BorderRadius.circular(12),borderSide:const BorderSide(color:AppTheme.blue,width:1.5)),
            ),
          ),child:HeroMode(enabled:false,child:Stack(fit:StackFit.expand,children:[
            for(final e in pages.entries)
              Offstage(key:ValueKey(e.key),offstage:e.key!=active,
                child:TickerMode(enabled:e.key==active,child:ExcludeFocus(excluding:e.key!=active,
                  child:PrimaryScrollController.none(child:KeyedSubtree(key:keys[e.key],child:e.value))))),
          ]))),
        )),
      ]));
  });

  bool get _bottom=>pane=='both' && !focusOnly && MediaQuery.sizeOf(context).height>=750 && MediaQuery.sizeOf(context).width>=1084;
  Widget _layout(BuildContext host,BoxConstraints box) {
    final w=box.maxWidth;
    final triple=w>=1060;
    final dock=active!=null && !focusOnly;
    final analysis=!focusOnly && (!dock || triple);
    final toolsWidth=triple && dock?(w*toolRatio).clamp(340.0,w*.37):0.0;
    final maxBoard=w-(triple && dock ? toolsWidth+330 : dock?352:320);
    final board=(w*(dock && triple?boardRatio:boardRatio+.065)).clamp(300.0,maxBoard);
    // Keep all panes mounted while resizing and hiding so text, selected
    // lines, scroll positions and the user's draft survive layout changes.
    return Row(children:[
      SizedBox(width:focusOnly?w:board,child:_board()),
      if(!focusOnly)
        _grip('resize-board',true,(dx)=>setState((){
          boardRatio=((board+dx)/w-(dock && triple?0:.065)).clamp(.27,.65);
        })),
      Expanded(child:Stack(fit:StackFit.expand,children:[
        if(analysis) Positioned.fill(right:triple && dock?toolsWidth+12:0,child:_analysis()),
        if(triple && dock) Positioned(right:toolsWidth,width:12,top:0,bottom:0,
          child:_grip('resize-tools',true,(dx)=>setState(()=>toolRatio=((toolsWidth-dx)/w).clamp(.22,.37)))),
        Positioned.fill(key:const Key('fixed-panel'),left:triple && dock?w-board-12-toolsWidth:0,
          child:Offstage(offstage:!dock,child:OverflowBox(
            alignment:Alignment.topLeft,
            minWidth:dock?null:360,maxWidth:dock?null:360,
            child:_dock(),
          ))),
      ])),
    ]);
  }

  @override
  Widget build(BuildContext context) {
    final width=MediaQuery.sizeOf(context).width;
    return DesktopHost(compare:_compare,question:question,detail:c.journal.detail,present:_present,focusBoard:()=>boardFocus.requestFocus(),active:focusOnly?null:active,close:()=>_show(null),
      child:FocusScope(autofocus:true,onKeyEvent:_onKey,child:Focus(focusNode:boardFocus,autofocus:true,
        child:Scaffold(resizeToAvoidBottomInset:false,body:SafeArea(child:Builder(builder:(host)=>
          Column(children:[
            if(!focusOnly && width>=700) _toolbar(host,width),
            if(!focusOnly && width>=700) _queryBar(host,width),
            if(importing) const LinearProgressIndicator(minHeight:2),
            if(!focusOnly && width>=700) _documents(),
            Expanded(key:const Key('work-area'),child:Padding(padding:const EdgeInsets.fromLTRB(12,9,12,12),
              child:Stack(fit:StackFit.expand,children:[
                Offstage(offstage:comparison!=null || width<700,child:OverflowBox(
                  minWidth:width<700?740:null,maxWidth:width<700?740:null,
                  child:LayoutBuilder(builder:_layout))),
                if(comparison!=null) comparison!,
                if(comparison==null && width<700) _board(),
              ]))),
            if(_bottom && comparison==null) SizedBox(height:100,child:Padding(padding:const EdgeInsets.fromLTRB(12,0,12,8),
              child:const EngineLines(key:Key('bottom-engine'),docked:true,strip:true))),
          ])))))));
  }
}
