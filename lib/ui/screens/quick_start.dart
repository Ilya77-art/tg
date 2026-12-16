import 'dart:math' as math;

import 'package:chessground/chessground.dart' hide Piece;
import 'package:dartchess/dartchess.dart';
import 'package:file_selector/file_selector.dart' as picker;
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/game_tree.dart';
import '../../core/chess/line_validator.dart';
import '../../core/engine/engine_models.dart';
import '../../core/review/training.dart';
import '../../core/settings/kv_store.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/board_view.dart';

/// One position at a time. Neither trying moves nor importing a lesson changes
/// the document, cursor, or variations in the full workspace underneath.
class QuickStart extends StatefulWidget {
  const QuickStart({super.key});
  static const route = '/start';
  static const _key = 'start.simple';

  static Future<bool> preferred(KvStore? store) async {
    try {
      return await store?.getBool(_key) ?? true;
    } catch (_) {
      return true;
    }
  }

  static void open(BuildContext context) {
    context.read<AnalysisController>().session?.setBool(_key, true).catchError((Object _) {});
    Navigator.pushNamed(context, route);
  }

  @override
  State<QuickStart> createState() => _QuickStartState();
}

class _QuickStartState extends State<QuickStart> {
  late final c = context.read<AnalysisController>();
  late final book = TrainingBook(c.session ?? MemoryKvStore());
  GameTree? game;
  Lesson? lesson;
  bool loading = true, failed = false, busy = false, saving = false;
  bool demo = false, hinted = false, tried = false;
  double progress = 0;
  String? message;
  ChessboardController? board;
  ValidatedLine? solution;
  int ply = 0;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      await book.read();
      await c.style.read();
    } catch (_) {
      failed = true;
    }
    if (!mounted) return;
    setState(() {
      loading = false;
      final due = book.today(DateTime.now());
      if (!failed && due.isNotEmpty) {
        _show(due.first);
      } else if (c.hasMoves) {
        game = c.tree;
      } else {
        _example();
      }
    });
  }

  void _example() {
    final tree = GameTree.fromPgn('1. e4 e5 2. Bc4 Nc6 3. Qh5 Nf6 *', strict: true);
    final fen = tree.mainline().last.fen;
    final line = LineValidator.validate(startFen: fen, line: const EngineLine(
      multipv: 1, depth: 1, score: EngineScore.mate(1), pvUci: ['h5f7']));
    _show(Lesson(fen: fen, played: '', theme: 'Мат в один ход',
      reason: 'Слон с c4 защищает ферзя на f7. Король не может его взять, а отступать некуда.',
      reply: '', drop: 0, answers: [line]), example: true);
  }

  GameData _position() {
    final pos = Chess.fromSetup(Setup.parseFen(lesson!.fen));
    return GameData(fen: pos.fen, lastMove: null, playerSide: PlayerSide.both,
      sideToMove: pos.turn, validMoves: makeLegalMoves(pos),
      kingSquareInCheck: pos.isCheck ? pos.board.kingOf(pos.turn) : null);
  }

  void _show(Lesson card, {bool example = false}) {
    lesson = card;
    demo = example;
    hinted = tried = false;
    message = null;
    solution = null;
    ply = 0;
    if (board == null) {
      board = ChessboardController(game: _position());
    } else {
      board!.updatePosition(_position(), animate: false, resetPremove: true);
    }
  }

  Future<void> _answer(Move? move) async {
    if (saving || solution != null || lesson == null) return;
    final card = lesson!;
    final line = move == null ? card.answers.first : move is NormalMove ? card.accept(move) : null;
    final grade = !demo && !tried;
    setState(() {
      if (grade) {
        card.grade(move != null && line != null && !hinted, DateTime.now());
        saving = true;
      }
      tried = true;
      solution = line;
      if (line == null) {
        message = demo ? 'Мата пока нет. Попробуйте ещё.' : 'Есть проверенный вариант. Попробуйте ещё.';
        board!.updatePosition(_position(), animate: false, resetPremove: true);
      } else {
        ply = 1;
        message = move == null ? null : 'Верно!';
      }
    });
    if (grade) {
      try {
        await book.save();
      } catch (_) {
        message = 'Не удалось сохранить результат.';
      } finally {
        if (mounted) setState(() => saving = false);
      }
    }
  }

  Future<void> _review(bool white) async {
    if (busy || failed || game == null) return;
    setState(() {
      busy = true;
      progress = 0;
      message = null;
    });
    try {
      final result = await c.trainGame(game!, white, book, (i, n) {
        if (mounted) setState(() => progress = i / n);
      });
      if (!mounted) return;
      if (result == null) {
        message = 'Разбор остановлен.';
      } else if (result.isEmpty) {
        message = 'Явных ошибок с проверенным ответом не нашлось.';
      } else {
        final worst = result.reduce((a, b) => a.drop >= b.drop ? a : b);
        _show(worst);
      }
    } catch (_) {
      message = 'Не удалось завершить разбор. Попробуйте ещё раз.';
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> _import() async {
    final selected = await showDialog<GameTree>(
      context: context, builder: (_) => _GamePicker(c.hasMoves ? c.tree : null));
    if (!mounted || selected == null) return;
    setState(() {
      game = selected;
      lesson = null;
      solution = null;
      message = null;
    });
  }

  void _full() {
    c.session?.setBool(QuickStart._key, false).catchError((Object _) {});
    Navigator.pop(context);
  }

  @override
  void dispose() {
    if (busy) c.cancelPractice();
    board?.dispose();
    super.dispose();
  }

  Widget _board(double size) {
    final card = lesson;
    if (card == null) return MiniBoard(fen: game!.mainline().last.fen, size: size);
    final line = solution;
    if (line != null) {
      return MiniBoard(size: size, flipped: !card.white,
        fen: ply == 0 ? card.fen : line.fens[ply - 1],
        lastMove: ply == 0 ? null : line.uci[ply - 1],
        arrow: demo && ply == 1 ? 'c4f7' : ply == 0 ? line.uci.first : null);
    }
    return ClipRRect(borderRadius: BorderRadius.circular(12), child: Chessboard(
      key: const Key('quick-board'), controller: board!, size: size,
      settings: BoardView.settings, orientation: card.white ? Side.white : Side.black,
      onMove: (move, {viaDragAndDrop}) => _answer(move)));
  }

  Widget _panel(bool wide) {
    final card = lesson, line = solution;
    final waiting = card == null;
    final side = card?.white == true ? 'Белые' : 'Чёрные';
    final next = line == null || demo || card == null ? null :
        book.today(DateTime.now()).where((l) => l.id != card.id).firstOrNull;
    final title = card == null ? busy ? 'Ищу важный момент' : 'За кого вы играли?'
        : line != null ? demo ? 'Мат на f7' : card.theme
        : demo ? 'Мат в один ход' : 'Как бы вы сыграли?';
    final label = waiting ? 'Ваша партия' : demo ? 'Учебный пример' : 'Из вашей партии';
    return Container(
      padding: EdgeInsets.all(wide ? 26 : 18),
      decoration: BoxDecoration(color: Colors.white, borderRadius: BorderRadius.circular(22)),
      child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Text(waiting ? label : '$label  ·  $side', style: AppTheme.body(14,
            color: AppTheme.blue, weight: FontWeight.w800)),
        const SizedBox(height: 8),
        Text(title, style: AppTheme.big(wide ? 24 : 20)),
        const SizedBox(height: 12),
        if (message != null) Text(message!, style: AppTheme.body(16,
            color: line != null ? AppTheme.green : AppTheme.ink, weight: FontWeight.w700)),
        if (card == null) ...[
          if (busy) ...[
            LinearProgressIndicator(value: progress),
            TextButton(onPressed: c.cancelPractice, child: const Text('Остановить')),
          ] else if (!failed) ...[
            Text(game!.mainline().take(6).map((m) => m.san).join(' '),
              style: AppTheme.body(15, color: AppTheme.muted)),
            const SizedBox(height: 16),
            for (final white in [true, false])
              if (game!.mainline().any((m) => m.parent!.fen.split(' ')[1] == (white ? 'w' : 'b')))
                Padding(padding: const EdgeInsets.only(bottom: 6),
                  child: FilledButton(key: Key('quick-$white'), onPressed: () => _review(white),
                    child: Text(white ? 'Белыми' : 'Чёрными'))),
          ],
        ] else if (line == null) ...[
          Text(hinted ? demo ? 'Ферзь и слон атакуют f7. Чем взять пешку?' : card.theme
              : 'Выберите фигуру и нажмите на поле для хода.', style: AppTheme.body(16)),
          const SizedBox(height: 16),
          if (!hinted)
            FilledButton(key: const Key('quick-hint'), onPressed: () => setState(() => hinted = true),
              child: const Text('Подсказка')),
          TextButton(key: const Key('quick-reveal'), onPressed: saving ? null : () => _answer(null),
            child: const Text('Показать решение')),
        ] else ...[
          if (!demo)
            Text('В партии — ${card.played}. Сильнее — ${line.san.first}.',
              style: AppTheme.body(16, weight: FontWeight.w800)),
          Text(card.reason, style: AppTheme.body(16)),
          Row(mainAxisAlignment: MainAxisAlignment.center, children: [
            IconButton(tooltip: 'Назад', onPressed: ply == 0 ? null : () => setState(() => ply--),
              icon: const Icon(Icons.chevron_left)),
            Flexible(child: Text(ply == 0 ? 'До хода' : line.san[ply - 1], style: AppTheme.notation)),
            IconButton(tooltip: 'Вперёд', onPressed: ply >= line.uci.length ? null : () => setState(() => ply++),
              icon: const Icon(Icons.chevron_right)),
          ]),
          if (next != null)
            FilledButton(onPressed: saving ? null : () => setState(() => _show(next)),
              child: const Text('Следующая позиция')),
        ],
        if (failed) Text('Не удалось открыть историю. Перезапустите приложение.', style: AppTheme.body(15)),
        if (!busy && !failed) ...[
          if (line != null && next == null)
            FilledButton(key: const Key('quick-import'), onPressed: saving ? null : _import,
              child: Text(demo ? 'Разобрать свою партию' : 'Открыть другую партию'))
          else ...[
            const Divider(height: 22),
            TextButton.icon(key: const Key('quick-import'), onPressed: saving ? null : _import,
              icon: const Icon(Icons.folder_open_outlined, size: 19),
              label: Text(waiting || !demo ? 'Открыть другую партию' : 'Разобрать свою партию')),
          ],
        ],
      ]),
    );
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(automaticallyImplyLeading: false, titleSpacing: 16,
      title: FittedBox(child: Text('ChessLens', style: AppTheme.big(19))),
      actions: [
        TextButton(key: const Key('quick-full'), onPressed: saving ? null : _full,
          child: const Text('Все инструменты')),
        const SizedBox(width: 8),
      ]),
    body: SafeArea(child: loading ? const Center(child: CircularProgressIndicator()) :
      LayoutBuilder(builder: (context, box) {
        final wide = box.maxWidth >= 760;
        final size = wide ? math.max(240.0, math.min(620.0, math.min(box.maxHeight - 48, box.maxWidth - 428)))
            : math.max(160.0, math.min(box.maxWidth - 32, box.maxHeight - 340));
        return SingleChildScrollView(padding: const EdgeInsets.all(16), child: ConstrainedBox(
          constraints: BoxConstraints(minHeight: math.max(0.0, box.maxHeight - 32)),
          child: Center(child: wide
              ? Row(mainAxisSize: MainAxisSize.min, children: [
                  _board(size), const SizedBox(width: 32), SizedBox(width: 364, child: _panel(true))])
              : Column(mainAxisSize: MainAxisSize.min, children: [
                  _board(size), const SizedBox(height: 16),
                  ConstrainedBox(constraints: const BoxConstraints(maxWidth: 480), child: _panel(false))]),
          ),
        ));
      })),
  );
}

