import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/board_view.dart';
import '../widgets/engine_lines.dart';
import '../widgets/engine_settings_sheet.dart';
import '../widgets/eval_bar.dart';
import '../widgets/move_tree_view.dart';
import '../widgets/position_header.dart';
import '../widgets/position_input_sheet.dart';
import '../widgets/preview_strip.dart';
import '../widgets/result_cards.dart';
import 'search_screen.dart';
import 'settings_screen.dart';

/// The board screen: what the position is about, the board with the
/// evaluation bar, the game, Stockfish's lines and «Найти идею».
class AnalysisScreen extends StatefulWidget {
  const AnalysisScreen({super.key});

  @override
  State<AnalysisScreen> createState() => _AnalysisScreenState();
}

class _AnalysisScreenState extends State<AnalysisScreen> {
  late final AnalysisController _c = context.read<AnalysisController>();
  late int _undoSeen = _c.undoSerial;

  @override
  void initState() {
    super.initState();
    _c.addListener(_onController);
  }

  /// Offers «Отменить» after a deleted branch or a loaded game.
  void _onController() {
    if (_c.previewLine == null && BoardHero.current.value != null) BoardHero.clear();
    if (_c.undoSerial == _undoSeen) return;
    _undoSeen = _c.undoSerial;
    final label = _c.undoLabel;
    if (label == null || !mounted) return;
    final messenger = ScaffoldMessenger.of(context);
    messenger.hideCurrentSnackBar();
    messenger.showSnackBar(
      SnackBar(
        key: const Key('undo-snack'),
        content: Text(label),
        duration: const Duration(seconds: 6),
        behavior: SnackBarBehavior.floating,
        action: SnackBarAction(key: const Key('undo-action'), label: 'Отменить', onPressed: _c.undo),
      ),
    );
  }

  @override
  void dispose() {
    _c.removeListener(_onController);
    super.dispose();
  }

  void _openSearch({bool listen = false}) => SearchScreen.open(context, listen: listen);

  @override
  Widget build(BuildContext context) {
    final c = context.read<AnalysisController>();
    final previewing = context.select<AnalysisController, bool>((c) => c.previewLine != null);
    return PopScope(
      canPop: !previewing,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop && c.previewLine != null) c.closePreview();
      },
      child: Scaffold(
        resizeToAvoidBottomInset: false,
        body: SafeArea(
          child: LayoutBuilder(
            builder: (context, box) {
              final wide = box.maxWidth > box.maxHeight * 1.1 && box.maxWidth >= 640;
              if (wide) {
                final size = math.min(box.maxHeight - 24, box.maxWidth * 0.55 - _BoardWithEval.chrome);
                return Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Padding(
                      padding: const EdgeInsets.only(top: 12),
                      child: _BoardWithEval(size: size),
                    ),
                    Expanded(
                      child: Column(
                        children: [
                          const SizedBox(height: 8),
                          PositionHeader(compact: box.maxHeight < 520, onMenu: () => _MenuSheet.show(context)),
                          const PreviewStrip(),
                          Expanded(child: _content(notation: box.maxHeight * 0.3)),
                          _BottomBar(onSearch: _openSearch),
                        ],
                      ),
                    ),
                  ],
                );
              }
              // The board as wide as the screen; the header shrinks on short
              // phones so that some of the game stays visible.
              final compact = box.maxHeight < 720;
              final headerHeight = compact ? 120.0 : 152.0;
              final size = math.min(
                box.maxWidth - _BoardWithEval.chrome,
                box.maxHeight - headerHeight - _BottomBar.height - 110,
              );
              return Column(
                children: [
                  const SizedBox(height: 6),
                  PositionHeader(compact: compact, onMenu: () => _MenuSheet.show(context)),
                  _BoardWithEval(size: size),
                  const PreviewStrip(),
                  Expanded(child: _content(notation: 80)),
                  _BottomBar(onSearch: _openSearch),
                ],
              );
            },
          ),
        ),
      ),
    );
  }

  /// The game (a window of [notation] high around the current move) and,
  /// scrolling under it, the engine lines and the pawn structure.
  Widget _content({required double notation}) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        MoveTreeView(maxHeight: notation),
        const Expanded(
          child: CustomScrollView(
            key: Key('content'),
            slivers: [
              SliverToBoxAdapter(child: EngineLines()),
              SliverToBoxAdapter(child: StructureCard()),
              SliverToBoxAdapter(child: SizedBox(height: 16)),
            ],
          ),
        ),
      ],
    );
  }
}

class _BoardWithEval extends StatelessWidget {
  const _BoardWithEval({required this.size});
  final double size;

