import 'dart:math' as math;
import 'dart:isolate';
import 'dart:convert';

import 'package:file_selector/file_selector.dart' as picker;
import 'package:flutter/gestures.dart' show PointerScrollEvent;

import 'package:flutter/foundation.dart' show defaultTargetPlatform, TargetPlatform;
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart' show EditableText;
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../state/analysis_controller.dart';
import '../../state/study_log.dart';
import '../../core/review/game_review.dart';
import '../../core/plans/position_lens.dart';
import '../../core/agent/rule_router.dart';
import '../../core/search/move_facts.dart';
import '../../core/search/why_not.dart';
import 'package:dartchess/dartchess.dart' show Chess,Setup;
import '../widgets/chess_text.dart';
import '../../core/chess/desktop_book.dart';
import '../../core/chess/game_tree.dart';
import '../../core/chess/line_validator.dart';
import '../widgets/desktop_host.dart';
import '../widgets/desktop_book_panel.dart';
import '../widgets/eval_graph.dart';
import '../widgets/node_actions_sheet.dart';
import '../theme.dart';
import 'line_study_screen.dart';
import 'position_screen.dart';
import 'strategy_desk.dart';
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
import 'coach_screen.dart';
import 'quick_start.dart';
import 'compass_screen.dart';
import 'strategy_screen.dart';
import 'settings_screen.dart';

part 'desktop_workspace.dart';
part 'research.dart';

/// The board screen: what the position is about, the board with the
/// evaluation bar, Stockfish's lines and the game in two separate panels,
/// labelled shortcuts and move navigation.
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

  void _openSearch() => SearchScreen.open(context);

  @override
  Widget build(BuildContext context) {
    final c = context.read<AnalysisController>();
    if (defaultTargetPlatform == TargetPlatform.windows) return _DesktopWorkspace(c);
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
                          Expanded(child: _content()),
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
              final headerHeight = compact ? 92.0 : 100.0;
              final size = math.min(
                box.maxWidth - _BoardWithEval.chrome,
                math.max(120.0, box.maxHeight - headerHeight - _BottomBar.height - _minContent),
              );
              return Column(
                children: [
                  const SizedBox(height: 4),
                  PositionHeader(compact: compact, onMenu: () => _MenuSheet.show(context)),
                  _BoardWithEval(size: size),
                  const PreviewStrip(),
                  Expanded(child: _content()),
                  _BottomBar(onSearch: _openSearch),
                ],
              );
            },
          ),
        ),
      ),
    );
  }

  /// Height left under the board for the two panels on a phone.
  static const double _minContent = 150;

  /// Two panels that do not mix: Stockfish on top (its lines are about the
  /// position on the board), the game with its variations under it, next
  /// to the arrows. Each scrolls on its own; the engine never takes more
  /// than about half of the place.
  Widget _content() {
    return LayoutBuilder(
      builder: (context, box) {
        final engineMax = math.max(96.0, math.min(box.maxHeight * 0.5, box.maxHeight - 72));
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 6),
            ConstrainedBox(
              constraints: BoxConstraints(maxHeight: engineMax),
              child: const EngineLines(),
            ),
            const SizedBox(height: 8),
            const Expanded(child: GamePanel()),
          ],
        );
      },
    );
  }
}

class _BoardWithEval extends StatelessWidget {
  const _BoardWithEval({required this.size, this.hideHints=false});
  final bool hideHints;
  final double size;

  /// Horizontal space besides the board: gap (8) + bar (22) + margin (12).
  static const double chrome = 42;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final score = c.shownEvaluation;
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
            child: BoardView(size: size,hideHints:hideHints),
          ),
        ),
        const SizedBox(width: 8),
        if (!hideHints) EvalBar(score: score, height: size, flipped: c.flipped),
        const SizedBox(width: 12),
      ],
    );
  }
}

/// Keep the same board area, including on short phones.
class _BottomBar extends StatelessWidget {
  const _BottomBar({required this.onSearch});
  final VoidCallback onSearch;

