import 'dart:isolate';
import 'dart:math' as math;

import 'package:chessground/chessground.dart' hide Piece;
import 'package:dartchess/dartchess.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../core/masters/analogues.dart';
import '../../core/masters/championship_data.dart';
import '../../core/matching/query_intents.dart';
import '../../core/review/training.dart';
import '../../core/settings/kv_store.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'strategy_desk.dart';
import '../widgets/desktop_host.dart';
import '../widgets/board_view.dart';

class CoachScreen extends StatefulWidget {
  const CoachScreen({super.key, required this.controller, this.similar = false, this.query = ''});
  final AnalysisController controller;
  final bool similar;
  final String query;

  static Future<void> open(BuildContext context, {bool similar = false, String query = ''}) {
    final c = context.read<AnalysisController>();
    return DesktopHost.open(context, DeskTool.coach, CoachScreen(controller:c, similar:similar, query:query));
  }

  @override
  State<CoachScreen> createState() => _CoachState();
}

class _CoachState extends State<CoachScreen> {
  late final c = widget.controller;
  late final book = TrainingBook(c.session ?? PrefsKvStore());
  late final query = TextEditingController(text: widget.query);
  late bool white = !c.flipped;
  late bool similar = widget.similar;
  bool loaded = false, busy = false, searching = false, confirm = false;
  double progress = 0;
  String? note, theme, searchNote;
  List<Analogue>? examples;

  @override
  void initState() {
    super.initState();
    _load();
    if (similar) _find();
  }

  Future<void> _load() async {
    try {
      await book.read();
      await c.style.read();
      loaded = true;
    } catch (_) {
      note = 'Не удалось прочитать сохранённые задания. Откройте тренер заново.';
    }
    if (mounted) setState(() {});
  }

  Future<void> _find() async {
    if (searching) return;
    final target = c.fen;
    final filter = query.text.trim();
    setState(() {
      searching = true;
      examples = null;
      searchNote = null;
    });
    try {
      if (filter.isNotEmpty && QueryIntentParser.parse(filter).isEmpty) {
        searchNote = 'Тему не удалось распознать. Попробуйте «форпост» или оставьте поле пустым.';
      } else {
        examples = await Isolate.run(() => Analogues.find(target, query: filter));
        searchNote = filter.isEmpty ? null : 'Фильтр · ${QueryIntent.describe(QueryIntentParser.parse(filter))}';
      }
    } on FormatException catch (e) {
      searchNote = e.message;
    } catch (_) {
      searchNote = 'Не удалось сопоставить позиции. Попробуйте ещё раз.';
    } finally {
      if (mounted) setState(() => searching = false);
    }
  }

  Future<void> _collect() async {
    setState(() {
      busy = true;
      note = theme = null;
      progress = 0;
    });
    try {
      final result = await c.prepareLessons(white, (i, n) {
        if (mounted) setState(() => progress = i / n);
      });
      if (!mounted) return;
      if (result == null) {
        note = 'Разбор остановлен. Сохранённые задачи остались в тренере.';
      } else {
        final previous = book.deck.length;
        final review = c.review;
        if (review != null && review.complete && review.moves.any((m) => m.white == white)) {
          final game = CoachGame.review(c.tree, white, c.gameLabel, review, result);
          await book.add(result, game: game);
          c.style.observe(review, white);
          await c.style.save();
        } else {
          note = 'Не удалось получить полный разбор за выбранный цвет.';
          return;
        }
        note = result.isEmpty
            ? 'У выбранной стороны нет отмеченных ошибок с проверенным ответом.'
            : 'Позиций с ошибками — ${result.length}. В коллекцию добавлено ${book.deck.length - previous}.';
      }
    } catch (_) {
      note = 'Разбор или сохранение не завершены. Закончите текущий поиск и попробуйте ещё раз.';
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  void dispose() {
    if (busy) c.cancelPractice();
    query.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: DesktopHost.of(context)!=null ? null : AppBar(title: Text('Тренер', style: AppTheme.big(21))),
    body: SafeArea(child: ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 32),
      children: [
        Wrap(spacing: 8, children: [
          for (final entry in {false: 'Мои ошибки', true: 'Гроссмейстеры'}.entries)
            FilterChip(key: Key('coach-${entry.key}'), selected: similar == entry.key,
              showCheckmark: false, label: Text(entry.value), onSelected: (_) {
                setState(() => similar = entry.key);
                if (similar && examples == null) _find();
              }),
        ]),
        const SizedBox(height: 12),
        if (similar) ..._masters() else ..._training(),
      ],
    )),
  );

