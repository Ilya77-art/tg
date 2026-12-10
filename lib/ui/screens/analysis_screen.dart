import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../state/analysis_controller.dart';
import '../widgets/board_view.dart';
import '../widgets/engine_panel.dart';
import '../widgets/eval_bar.dart';
import '../widgets/move_list_bar.dart';
import '../widgets/position_input_sheet.dart';
import '../widgets/preview_bar.dart';
import '../widgets/search_panel.dart';
import 'settings_screen.dart';

/// Main screen: board + eval bar, navigation/preview, and two tabs —
/// semantic scenario search and the engine window. On wide screens
/// (tablets, landscape) the board and the panels sit side by side.
class AnalysisScreen extends StatelessWidget {
  const AnalysisScreen({super.key});

  @override
  Widget build(BuildContext context) {
    return DefaultTabController(
      length: 2,
      child: Scaffold(
        appBar: AppBar(
          title: const Text('ChessLens', style: TextStyle(fontWeight: FontWeight.w800)),
          actions: [
            IconButton(
              tooltip: 'Позиция: FEN / PGN',
              icon: const Icon(Icons.edit_note),
              onPressed: () => PositionInputSheet.show(context),
            ),
            IconButton(
              tooltip: 'Перевернуть доску',
              icon: const Icon(Icons.swap_vert),
              onPressed: context.read<AnalysisController>().flip,
            ),
            IconButton(
              tooltip: 'Настройки',
              icon: const Icon(Icons.tune),
              onPressed: () => Navigator.of(context).push(
                MaterialPageRoute<void>(builder: (_) => const SettingsScreen()),
              ),
            ),
          ],
        ),
        body: SafeArea(
          child: LayoutBuilder(
            builder: (context, constraints) {
              final wide = constraints.maxWidth > constraints.maxHeight * 1.1 && constraints.maxWidth >= 640;
              if (wide) {
                final boardSize = math.min(constraints.maxHeight - 120, constraints.maxWidth * 0.55);
                return Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    SizedBox(
                      width: boardSize + _BoardWithEval.chrome,
                      child: Column(
                        children: [
                          _BoardWithEval(size: boardSize),
                          const _NavOrPreview(),
                        ],
                      ),
                    ),
                    const VerticalDivider(width: 1),
                    const Expanded(child: _Panels()),
                  ],
                );
              }
              final boardSize = math.min(constraints.maxWidth - _BoardWithEval.chrome, constraints.maxHeight * 0.55);
              return Column(
                children: [
                  _BoardWithEval(size: boardSize),
                  const _NavOrPreview(),
                  const Divider(),
                  const Expanded(child: _Panels()),
                ],
              );
            },
          ),
        ),
      ),
    );
  }
}

class _BoardWithEval extends StatelessWidget {
  const _BoardWithEval({required this.size});
  final double size;

  /// Horizontal space taken by everything except the board itself:
  /// padding (6 + 6) + eval bar (16) + gap (6).
  static const double chrome = 34;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final score = c.previewLine?.score ?? c.evaluation;
    return Padding(
      padding: const EdgeInsets.fromLTRB(6, 6, 6, 2),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          EvalBar(score: score, height: size, flipped: c.flipped),
          const SizedBox(width: 6),
          SizedBox(width: size, height: size, child: BoardView(size: size)),
        ],
      ),
    );
  }
}

class _NavOrPreview extends StatelessWidget {
  const _NavOrPreview();

  @override
  Widget build(BuildContext context) {
    final previewing = context.select<AnalysisController, bool>((c) => c.previewLine != null);
    return AnimatedSwitcher(
      duration: const Duration(milliseconds: 200),
      child: previewing ? const PreviewBar() : const MoveListBar(),
    );
  }
}

class _Panels extends StatelessWidget {
  const _Panels();

  @override
  Widget build(BuildContext context) {
    final busy = context.select<AnalysisController, bool>((c) => c.analysing);
    return Column(
      children: [
        TabBar(
          tabs: [
            const Tab(height: 40, icon: null, text: 'Поиск сценария'),
            Tab(
              height: 40,
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Text('Движок'),
                  if (busy) ...[
                    const SizedBox(width: 6),
                    const SizedBox(width: 10, height: 10, child: CircularProgressIndicator(strokeWidth: 1.5)),
                  ],
                ],
              ),
            ),
          ],
        ),
        const Expanded(
          child: TabBarView(
            children: [SearchPanel(), EnginePanel()],
          ),
        ),
      ],
    );
  }
}