  static const double height = 64;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final line = c.previewLine;
    final preview = line != null;
    final canBack = preview ? c.previewPly > 0 : c.canBack;
    final canForward = preview ? c.previewPly < line.san.length : c.canForward;
    Widget shortcut(String id, String label, IconData icon, VoidCallback action, {bool primary = false}) {
      final color = primary ? Colors.white : AppTheme.ink;
      return Expanded(
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 1),
          child: Material(
            color: primary ? AppTheme.blue : Colors.transparent,
            borderRadius: BorderRadius.circular(14),
            child: InkWell(
              key: Key(id),
              borderRadius: BorderRadius.circular(14),
              onTap: action,
              child: Column(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  Icon(icon, size: 23, color: color),
                  const SizedBox(height: 2),
                  Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 2),
                    child: FittedBox(
                      fit: BoxFit.scaleDown,
                      child: Text(label, style: AppTheme.body(13, color: color, weight: FontWeight.w800)),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      );
    }

    return Container(
      height: height,
      decoration: const BoxDecoration(
        color: AppTheme.surface,
        border: Border(top: BorderSide(color: AppTheme.line)),
      ),
      padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 5),
      child: Row(
        children: [
          shortcut('open-search', 'Поиск', Icons.search, onSearch),
          shortcut('open-compass', 'Планы', Icons.explore_outlined,
              () => CompassScreen.open(context, c), primary: true),
          shortcut('open-coach', 'Тренер', Icons.school_outlined, () => CoachScreen.open(context)),
          shortcut('open-tools', 'Ещё', Icons.grid_view_outlined, () => _MenuSheet.show(context)),
          const SizedBox(width: 4),
          _Square(
              key: const Key('nav-back'),
              icon: Icons.chevron_left,
              tooltip: 'Назад',
              onTap: canBack ? () => preview ? c.previewStep(-1) : c.back() : null,
              onLongPress: canBack ? () => preview ? c.previewGoTo(0) : c.toStart() : null,
            ),
          const SizedBox(width: 4),
          _Square(
              key: const Key('nav-forward'),
              icon: Icons.chevron_right,
              tooltip: 'Вперёд',
              onTap: canForward ? () => preview ? c.previewStep(1) : c.forward() : null,
              onLongPress: canForward ? () => preview ? c.previewGoTo(line.san.length) : c.toEnd() : null,
          ),
        ],
      ),
    );
  }
}

class _Square extends StatelessWidget {
  const _Square({super.key, required this.icon, required this.tooltip, required this.onTap, this.onLongPress});
  final IconData icon;
  final String tooltip;
  final VoidCallback? onTap;
  final VoidCallback? onLongPress;

  @override
  Widget build(BuildContext context) {
    final enabled = onTap != null;
    final c = enabled ? AppTheme.ink : AppTheme.faint;
    final shape = RoundedRectangleBorder(borderRadius: BorderRadius.circular(14));
    return Tooltip(
      message: tooltip,
      child: Material(
        color: AppTheme.surface,
        shape: shape.copyWith(side: BorderSide(color: enabled ? c : AppTheme.line, width: 1.5)),
        child: InkWell(
          customBorder: shape,
          onTap: onTap,
          onLongPress: onLongPress,
          child: SizedBox(width: 48, height: 48, child: Icon(icon, size: 28, color: c)),
        ),
      ),
    );
  }
}

/// The overflow button and the bottom shortcut lead to the same tools.
class _MenuSheet extends StatelessWidget {
  const _MenuSheet();

