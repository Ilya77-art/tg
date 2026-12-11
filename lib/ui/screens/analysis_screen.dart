import 'dart:math' as math;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/matching/result_filters.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/board_flight.dart';
import '../widgets/board_view.dart';
import '../widgets/engine_lines.dart';
import '../widgets/engine_settings_sheet.dart';
import '../widgets/eval_bar.dart';
import '../widgets/info_panel.dart';
import '../widgets/move_tree_view.dart';
import '../widgets/position_input_sheet.dart';
import '../widgets/preview_strip.dart';
import '../widgets/results_view.dart';
import '../widgets/search_header.dart';
import 'settings_screen.dart';

/// The only screen: board, engine lines and the game; search slides in
/// from the top when the board or the content is pulled down.
class AnalysisScreen extends StatefulWidget {
  const AnalysisScreen({super.key});

  @override
  State<AnalysisScreen> createState() => _AnalysisScreenState();
}

class _AnalysisScreenState extends State<AnalysisScreen> with SingleTickerProviderStateMixin {
  late final AnimationController _search = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 220),
    reverseDuration: const Duration(milliseconds: 160),
  );
  late final CurvedAnimation _curve = CurvedAnimation(parent: _search, curve: Curves.easeOutCubic);
  final _query = TextEditingController();
  final _pull = ValueNotifier<double>(0);
  bool _pullTriggered = false;

  static const _pullDistance = 64.0;

  late final AnalysisController _c = context.read<AnalysisController>();
  late int _undoSeen = _c.undoSerial;

  @override
  void initState() {
    super.initState();
    _search.addStatusListener((_) => setState(() {}));
    _c.addListener(_onController);
  }

  /// Offers «Отменить» after a deleted branch or a loaded game.
  void _onController() {
    if (_c.undoSerial == _undoSeen) return;
    _undoSeen = _c.undoSerial;
    final label = _c.undoLabel;
    if (label == null || !mounted) return;
    final messenger = ScaffoldMessenger.of(context);
    messenger.hideCurrentSnackBar();
    messenger.showSnackBar(SnackBar(
      key: const Key('undo-snack'),
      content: Text(label, style: const TextStyle(fontSize: 16)),
      duration: const Duration(seconds: 6),
      behavior: SnackBarBehavior.floating,
      action: SnackBarAction(
        key: const Key('undo-action'),
        label: 'Отменить',
        onPressed: _c.undo,
      ),
    ));
  }

  @override
  void dispose() {
    _c.removeListener(_onController);
    _curve.dispose();
    _search.dispose();
    _query.dispose();
    _pull.dispose();
    super.dispose();
  }

  bool get _searchOpen => _search.status == AnimationStatus.forward || _search.status == AnimationStatus.completed;

  void _openSearch({String? text}) {
    if (text != null) {
      _query.value = TextEditingValue(text: text, selection: TextSelection(baseOffset: 0, extentOffset: text.length));
    }
    if (_searchOpen) return;
    HapticFeedback.lightImpact();
    _search.forward();
  }

  void _closeSearch() {
    FocusManager.instance.primaryFocus?.unfocus();
    _search.reverse();
  }

  void _submit() {
    final q = _query.text.trim();
    if (q.isEmpty) return;
    _closeSearch();
    final c = context.read<AnalysisController>();
    c.setFilters(ResultFilters.none);
    c.search(q);
  }

  bool _onScroll(ScrollNotification n) {
    if (n.metrics.axis != Axis.vertical || n.depth != 0) return false;
    if (n is ScrollStartNotification) _pullTriggered = false;
    final over = math.max(0.0, n.metrics.minScrollExtent - n.metrics.pixels);
    _pull.value = over;
    if (n is ScrollUpdateNotification && n.dragDetails != null && over > _pullDistance && !_pullTriggered) {
      _pullTriggered = true;
      _openSearch();
    }
    if (n is ScrollEndNotification) _pull.value = 0;
    return false;
  }

  void _onBack(AnalysisController c) {
    if (_searchOpen) {
      _closeSearch();
    } else if (c.previewLine != null) {
      BoardFlight.close(context, c);
    } else if (c.showsResults) {
      c.closeResults();
    }
  }

  @override
  Widget build(BuildContext context) {
    final c = context.read<AnalysisController>();
    // Only what changes the layout; the widgets below watch the rest, so
    // engine progress does not rebuild the whole screen.
    final (previewing, results, scope) = context.select<AnalysisController, (bool, bool, SearchScope)>(
      (c) => (c.previewLine != null, c.showsResults, c.scope),
    );
    final canPop = !_searchOpen && !previewing && !results;
    return PopScope(
      canPop: canPop,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop) _onBack(c);
      },
      child: Scaffold(
        resizeToAvoidBottomInset: false,
        body: SafeArea(
          child: LayoutBuilder(
            builder: (context, box) {
              final wide = box.maxWidth > box.maxHeight * 1.1 && box.maxWidth >= 640;
              if (wide) {
                final size = math.min(box.maxHeight - 16, box.maxWidth * 0.55 - _BoardWithEval.chrome);
                return Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    _BoardWithEval(size: size, onPullDown: _openSearch),
                    const VerticalDivider(width: 1),
                    Expanded(
                      child: Column(
                        children: [
                          _searchSlot(),
                          _panelSlot(math.min(150, box.maxHeight * 0.3)),
                          const PreviewStrip(),
                          Expanded(child: _content(c, results, scope)),
                          const _BottomBar(),
                        ],
                      ),
                    ),
                  ],
                );
              }
              // Board as wide as the screen; what is left above it goes to
              // the position summary, the rest to the lines and the game.
              final size = math.min(box.maxWidth - _BoardWithEval.chrome, box.maxHeight - _BottomBar.height - 200);
              final panel = (box.maxHeight - size - _BottomBar.height - 210).clamp(0.0, 176.0);
              return Column(
                children: [
                  _searchSlot(),
                  _panelSlot(panel),
                  _BoardWithEval(size: size, onPullDown: _openSearch),
                  const PreviewStrip(),
                  Expanded(child: _content(c, results, scope)),
                  const _BottomBar(),
                ],
              );
            },
          ),
        ),
      ),
    );
  }

  /// The summary gives way to the search bar while it is open.
  Widget _panelSlot(double height) {
    if (height < 40) return const SizedBox(height: 4);
    final panel = InfoPanel(height: height, onPullDown: _openSearch);
    if (_search.isDismissed) return panel;
    return SizeTransition(
      sizeFactor: ReverseAnimation(_curve),
      alignment: Alignment.bottomCenter,
      child: FadeTransition(opacity: ReverseAnimation(_curve), child: panel),
    );
  }

  Widget _searchSlot() {
    if (_search.isDismissed) return const SizedBox.shrink();
    return SizeTransition(
      sizeFactor: _curve,
      alignment: Alignment.bottomCenter,
      child: FadeTransition(
        opacity: _curve,
        child: SearchHeader(controller: _query, onSubmit: _submit, onClose: _closeSearch),
      ),
    );
  }

  Widget _content(AnalysisController c, bool results, SearchScope scope) {
    return Stack(
      children: [
        Positioned(
          top: 10,
          left: 0,
          right: 0,
          child: ValueListenableBuilder<double>(
            valueListenable: _pull,
            builder: (context, v, _) => Opacity(
              opacity: (v / _pullDistance).clamp(0.0, 1.0),
              child: Icon(Icons.search, color: v > _pullDistance ? AppTheme.accent : Colors.white54),
            ),
          ),
        ),
        NotificationListener<ScrollNotification>(
          onNotification: _onScroll,
          child: CustomScrollView(
            key: const Key('content'),
            physics: const AlwaysScrollableScrollPhysics(parent: BouncingScrollPhysics()),
            slivers: [
              if (results) ResultsView(onEditQuery: () => _openSearch(text: c.query)),
              if (!results) const SliverToBoxAdapter(child: EngineLines()),
              if (!results || scope == SearchScope.game) const SliverToBoxAdapter(child: MoveTreeView()),
              const SliverToBoxAdapter(child: SizedBox(height: 24)),
            ],
          ),
        ),
      ],
    );
  }
}

