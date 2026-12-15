import 'dart:isolate';

import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/desktop_book.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

class DesktopBookPanel extends StatefulWidget {
  const DesktopBookPanel({super.key, required this.onImport, required this.open, this.imported, this.source});
  final VoidCallback onImport;
  final void Function(BookHit) open;
  final DesktopBook? imported;
  final String? source;

  @override
  State<DesktopBookPanel> createState() => _DesktopBookPanelState();
}

class _DesktopBookPanelState extends State<DesktopBookPanel> {
  DesktopBook? masters;
  late bool local = widget.imported != null;
  final filter = TextEditingController();
  late bool exact = widget.imported == null;
  String? next;
  String? error;
  String? lastPosition;
  int sort = 0;
  bool reverse = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      final result = await Isolate.run(DesktopBook.masters);
      if (mounted) setState(() => masters = result);
    } catch (_) {
      if (mounted) setState(() => error = 'Не удалось прочитать встроенную базу.');
    }
  }

  @override
  void didUpdateWidget(DesktopBookPanel old) {
    super.didUpdateWidget(old);
    if (widget.imported != old.imported) {
      local = true;
      exact = false;
      next = null;
      filter.clear();
    }
  }

  @override
  void dispose() {
    filter.dispose();
    super.dispose();
  }

  Widget _column(int i, String label, int flex) => Expanded(
    flex:flex,
    child:InkWell(onTap:() => setState(() {
      reverse = i == sort && !reverse;
      sort = i;
    }),child:Padding(padding:const EdgeInsets.symmetric(vertical:8),child:Text(
      '$label${sort == i ? (reverse ? " ↓" : " ↑") : ""}',
      style:AppTheme.body(12,weight:FontWeight.w800,color:sort==i?AppTheme.blue:AppTheme.muted),
    ))),
  );

  @override
  Widget build(BuildContext context) {
    final fen = context.select<AnalysisController,String>((c) => c.boardFen);
    final book = local ? widget.imported : masters;
    if (lastPosition != fen) {
      lastPosition = fen;
      next = null;
    }
    final hits = book?.find(filter.text,fen:exact?fen:null) ?? <BookHit>[];
    String? continuation(BookHit h) => h.ply < h.game.moves.length ? h.game.moves[h.ply].san : null;
    final freq = <String,int>{};
    for (final hit in hits) {
      if (continuation(hit) case final san?) freq[san] = (freq[san] ?? 0) + 1;
    }
    final common = freq.keys.toList()..sort((a,b) => freq[b]!.compareTo(freq[a]!));
    if (next != null) hits.removeWhere((hit) => continuation(hit) != next);
    hits.sort((a,b) {
      final x = a.game, y = b.game;
      final order = switch (sort) {
        1 => x.title.compareTo(y.title),
        2 => x.year.compareTo(y.year),
        3 => x.result.compareTo(y.result),
        _ => x.id.compareTo(y.id),
      };
      return reverse ? -order : order;
    });
    final source = local ? widget.source ?? 'PGN' : 'Чемпионаты мира';
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      Padding(padding:const EdgeInsets.fromLTRB(12,4,8,2),child:Row(children:[
        Expanded(child:Text(source,overflow:TextOverflow.ellipsis,style:AppTheme.body(15,weight:FontWeight.w800))),
        if(widget.imported != null)
          TextButton(onPressed:() => setState(() {local=!local; next=null; filter.clear();}),
            child:Text(local?'Мастера':'Мой PGN')),
        IconButton(onPressed:widget.onImport,tooltip:'Открыть файл с партиями',icon:const Icon(Icons.folder_open)),
      ])),
      Padding(padding:const EdgeInsets.symmetric(horizontal:12), child:TextField(
        key:const Key('book-filter'),controller:filter,
        style:AppTheme.body(14),
        decoration:InputDecoration(isDense:true,hintText:'Игрок, год, дебют или ходы',
          prefixIcon:const Icon(Icons.search,size:19),
          suffixIcon:filter.text.isEmpty ? null : IconButton(icon:const Icon(Icons.close),
            onPressed:() => setState(() {filter.clear(); next=null;}))),
        onChanged:(_) => setState(() => next=null),
      )),
      Row(children:[
        const SizedBox(width:4),
        Checkbox(key:const Key('book-exact'),value:exact,onChanged:(v) => setState(() {exact=v!;next=null;})),
        Expanded(child:InkWell(onTap:() => setState(() {exact=!exact;next=null;}),
          child:Text('Позиция на доске',style:AppTheme.body(13,weight:FontWeight.w700)))),
        Text('${hits.length} из ${book?.games.length ?? 0}',style:AppTheme.body(12,color:AppTheme.muted)),
        const SizedBox(width:12),
      ]),
      if(exact && common.isNotEmpty)
        SizedBox(height:36,child:ListView.separated(
          padding:const EdgeInsets.symmetric(horizontal:10),scrollDirection:Axis.horizontal,
          itemCount:common.length,separatorBuilder:(_,_) => const SizedBox(width:6),
          itemBuilder:(_,i) {
            final san = common[i];
            return Tooltip(message:'Оставить партии с ответом $san',child:ChoiceChip(
              key:Key('book-next-$san'),showCheckmark:false,selected:next==san,
              label:Text('$san  ·  ${freq[san]}'),labelStyle:AppTheme.body(13,
                color:next==san?Colors.white:AppTheme.ink,weight:FontWeight.w700),
              visualDensity:VisualDensity.compact,padding:EdgeInsets.zero,
              onSelected:(on) => setState(() => next=on?san:null),
            ));
          })),
      if ((book?.skipped ?? 0)>0) Text('Пропущено записей · ${book!.skipped}'),
      if(book==null) ...[
        if(error!=null) Text(error!) else const LinearProgressIndicator(),
      ] else if(hits.isEmpty) Padding(padding:const EdgeInsets.all(14),
        child:Text(exact ? 'Совпадений нет. Снимите отметку «Позиция на доске», чтобы увидеть другие партии.' :
        'Измените запрос или откройте другой файл.',style:AppTheme.body(14,color:AppTheme.muted)))
      else ...[
        Padding(padding:const EdgeInsets.symmetric(horizontal:12),child:Row(children:[
          _column(0,'№',14),_column(1,'Игроки',49),_column(2,'Год',18),_column(3,'Итог',19),
        ])),
        const Divider(height:1),
        Expanded(child:ListView.builder(
          key:ValueKey((book,exact?fen:'',filter.text,next,sort,reverse)),
          itemCount:hits.length,itemBuilder:(context,i) {
            final hit=hits[i], g=hit.game;
            return Material(color:i.isEven?Colors.white:AppTheme.background,child:InkWell(
              key:Key('book-row-${g.id}'),onTap:()=>widget.open(hit),
              child:Padding(padding:const EdgeInsets.symmetric(horizontal:12,vertical:9),
                child:Row(children:[
                  Expanded(flex:14,child:Text('${g.id+1}',style:AppTheme.body(12,color:AppTheme.muted))),
                  Expanded(flex:49,child:Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
                    Text(g.title,style:AppTheme.body(13,weight:FontWeight.w800),maxLines:2,overflow:TextOverflow.ellipsis),
                    if(exact && continuation(hit)!=null) Text('Далее  ${continuation(hit)}',style:AppTheme.body(12,color:AppTheme.blue))
                    else Text(g.details,style:AppTheme.body(11,color:AppTheme.muted),maxLines:1,overflow:TextOverflow.ellipsis),
                  ])),
                  Expanded(flex:18,child:Text(g.year,style:AppTheme.body(12),maxLines:1)),
                  Expanded(flex:19,child:Text(g.result,style:AppTheme.body(12,weight:FontWeight.w700))),
                ])),
            ));
          })),
      ],
    ]);
  }
}