  List<Widget> _masters() => [
    Text('Похожие позиции', style: AppTheme.big(18)),
    const SizedBox(height: 6),
    Text('Офлайн · чемпионаты мира · ${championshipGames.length} игр. Сравниваем пешки, материал, фигуры и укрытие королей при той же очереди хода.',
        style: AppTheme.body(14.5, color: AppTheme.muted)),
    const SizedBox(height: 10),
    TextField(controller: query, enabled: !searching, onSubmitted: (_) => _find(),
        decoration: const InputDecoration(hintText: 'Фильтр по идее, например «вилка»')),
    const SizedBox(height: 6),
    OutlinedButton(onPressed: searching ? null : _find, child: const Text('Найти аналоги')),
    if (searching) const LinearProgressIndicator(),
    if (searchNote != null) Text(searchNote!, style: AppTheme.body(15)),
    if (examples?.isEmpty == true)
      Text('В этой подборке нет близких позиций с такими условиями.', style: AppTheme.body(16)),
    if (examples != null && examples!.isNotEmpty)
      Text('Ходы показаны на доске партии. Баллы отражают сходство, а не шансы на победу.',
          style: AppTheme.body(14, color: AppTheme.muted)),
    for (final item in examples ?? const <Analogue>[]) _panel([
      Text(item.game, style: AppTheme.body(16, weight: FontWeight.w800)),
      const SizedBox(height: 8),
      Row(children: [
        MiniBoard(fen: item.line.startFen, size: 110, flipped: c.flipped, arrow: item.line.uci.first),
        const SizedBox(width: 12),
        Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text('Сходство ${item.score}/100', style: AppTheme.body(15, weight: FontWeight.w800, color: AppTheme.blue)),
          Text(item.reasons.join(' · '), style: AppTheme.body(14)),
        ])),
      ]),
      const SizedBox(height: 10),
      Text(item.idea, style: AppTheme.body(15)),
      Text(item.line.formatted(maxPlies: 6), style: AppTheme.notation),
      TextButton(onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(
          builder: (_) => _Replay(item, c.fen, c.flipped))), child: const Text('Сравнить на доске')),
    ]),
  ];

  Future<void> _practice(List<Lesson> tasks) async {
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => _Practice(tasks, book)));
    if (mounted) setState(() {});
  }

  void _replay(CoachGame game) {
    try {
      final moves = game.replay().mainline();
      var ply = game.topics.keys.firstOrNull ?? 0;
      showDialog<void>(context:context, builder:(ctx) => StatefulBuilder(builder:(ctx, update) {
        final size = math.min(390.0, MediaQuery.sizeOf(ctx).width - 100);
        return AlertDialog(
          title: Text(game.title, maxLines:2, overflow:TextOverflow.ellipsis),
          insetPadding: const EdgeInsets.all(14),
          content: SizedBox(width:size,child:SingleChildScrollView(child:Column(children:[
            MiniBoard(size:size, fen:ply==0 ? game.root : moves[ply-1].fen, flipped:!game.white),
            Row(mainAxisAlignment: MainAxisAlignment.spaceBetween, children:[
              IconButton(onPressed:ply==0?null:()=>update(()=>ply--),icon:const Icon(Icons.chevron_left),tooltip:'Назад'),
              Text(ply==0?'Начало':'$ply / ${moves.length} · ${moves[ply-1].san}'),
              IconButton(onPressed:ply==moves.length?null:()=>update(()=>ply++),icon:const Icon(Icons.chevron_right),tooltip:'Вперёд'),
            ]),
            if(game.topics[ply] case final topic?) Text(topic,style:AppTheme.big(15)),
            Wrap(spacing:6, children:[
              for(final i in game.topics.keys)
                ActionChip(label:Text('${moves[i].parent!.fen.split(" ").last}${game.white?".":"..."} ${moves[i].san}'),
                  onPressed:()=>update(()=>ply=i)),
            ]),
          ]))),
          actions:[TextButton(onPressed:()=>Navigator.pop(ctx), child:const Text('Закрыть'))],
        );
      }));
    } catch (_) {
      setState(()=>note='Не удалось восстановить партию.');
    }
  }

  Widget _daily(List<Lesson> deck) {
    final today = book.today(DateTime.now());
    final repeats = book.recurring.entries.toList()..sort((a,b)=>b.value.compareTo(a.value));
    final attempts = deck.fold<int>(0,(n,l)=>n+l.attempts);
    final solved = deck.fold<int>(0,(n,l)=>n+l.solved);
    return Container(
      padding:const EdgeInsets.all(14), margin:const EdgeInsets.only(bottom:10),
      decoration:BoxDecoration(color:const Color(0xFFEDF0FF),borderRadius:BorderRadius.circular(16)),
      child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
        Text('На сегодня',style:AppTheme.big(18)),
        const SizedBox(height:6),
        if (attempts>0) ...[
          Text('С первой попытки · $solved из $attempts',style:AppTheme.body(14,weight:FontWeight.w700)),
          const SizedBox(height:5),
          LinearProgressIndicator(value:solved/attempts),
          const SizedBox(height:8),
        ],
        if(repeats.isNotEmpty)
          Text('${repeats.first.key} · в ${repeats.first.value} партиях из ${book.games.length}',style:AppTheme.body(15,weight:FontWeight.w800)),
        if(today.isNotEmpty) ...[
          Text(today.first.attempts>0 ? 'Сначала повторите позицию из своей партии.' : 'Найдите ход и проверьте сильнейший ответ соперника.',style:AppTheme.body(14)),
          const SizedBox(height:8),
          FilledButton.icon(key:const Key('coach-today'),onPressed:busy?null:()=>_practice(today),
            icon:const Icon(Icons.play_arrow),label:Text('Тренировка · ${today.length}')),
        ] else if(deck.isNotEmpty)
          Text('На сегодня всё. До повторения осталось дней · ${deck.map((l)=>l.due).reduce(math.min)-Lesson.day(DateTime.now())}.',style:AppTheme.body(14))
        else Text('В разобранных партиях нет задач с проверенным ответом.',style:AppTheme.body(14)),
        if(c.style.preference case final risk?) ...[
          const Divider(),
          Text('Ваш профиль · ${risk.label}', style:AppTheme.body(14,weight:FontWeight.w800)),
          TextButton(onPressed:busy?null:()=>StrategyDesk.open(context,c),child:const Text('Планы для текущей позиции')),
        ],
      ]));
  }

  List<Widget> _training() {
    final deck = book.deck;
    final repeats = book.counts.entries.where((e) => e.value >= 2).toList()
      ..sort((a, b) => b.value.compareTo(a.value));
    final queue = deck.where((l) => theme == null || theme == l.theme).toList();
    return [
      if (loaded && (deck.isNotEmpty || book.games.isNotEmpty)) _daily(deck),
      if (queue.isNotEmpty) ...[
        Text('Решено ${queue.where((x) => x.solved > 0).length} из ${queue.length}', style: AppTheme.body(16)),
        FilledButton.icon(key: const Key('practice-start'), icon: const Icon(Icons.play_arrow),
          onPressed: busy ? null : () => _practice(queue),
          label: Text(theme==null?'Все задачи':'Тренировать тему')),
        const SizedBox(height: 12),
      ],
      Text('Разбор своей партии', style: AppTheme.big(18)),
      const SizedBox(height: 6),
      Text(c.hasMoves ? 'Выберите свой цвет. Stockfish проверит основную линию и сохранит задания на этом устройстве.'
          : 'Загрузите PGN или сыграйте ходы на основной доске. Здесь появятся задачи из ваших ошибок.',
          style: AppTheme.body(15, color: AppTheme.muted)),
      if (c.hasMoves) ...[
        Wrap(spacing: 8, children: [
          for (final side in [true, false])
            FilterChip(label: Text(side ? 'Я за белых' : 'Я за чёрных'), selected: side == white,
              onSelected: busy ? null : (_) => setState(() => white = side)),
        ]),
        if (busy) ...[
          LinearProgressIndicator(value: progress),
          TextButton(onPressed: c.cancelPractice, child: Text('Остановить · ${(100 * progress).round()}%')),
        ] else
          FilledButton(key: const Key('practice-collect'), onPressed: loaded ? _collect : null,
              child: const Text('Разобрать и добавить задачи')),
      ],
      if (note != null) Text(note!, style: AppTheme.body(15)),
      if (book.games.isNotEmpty) ExpansionTile(
        key:const Key('coach-games'),
        title:Text('Мои партии · ${book.games.length}',style:AppTheme.body(16,weight:FontWeight.w800)),
        children:[
          for(final g in book.games)
            ListTile(title:Text(g.title,maxLines:2,overflow:TextOverflow.ellipsis),
              subtitle:Text(['${g.white?"Белые":"Чёрные"}',if(g.accuracy!=null)'Точность ${g.accuracy}%','Задач · ${g.topics.length}'].join(' · ')),
              trailing:const Icon(Icons.chevron_right),onTap:()=>_replay(g)),
        ]),
      if (loaded) ExpansionTile(
        key: const Key('coach-style'),
        title: Text('Мой стиль · ${c.style.count} решений', style: AppTheme.body(16, weight: FontWeight.w800)),
        children: [
          Text(c.style.summary, style: AppTheme.body(15)),
          SwitchListTile(title: const Text('Учитывать стиль при выборе плана'), value: c.style.enabled,
            onChanged: busy ? null : (v) async {
              setState(() => c.style.enabled = v);
              await c.style.save();
            }),
          if (c.style.count > 0) TextButton(onPressed: busy ? null : () async {
            final reset = await showDialog<bool>(context: context, builder: (ctx) => AlertDialog(
              title: const Text('Сбросить профиль стиля?'),
              actions: [
                TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Отмена')),
                TextButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Сбросить')),
              ]));
            if (reset == true) {
              await c.style.clear();
              if (mounted) setState(() {});
            }
          }, child: const Text('Сбросить профиль')),
        ],
      ),
      const SizedBox(height: 18),
      Text('Что повторяется', style: AppTheme.big(18)),
      if (repeats.isEmpty)
        Text('Тема появится после двух разных позиций. Повторная загрузка одной партии не увеличивает счётчик.',
            style: AppTheme.body(14.5, color: AppTheme.muted)),
      Wrap(spacing: 6, children: [
        for (final e in repeats)
          FilterChip(label: Text('${e.key} · ${e.value}', softWrap: true), selected: theme == e.key,
              onSelected: (_) => setState(() => theme = theme == e.key ? null : e.key)),
      ]),
      const SizedBox(height: 14),
      if (deck.isNotEmpty || book.games.isNotEmpty) ...[
        Text('Сначала идут нерешённые позиции и частые темы. Сохраняются последние 200 позиций за оба цвета.',
            style: AppTheme.body(14, color: AppTheme.muted)),
        if (confirm) ...[
          Text('Удалить историю партий, задачи и статистику тренировок? Профиль стиля сохранится.', style: AppTheme.body(16)),
          OutlinedButton(onPressed: () async {
            await book.clear();
            if (mounted) setState(() { confirm = false; theme = note = null; });
          }, child: const Text('Удалить все')),
        ],
        TextButton(onPressed: busy ? null : () => setState(() => confirm = !confirm),
          child: Text(confirm ? 'Отмена' : 'Очистить тренировки')),
      ],
    ];
  }
}

