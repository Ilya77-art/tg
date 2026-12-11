import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'board_flight.dart';

/// The previewed line under the board: its moves (tap to jump) and
/// actions — play, continue with Stockfish, add to the game, the whole
/// master game, close.
class PreviewStrip extends StatelessWidget {
  const PreviewStrip({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final line = c.previewLine;
    if (line == null) return const SizedBox.shrink();
    final id = c.previewLineId;
    final extending = id != null && c.isExtending(id);
    final masterGame = id != null && c.fragmentFor(id) != null;
    return Container(
      key: const Key('preview-strip'),
      height: 40,
      color: AppTheme.accent.withValues(alpha: 0.08),
      child: Row(
        children: [
          Expanded(child: _Moves(line: line, ply: c.previewPly, onTap: c.previewGoTo)),
          _Icon(
            key: const Key('preview-play'),
            tooltip: c.autoplaying ? 'Пауза' : 'Проиграть',
            icon: c.autoplaying ? Icons.pause : Icons.play_arrow,
            onPressed: c.toggleAutoplay,
          ),
          if (id != null)
            extending
                ? const SizedBox(
                    width: 36,
                    child: Center(
                      child: SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2)),
                    ),
                  )
                : _Icon(
                    key: const Key('extend-line'),
                    tooltip: 'Досчитать',
                    icon: Icons.fast_forward,
                    onPressed: () => c.extendLine(id),
                  ),
          if (masterGame)
            _Icon(
              key: const Key('apply-game'),
              tooltip: 'Вся партия в дерево',
              icon: Icons.history_edu,
              onPressed: () => c.applyMasterGame(id),
            ),
          _Icon(
            key: const Key('apply-preview'),
            tooltip: 'В партию',
            icon: Icons.playlist_add,
            onPressed: line.startFen == c.fen ? c.applyPreview : null,
          ),
          _Icon(
            key: const Key('close-preview'),
            tooltip: 'Закрыть',
            icon: Icons.close,
            onPressed: () => BoardFlight.close(context, c),
          ),
        ],
      ),
    );
  }
}

class _Icon extends StatelessWidget {
  const _Icon({super.key, required this.tooltip, required this.icon, required this.onPressed});
  final String tooltip;
  final IconData icon;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) => IconButton(
        tooltip: tooltip,
        icon: Icon(icon, size: 20),
        onPressed: onPressed,
        visualDensity: VisualDensity.compact,
        constraints: const BoxConstraints(minWidth: 36, minHeight: 36),
        padding: EdgeInsets.zero,
      );
}

class _Moves extends StatefulWidget {
  const _Moves({required this.line, required this.ply, required this.onTap});
  final ValidatedLine line;
  final int ply;
  final ValueChanged<int> onTap;

  @override
  State<_Moves> createState() => _MovesState();
}

class _MovesState extends State<_Moves> {
  final _keys = <int, GlobalKey>{};

  @override
  void didUpdateWidget(_Moves old) {
    super.didUpdateWidget(old);
    if (old.ply != widget.ply && widget.ply > 0) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        final ctx = _keys[widget.ply - 1]?.currentContext;
        if (ctx != null && mounted) {
          Scrollable.ensureVisible(ctx, alignment: 0.5, duration: const Duration(milliseconds: 150));
        }
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final line = widget.line;
    return ListView.builder(
      scrollDirection: Axis.horizontal,
      padding: const EdgeInsets.symmetric(horizontal: 6),
      itemCount: line.san.length,
      itemBuilder: (context, i) {
        final label = SanFormatter.moveLabel(line.startFen, i);
        final showNo = !label.endsWith('...') || i == 0;
        final current = i == widget.ply - 1;
        return InkWell(
          key: _keys.putIfAbsent(i, GlobalKey.new),
          onTap: () => widget.onTap(i + 1),
          borderRadius: BorderRadius.circular(6),
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 4),
            alignment: Alignment.center,
            decoration: BoxDecoration(
              color: current ? AppTheme.accent.withValues(alpha: 0.3) : null,
              borderRadius: BorderRadius.circular(6),
            ),
            child: Text(
              showNo ? '$label ${line.san[i]}' : line.san[i],
              style: AppTheme.notation.copyWith(
                fontSize: 16.5,
                color: i < widget.ply ? Colors.white : Colors.white54,
                fontWeight: current ? FontWeight.w700 : FontWeight.w400,
              ),
            ),
          ),
        );
      },
    );
  }
}
