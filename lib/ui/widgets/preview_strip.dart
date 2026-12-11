import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../screens/search_screen.dart';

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
      margin: const EdgeInsets.fromLTRB(12, 6, 12, 0),
      padding: const EdgeInsets.fromLTRB(2, 2, 2, 2),
      decoration: BoxDecoration(
        color: AppTheme.surface,
        borderRadius: BorderRadius.circular(14),
        border: const Border.fromBorderSide(BorderSide(color: AppTheme.blue, width: 1.5)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          SizedBox(
            height: 32,
            child: _Moves(line: line, ply: c.previewPly, onTap: c.previewGoTo),
          ),
          Row(
            children: [
              if (c.showsResults)
                Expanded(
                  child: Align(
                    alignment: Alignment.centerLeft,
                    child: TextButton.icon(
                      key: const Key('back-to-results'),
                      onPressed: () => SearchScreen.open(context),
                      style: TextButton.styleFrom(
                        visualDensity: VisualDensity.compact,
                        textStyle: AppTheme.body(13.5, weight: FontWeight.w700),
                      ),
                      icon: const Icon(Icons.arrow_back, size: 18),
                      label: const Text('К результатам', maxLines: 1, overflow: TextOverflow.ellipsis),
                    ),
                  ),
                )
              else
                const Spacer(),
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
                          child: SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2)),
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
              _Icon(key: const Key('close-preview'), tooltip: 'Закрыть', icon: Icons.close, onPressed: c.closePreview),
            ],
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
    icon: Icon(icon, size: 22),
    onPressed: onPressed,
    constraints: const BoxConstraints(minWidth: 38, minHeight: 36),
    padding: EdgeInsets.zero,
    style: IconButton.styleFrom(tapTargetSize: MaterialTapTargetSize.shrinkWrap),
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
  final _scroll = ScrollController();

  @override
  void initState() {
    super.initState();
    // A card opens the line at its end: show the last moves.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !_scroll.hasClients || widget.ply < widget.line.san.length) return;
      _scroll.jumpTo(_scroll.position.maxScrollExtent);
    });
  }

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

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
      controller: _scroll,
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
            alignment: Alignment.center,
            margin: const EdgeInsets.symmetric(vertical: 3),
            padding: EdgeInsets.symmetric(horizontal: current ? 7 : 3),
            decoration: BoxDecoration(color: current ? AppTheme.blue : null, borderRadius: BorderRadius.circular(8)),
            child: Text(
              showNo ? '$label ${line.san[i]}' : line.san[i],
              style: AppTheme.notation.copyWith(
                fontSize: 15,
                color: current ? Colors.white : (i < widget.ply ? AppTheme.ink : AppTheme.faint),
                fontWeight: current ? FontWeight.w800 : FontWeight.w600,
              ),
            ),
          ),
        );
      },
    );
  }
}