class _BoardWithEval extends StatelessWidget {
  const _BoardWithEval({required this.size, required this.onPullDown});
  final double size;
  final VoidCallback onPullDown;

  /// Horizontal space besides the board: padding (4 + 4) + bar (18) + gap (4).
  static const double chrome = 30;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final score = c.previewLine?.score ?? (c.engineOn ? c.evaluation : null);
    return Padding(
      padding: const EdgeInsets.fromLTRB(4, 4, 4, 0),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          EvalBar(score: score, height: size, flipped: c.flipped, width: 18),
          const SizedBox(width: 4),
          SizedBox(key: BoardFlight.boardKey, width: size, height: size, child: BoardView(size: size, onPullDown: onPullDown)),
        ],
      ),
    );
  }
}

class _BottomBar extends StatelessWidget {
  const _BottomBar();

  static const double height = 64;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final line = c.previewLine;
    final preview = line != null;
    final canBack = preview ? c.previewPly > 0 : c.canBack;
    final canForward = preview ? c.previewPly < line.san.length : c.canForward;
    return Container(
      height: height,
      decoration: const BoxDecoration(border: Border(top: BorderSide(color: Colors.white10))),
      child: Row(
        children: [
          _BarButton(
            key: const Key('menu'),
            icon: Icons.menu,
            tooltip: 'Меню',
            onTap: () => _MenuSheet.show(context),
          ),
          _BarButton(
            key: const Key('engine-toggle'),
            icon: c.engineOn ? Icons.memory : Icons.memory_outlined,
            color: c.engineOn ? AppTheme.accent : Colors.white38,
            busy: c.engineOn && c.analysing,
            tooltip: c.engineOn ? 'Выключить движок' : 'Включить движок',
            onTap: () => c.setEngineOn(!c.engineOn),
            onLongPress: () => EngineSettingsSheet.show(context),
          ),
          const Spacer(),
          _BarButton(
            key: const Key('nav-back'),
            icon: Icons.chevron_left,
            size: 40,
            width: 84,
            tooltip: 'Назад',
            onTap: canBack ? () => preview ? c.previewStep(-1) : c.back() : null,
            onLongPress: canBack ? () => preview ? c.previewGoTo(0) : c.toStart() : null,
          ),
          _BarButton(
            key: const Key('nav-forward'),
            icon: Icons.chevron_right,
            size: 40,
            width: 84,
            tooltip: 'Вперёд',
            onTap: canForward ? () => preview ? c.previewStep(1) : c.forward() : null,
            onLongPress: canForward ? () => preview ? c.previewGoTo(line.san.length) : c.toEnd() : null,
          ),
          const SizedBox(width: 4),
        ],
      ),
    );
  }
}

class _BarButton extends StatelessWidget {
  const _BarButton({
    super.key,
    required this.icon,
    required this.tooltip,
    required this.onTap,
    this.onLongPress,
    this.color,
    this.size = 30,
    this.width = 64,
    this.busy = false,
  });

  final IconData icon;
  final String tooltip;
  final VoidCallback? onTap;
  final VoidCallback? onLongPress;
  final Color? color;
  final double size;
  final double width;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final enabled = onTap != null;
    return Tooltip(
      message: tooltip,
      child: InkResponse(
        onTap: onTap,
        onLongPress: onLongPress,
        radius: 30,
        child: SizedBox(
          width: width,
          height: _BottomBar.height,
          child: Stack(
            alignment: Alignment.center,
            children: [
              Icon(icon, size: size, color: enabled ? (color ?? Colors.white70) : Colors.white24),
              if (busy)
                const SizedBox(width: 44, height: 44, child: CircularProgressIndicator(strokeWidth: 1.5)),
            ],
          ),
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
      showDragHandle: true,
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