Widget _panel(List<Widget> children) => Container(
  margin: const EdgeInsets.only(top: 14), padding: const EdgeInsets.all(14),
  decoration: BoxDecoration(color: AppTheme.surface, borderRadius: BorderRadius.circular(20)),
  child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: children),
);

class _Replay extends StatefulWidget {
  const _Replay(this.example, this.original, this.flip);
  final Analogue example;
  final String original;
  final bool flip;
  @override
  State<_Replay> createState() => _ReplayState();
}

class _ReplayState extends State<_Replay> {
  int ply = 0;
  bool mine = false;
  @override
  Widget build(BuildContext context) {
    final item = widget.example, line = item.line;
    return Scaffold(
      appBar: AppBar(title: const Text('Сравнение')),
      body: ListView(padding: const EdgeInsets.all(16), children: [
        Text(item.game, style: AppTheme.body(17, weight: FontWeight.w800)),
        Wrap(spacing: 8, children: [
          for (final value in [false, true])
            FilterChip(label: Text(value ? 'Моя позиция' : 'Партия'), selected: mine == value,
                onSelected: (_) => setState(() => mine = value)),
        ]),
        Center(child: MiniBoard(size: math.min(420.0, MediaQuery.sizeOf(context).width - 32),
            fen: mine ? widget.original : (ply == 0 ? line.startFen : line.fens[ply - 1]),
            flipped: widget.flip, arrow: !mine && ply < line.uci.length ? line.uci[ply] : null)),
        Row(mainAxisAlignment: MainAxisAlignment.spaceEvenly, children: [
          IconButton(onPressed: mine || ply == 0 ? null : () => setState(() => ply--), icon: const Icon(Icons.chevron_left)),
          Text(mine ? 'Ваша позиция' : '$ply / ${line.uci.length}'),
          IconButton(onPressed: mine || ply == line.uci.length ? null : () => setState(() => ply++), icon: const Icon(Icons.chevron_right)),
        ]),
        Text(line.formatted(), style: AppTheme.notation),
        Text(item.idea, style: AppTheme.body(16)),
      ]),
    );
  }
}