class _GamePicker extends StatefulWidget {
  const _GamePicker(this.current);
  final GameTree? current;
  @override
  State<_GamePicker> createState() => _GamePickerState();
}

class _GamePickerState extends State<_GamePicker> {
  final text = TextEditingController();
  String? error;

  @override
  void dispose() {
    text.dispose();
    super.dispose();
  }

  void _parse(String input) {
    try {
      final game = GameTree.fromPgn(input.trim(), strict: true);
      if (game.mainline().isEmpty) throw const FormatException();
      Navigator.pop(context, game);
    } catch (_) {
      setState(() => error = 'Вставьте ходы одной партии, например 1. e4 e5 2. Nf3');
    }
  }

  Future<void> _file() async {
    try {
      final file = await picker.openFile(acceptedTypeGroups: const [
        picker.XTypeGroup(label: 'Партия', extensions: ['pgn', 'txt'])]);
      if (file == null || !mounted) return;
      if (await file.length() > 2000000) throw const FormatException();
      final data = await file.readAsString();
      if (mounted) _parse(data);
    } catch (_) {
      if (mounted) setState(() => error = 'Откройте одну партию или вставьте её ходы.');
    }
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    title: const Text('Ваша партия'),
    content: SizedBox(width: 400, child: SingleChildScrollView(child: Column(
      mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        if (widget.current != null)
          TextButton(onPressed: () => Navigator.pop(context, widget.current),
              child: const Text('Взять открытую партию')),
        OutlinedButton.icon(onPressed: _file, icon: const Icon(Icons.folder_open),
            label: const Text('Выбрать файл PGN')),
        const SizedBox(height: 12),
        TextField(key: const Key('quick-pgn'), controller: text, minLines: 2, maxLines: 4,
          decoration: InputDecoration(hintText: 'Или вставьте ходы', errorText: error, errorMaxLines: 3)),
      ]))),
    actions: [
      TextButton(onPressed: () => Navigator.pop(context), child: const Text('Отмена')),
      FilledButton(key: const Key('quick-use'), onPressed: () => _parse(text.text), child: const Text('Далее')),
    ],
  );
}