  static Future<void> show(BuildContext context) async {
    final c = context.read<AnalysisController>();
    final id = DesktopHost.read(context)!=null ? await showDialog<String>(context:context, builder:(_)=> const Dialog(child:SizedBox(width:600,child:_MenuSheet()))) : await showModalBottomSheet<String>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      backgroundColor: AppTheme.background,
      builder: (_) => const _MenuSheet(),
    );
    if (!context.mounted || id == null) return;
    if (id.startsWith('study-')) {
      final tab = StudyTab.values.byName(id.substring('study-'.length));
      return StrategyScreen.open(context, c, tab: tab);
    }
    switch (id) {
      case 'quick':
        QuickStart.open(context);
      case 'position':
        await PositionScreen.open(context,c);
      case 'catalogue':
        await SearchScreen.catalogue(context);
      case 'plans':
        c.comparePlans();
        await SearchScreen.open(context);
      case 'novelty':
        c.huntNovelty();
        await SearchScreen.open(context);
      case 'game':
        if (!c.searching) c.setScope(SearchScope.game);
        await SearchScreen.open(context, edit: !c.searching);
      case 'research':
        await _research(context,c);
      case 'load-position':
        PositionInputSheet.show(context);
      case 'flip':
        c.flip();
      case 'engine':
        EngineSettingsSheet.show(context);
      case 'settings':
        await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const SettingsScreen()));
    }
  }

  static const groups = {
    'Стратегия': [
      ('study-plan', Icons.map_outlined, 'План на 15 ходов'),
      ('study-replies', Icons.swap_horiz, 'Ответы соперника'),
      ('study-test', Icons.fact_check_outlined, 'Проверить план'),
      ('study-chat', Icons.compare_outlined, 'Две доски и диалог'),
    ],
    'Анализ': [
      ('plans', Icons.account_tree_outlined, 'Сравнить планы'),
      ('catalogue', Icons.menu_book_outlined, 'Каталог идей'),
      ('novelty', Icons.lightbulb_outline, 'Найти новинку'),
      ('game', Icons.search, 'Поиск в партии'),
    ],
    'Доска и настройки': [
      ('load-position', Icons.edit_note, 'Открыть FEN / PGN'),
      ('flip', Icons.swap_vert, 'Перевернуть доску'),
      ('engine', Icons.tune, 'Stockfish'),
      ('research', Icons.history, 'Исследования'),
      ('settings', Icons.settings_outlined, 'Настройки'),
    ],
  };

  @override
  Widget build(BuildContext context) {
    return SafeArea(
      top: false,
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(14, 8, 14, 18),
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Row(children: [
            IconButton(key: const Key('quick-menu'), tooltip: 'Простой режим',
                icon: const Icon(Icons.home_outlined), onPressed: () => Navigator.pop(context, 'quick')),
            Expanded(child: Text('Все инструменты', style: AppTheme.big(16),maxLines:2,overflow:TextOverflow.ellipsis)),
            TextButton(key:const Key('position-menu'),onPressed:()=>Navigator.pop(context,'position'),
                child:const Text('Позиция')),
            IconButton(tooltip: 'Закрыть', icon: const Icon(Icons.close), onPressed: () => Navigator.pop(context)),
          ]),
          for (final group in groups.entries) ...[
            Padding(
              padding: const EdgeInsets.only(top: 10, bottom: 6),
              child: Text(group.key, style: AppTheme.body(15, weight: FontWeight.w800, color: AppTheme.muted)),
            ),
            LayoutBuilder(builder: (_, box) {
              final columns = box.maxWidth >= 560 ? 4 : box.maxWidth < 270 ? 1 : 2;
              return Wrap(spacing: 8, runSpacing: 8, children: [
                for (final (id, icon, title) in group.value)
                  SizedBox(
                    width: (box.maxWidth - 8 * (columns - 1)) / columns,
                    child: Material(
                      color: AppTheme.surface,
                      borderRadius: BorderRadius.circular(14),
                      child: InkWell(
                        key: Key('$id-menu'),
                        onTap: () => Navigator.pop(context, id),
                        borderRadius: BorderRadius.circular(14),
                        child: ConstrainedBox(
                          constraints: const BoxConstraints(minHeight: 58),
                          child: Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                            child: Row(children: [
                              Icon(icon, size: 21, color: AppTheme.blue),
                              const SizedBox(width: 8),
                              Expanded(child: Text(title, style: AppTheme.body(14, weight: FontWeight.w700, height: 1.2))),
                            ]),
                          ),
                        ),
                      ),
                    ),
                  ),
              ]);
            }),
          ],
        ]),
      ),
    );
  }
}