class _Practice extends StatefulWidget {
  const _Practice(this.deck, this.book);
  final List<Lesson> deck;
  final TrainingBook book;
  @override
  State<_Practice> createState() => _PracticeState();
}

class _PracticeState extends State<_Practice> {
  int index = 0, solved = 0, ply = 0;
  bool attempted = false, hint = false, saved = true;
  String? feedback;
  ValidatedLine? solution;
  Lesson get lesson => widget.deck[index];
  late final ChessboardController board;
  @override
  void initState() {
    super.initState();
    board = ChessboardController(game: _game());
  }

  @override
  void dispose() {
    board.dispose();
    super.dispose();
  }

  GameData _game() {
    final pos = Chess.fromSetup(Setup.parseFen(lesson.fen));
    return GameData(fen: pos.fen, lastMove: null, playerSide: PlayerSide.both, sideToMove: pos.turn,
        validMoves: makeLegalMoves(pos), kingSquareInCheck: pos.isCheck ? pos.board.kingOf(pos.turn) : null);
  }

  Future<void> _answer(Move? move) async {
    if (solution != null || !saved) return;
    final card = lesson;
    final chosen = move is NormalMove ? card.accept(move) : null;
    final first = !attempted;
    if (first) {
      final success = chosen != null && !hint;
      card.grade(success, DateTime.now());
      if (success) solved++;
    }
    setState(() {
      attempted = true;
      saved = false;
      solution = move == null ? card.answers.first : chosen;
      if (solution == null) {
        final san = Chess.fromSetup(Setup.parseFen(card.fen)).makeSan(move!).$2;
        feedback = san == card.played ? 'Так вы сыграли в партии. Попробуйте другой ход.'
            : '$san не входит в проверенные решения. Попробуйте ещё или откройте разбор.';
      } else {
        feedback = chosen == null ? 'Разбор позиции' : first && !hint ? 'Верно с первой попытки' : 'Верно, закрепите ещё раз';
      }
    });
    if (solution == null) board.updatePosition(_game(), animate: false, resetPremove: true);
    try {
      await widget.book.save();
    } catch (_) {
      feedback = 'Прогресс не удалось записать.';
    } finally {
      if (mounted) setState(() => saved = true);
    }
  }

