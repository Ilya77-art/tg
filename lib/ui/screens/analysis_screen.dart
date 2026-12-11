import 'dart:math' as math;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/matching/result_filters.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/board_view.dart';
import '../widgets/engine_lines.dart';
import '../widgets/engine_settings_sheet.dart';
import '../widgets/eval_bar.dart';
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

  @override
  void initState() {
    super.initState();
    _search.addStatusListener((_) => setState(() {}));
  }

  @override
  void dispose() {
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
      c.closePreview();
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
                final size = math.min(box.maxHeight - 32, box.maxWidth * 0.55 - _BoardWithEval.chrome);
                return Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Column(
                      children: [
                        _BoardWithEval(size: size, onPullDown: _openSearch),
                        const _OpeningLine(),
                      ],
                    ),
                    const VerticalDivider(width: 1),
                    Expanded(
                      child: Column(
                        children: [
                          _searchSlot(),
                          const PreviewStrip(),
                          Expanded(child: _content(c, results, scope)),
                          _BottomBar(onSearch: _openSearch),
                        ],
                      ),
                    ),
                  ],
                );
              }
              final size = math.min(box.maxWidth - _BoardWithEval.chrome, box.maxHeight - _BottomBar.height - 150);
              return Column(
                children: [
                  _searchSlot(),
                  _BoardWithEval(size: size, onPullDown: _openSearch),
                  const _OpeningLine(),
                  const PreviewStrip(),
                  Expanded(child: _content(c, results, scope)),
                  _BottomBar(onSearch: _openSearch),
                ],
              );
            },
          ),
        ),
      ),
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

  /// Horizontal space besides the board: padding (4 + 4) + bar (14) + gap (4).
  static const double chrome = 26;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final score = c.previewLine?.score ?? (c.engineOn ? c.evaluation : null);
    return Padding(
      padding: const EdgeInsets.fromLTRB(4, 4, 4, 0),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          EvalBar(score: score, height: size, flipped: c.flipped, width: 14),
          const SizedBox(width: 4),
          SizedBox(width: size, height: size, child: BoardView(size: size, onPullDown: onPullDown)),
        ],
      ),
    );
  }
}

class _OpeningLine extends StatelessWidget {
  const _OpeningLine();

  @override
  Widget build(BuildContext context) {
    final o = context.select<AnalysisController, ({String eco, String name})?>((c) {
      final o = c.opening;
      return o == null ? null : (eco: o.eco, name: o.name);
    });
    if (o == null) return const SizedBox(height: 4);
    return Padding(
      key: const Key('opening'),
      padding: const EdgeInsets.fromLTRB(12, 3, 12, 2),
      child: Row(
        children: [
          Text(o.eco, style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: AppTheme.accent)),
          const SizedBox(width: 6),
          Expanded(
            child: Text(
              o.name,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 12, color: Colors.white70),
            ),
          ),
        ],
      ),
    );
  }
}

class _BottomBar extends StatelessWidget {
  const _BottomBar({required this.onSearch});
  final VoidCallback onSearch;

  static const double height = 48;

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
          _BarButton(key: const Key('open-search'), icon: Icons.search, tooltip: 'Поиск', onTap: onSearch),
          const Spacer(),
          _BarButton(
            key: const Key('nav-back'),
            icon: Icons.chevron_left,
            size: 30,
            tooltip: 'Назад',
            onTap: canBack ? () => preview ? c.previewStep(-1) : c.back() : null,
            onLongPress: canBack ? () => preview ? c.previewGoTo(0) : c.toStart() : null,
          ),
          _BarButton(
            key: const Key('nav-forward'),
            icon: Icons.chevron_right,
            size: 30,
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
    this.size = 24,
    this.busy = false,
  });

  final IconData icon;
  final String tooltip;
  final VoidCallback? onTap;
  final VoidCallback? onLongPress;
  final Color? color;
  final double size;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final enabled = onTap != null;
    return Tooltip(
      message: tooltip,
      child: InkResponse(
        onTap: onTap,
        onLongPress: onLongPress,
        radius: 24,
        child: SizedBox(
          width: 52,
          height: _BottomBar.height,
          child: Stack(
            alignment: Alignment.center,
            children: [
              Icon(icon, size: size, color: enabled ? (color ?? Colors.white70) : Colors.white24),
              if (busy)
                const SizedBox(width: 34, height: 34, child: CircularProgressIndicator(strokeWidth: 1.2)),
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