  /// Horizontal space besides the board: gap (8) + bar (22) + margin (12).
  static const double chrome = 42;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final score = c.previewLine?.score ?? (c.engineOn ? c.evaluation : null);
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        ValueListenableBuilder(
          valueListenable: BoardHero.current,
          builder: (context, hero, child) => Hero(
            tag: hero?.tag ?? 'board-main',
            flightShuttleBuilder: (_, _, _, _, _) => hero == null
                ? const SizedBox.shrink()
                : BoardHero.shuttle(hero.fen, hero.lastMove, hero.arrow, c.flipped),
            child: child!,
          ),
          child: SizedBox(
            key: const Key('main-board'),
            width: size,
            height: size,
            child: BoardView(size: size),
          ),
        ),
        const SizedBox(width: 8),
        EvalBar(score: score, height: size, flipped: c.flipped),
        const SizedBox(width: 12),
      ],
    );
  }
}

/// ‹ › · Найти идею · 🎤
class _BottomBar extends StatelessWidget {
  const _BottomBar({required this.onSearch});
  final void Function({bool listen}) onSearch;

  static const double height = 88;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final line = c.previewLine;
    final preview = line != null;
    final canBack = preview ? c.previewPly > 0 : c.canBack;
    final canForward = preview ? c.previewPly < line.san.length : c.canForward;
    return SizedBox(
      height: height,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 10, 16, 14),
        child: Row(
          children: [
            _Square(
              key: const Key('nav-back'),
              icon: Icons.chevron_left,
              tooltip: 'Назад',
              onTap: canBack ? () => preview ? c.previewStep(-1) : c.back() : null,
              onLongPress: canBack ? () => preview ? c.previewGoTo(0) : c.toStart() : null,
            ),
            const SizedBox(width: 10),
            _Square(
              key: const Key('nav-forward'),
              icon: Icons.chevron_right,
              tooltip: 'Вперёд',
              onTap: canForward ? () => preview ? c.previewStep(1) : c.forward() : null,
              onLongPress: canForward ? () => preview ? c.previewGoTo(line.san.length) : c.toEnd() : null,
            ),
            const SizedBox(width: 10),
            Expanded(
              child: FilledButton.icon(
                key: const Key('open-search'),
                onPressed: () => onSearch(),
                icon: const Icon(Icons.search, size: 28),
                label: const FittedBox(fit: BoxFit.scaleDown, child: Text('Найти идею')),
                style: FilledButton.styleFrom(
                  minimumSize: const Size.fromHeight(64),
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  textStyle: AppTheme.big(18, color: Colors.white),
                ),
              ),
            ),
            const SizedBox(width: 10),
            _Square(
              key: const Key('open-voice'),
              icon: Icons.mic_none,
              tooltip: 'Спросить голосом',
              color: AppTheme.blue,
              onTap: () => onSearch(listen: true),
            ),
          ],
        ),
      ),
    );
  }
}

class _Square extends StatelessWidget {
  const _Square({
    super.key,
    required this.icon,
    required this.tooltip,
    required this.onTap,
    this.onLongPress,
    this.color,
  });
  final IconData icon;
  final String tooltip;
  final VoidCallback? onTap;
  final VoidCallback? onLongPress;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    final enabled = onTap != null;
    final c = !enabled ? AppTheme.faint : (color ?? AppTheme.ink);
    return Tooltip(
      message: tooltip,
      child: Material(
        color: AppTheme.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(AppTheme.radius),
          side: BorderSide(color: enabled ? c : AppTheme.line, width: 2.5),
        ),
        child: InkWell(
          customBorder: RoundedRectangleBorder(borderRadius: BorderRadius.circular(AppTheme.radius)),
          onTap: onTap,
          onLongPress: onLongPress,
          child: SizedBox(width: 60, height: 64, child: Icon(icon, size: 34, color: c)),
        ),
      ),
    );
  }
}

class _MenuSheet extends StatelessWidget {
  const _MenuSheet();

  static Future<void> show(BuildContext context) {
    final c = context.read<AnalysisController>();
    return showModalBottomSheet<void>(
      context: context,
      builder: (_) => ChangeNotifierProvider.value(value: c, child: const _MenuSheet()),
    );
  }

  @override
  Widget build(BuildContext context) {
    final c = context.read<AnalysisController>();
    final nav = Navigator.of(context);
    void then(void Function() action) {
      nav.pop();
      action();
    }

    final host = nav.context;
    return SafeArea(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          ListTile(
            key: const Key('load-position-menu'),
            leading: const Icon(Icons.edit_note),
            title: const Text('FEN / PGN'),
            onTap: () => then(() => PositionInputSheet.show(host)),
          ),
          ListTile(
            key: const Key('flip-menu'),
            leading: const Icon(Icons.swap_vert),
            title: const Text('Перевернуть доску'),
            onTap: () => then(c.flip),
          ),
          ListTile(
            leading: const Icon(Icons.tune),
            title: const Text('Stockfish'),
            onTap: () => then(() => EngineSettingsSheet.show(host)),
          ),
          ListTile(
            key: const Key('settings-menu'),
            leading: const Icon(Icons.settings_outlined),
            title: const Text('Настройки'),
            onTap: () => then(() => nav.push(MaterialPageRoute<void>(builder: (_) => const SettingsScreen()))),
          ),
        ],
      ),
    );
  }
}