  @override
  Widget build(BuildContext context) {
    final line = solution;
    final size = math.min(420.0, MediaQuery.sizeOf(context).width - 32);
    return Scaffold(
      appBar: AppBar(title: Text('Задача ${index + 1} из ${widget.deck.length}')),
      body: ListView(key: ValueKey(index), padding: const EdgeInsets.all(16), children: [
        Text(lesson.white ? 'Ход белых' : 'Ход чёрных', style: AppTheme.big(18)),
        const SizedBox(height: 8),
        Center(child: line == null
          ? Chessboard(size: size, controller: board, settings: BoardView.settings,
              orientation: lesson.white ? Side.white : Side.black,
              onMove: (move, {viaDragAndDrop}) => _answer(move))
          : MiniBoard(size: size, fen: ply == 0 ? lesson.fen : line.fens[ply - 1], flipped: !lesson.white,
              arrow: ply < line.uci.length ? line.uci[ply] : null)),
        const SizedBox(height: 8),
        if (feedback != null) Text(feedback!, style: AppTheme.body(16, color: AppTheme.blue, weight: FontWeight.w800)),
        if (line == null) ...[
          Text('Выберите ход на доске. Зачёт с первой попытки без подсказки.', style: AppTheme.body(15)),
          if (hint) Text(lesson.theme, style: AppTheme.body(16, weight: FontWeight.w700)),
          TextButton(onPressed: () => setState(() => hint = true), child: const Text('Подсказать тему')),
          OutlinedButton(key: const Key('practice-answer'), onPressed: saved ? () => _answer(null) : null,
              child: const Text('Показать решение')),
        ] else ...[
          Row(mainAxisAlignment: MainAxisAlignment.spaceEvenly, children: [
            IconButton(onPressed: ply == 0 ? null : () => setState(() => ply--), icon: const Icon(Icons.chevron_left)),
            Text('$ply / ${line.uci.length}'),
            IconButton(onPressed: ply == line.uci.length ? null : () => setState(() => ply++), icon: const Icon(Icons.chevron_right)),
          ]),
          Text(lesson.theme, style: AppTheme.body(17, weight: FontWeight.w800)),
          Text('В партии — ${lesson.played}. Оценка шансов снизилась на ${lesson.drop} п. п.', style: AppTheme.body(15)),
          if (lesson.reply.isNotEmpty) Text('Ответ движка · ${lesson.reply}', style: AppTheme.body(15)),
          Text(line.formatted(), style: AppTheme.notation),
          if (line != lesson.answers.first) Text('Основная линия · ${lesson.answers.first.formatted()}'),
          Text(lesson.reason, style: AppTheme.body(16)),
          Text(lesson.interval==0?'Повторите сегодня без подсказки.':'Дней до повторения · ${lesson.interval}', style:AppTheme.body(14,color:AppTheme.muted)),
          const SizedBox(height: 12),
          Text('Без подсказки с первой попытки — $solved из ${index + 1}'),
          FilledButton(onPressed: !saved ? null : () {
            if (index + 1 == widget.deck.length) {
              Navigator.of(context).pop();
              return;
            }
            setState(() {
              index++;
              ply = 0;
              solution = null;
              feedback = null;
              hint = attempted = false;
            });
            board.updatePosition(_game(), animate: false, resetPremove: true);
          }, child: Text(index + 1 == widget.deck.length ? 'Завершить' : 'Следующая задача')),
        ],
      ]),
    );
  }
}
