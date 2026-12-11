import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../core/engine/engine_models.dart';
import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'engine_settings_sheet.dart';

/// Stockfish lines of the current position, one row each: evaluation,
/// win/draw/loss chances and moves. Tap a line to step through it on the
/// board.
///
/// Rows do not jump around while the engine deepens: the order changes at
/// most once every [reorderEvery], and rows slide to their new places. A
/// long press freezes the lines so they can be read; a tap on the pause
/// mark (or another long press) lets them move again.
class EngineLines extends StatefulWidget {
  const EngineLines({super.key});

  static const rowHeight = 54.0;
  static const reorderEvery = Duration(milliseconds: 1200);

  @override
  State<EngineLines> createState() => _EngineLinesState();
}

class _EngineLinesState extends State<EngineLines> {
  /// First moves in display order.
  List<String> _order = const [];
  DateTime _lastReorder = DateTime.fromMillisecondsSinceEpoch(0);
  String? _fen;
  List<ValidatedLine>? _frozen;
  Timer? _settle;

  @override
  void dispose() {
    _settle?.cancel();
    super.dispose();
  }

  List<ValidatedLine> _arrange(List<ValidatedLine> lines, String fen) {
    final byMove = {for (final l in lines) l.uci.first: l};
    final now = DateTime.now();
    if (fen != _fen) {
      // A new position: no history to keep.
      _fen = fen;
      _frozen = null;
      _order = [for (final l in lines) l.uci.first];
      _lastReorder = now;
    } else {
      // Keep known moves where they are; a new move takes the place of one
      // that dropped out, extra ones go to the end.
      final kept = [for (final m in _order) if (byMove.containsKey(m)) m];
      final fresh = [for (final l in lines) if (!kept.contains(l.uci.first)) l.uci.first];
      final next = <String>[];
      var f = 0;
      for (final m in _order) {
        if (byMove.containsKey(m)) {
          next.add(m);
        } else if (f < fresh.length) {
          next.add(fresh[f++]);
        }
      }
      next.addAll(fresh.skip(f));
      _order = next;
      final engineOrder = [for (final l in lines) l.uci.first];
      final differs = _order.join() != engineOrder.join();
      final since = now.difference(_lastReorder);
      if (differs && since >= EngineLines.reorderEvery) {
        _order = engineOrder;
        _lastReorder = now;
      } else if (differs) {
        // Make sure the final order shows even if no more updates come.
        _settle?.cancel();
        _settle = Timer(EngineLines.reorderEvery - since, () {
          if (mounted) setState(() {});
        });
      }
    }
    return [for (final m in _order) ?byMove[m]];
  }

  void _toggleFreeze(List<ValidatedLine> shown) {
    HapticFeedback.selectionClick();
    setState(() => _frozen = _frozen == null ? shown : null);
  }

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    if (!c.engineOn) return const SizedBox.shrink();
    final cfg = context.watch<AppSettings>().engineConfig;
    final live = _arrange(c.engineLines, c.fen);
    if (_frozen != null && (_frozen!.isEmpty || _frozen!.first.startFen != c.fen)) _frozen = null;
    final lines = _frozen ?? live;
    final p = c.progress;
    final t = Theme.of(context).textTheme;
    final cloud = c.cloudDepth;
    final status = cloud != null
        ? 'облако lichess · глубина $cloud'
        : [
            c.engine.engineName ?? 'Stockfish',
            'MultiPV ${cfg.multiPv}',
            if (p != null)
              'd${p.depth}${cfg.depth != null ? '/${cfg.depth}' : ''}'
            else if (lines.isNotEmpty)
              'd${lines.first.depth}',
            if (p?.nps != null) '${(p!.nps! / 1000).round()} kN/s',
          ].join(' · ');

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (c.engineError != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 8, 14, 0),
            child: Text(c.engineError!, style: t.bodyMedium?.copyWith(color: AppTheme.bad)),
          ),
        GestureDetector(
          onLongPress: lines.isEmpty ? null : () => _toggleFreeze(lines),
          child: SizedBox(
            height: lines.length * EngineLines.rowHeight,
            child: Stack(
              children: [
                for (var i = 0; i < lines.length; i++)
                  AnimatedPositioned(
                    key: ValueKey(lines[i].uci.first),
                    duration: const Duration(milliseconds: 320),
                    curve: Curves.easeOutCubic,
                    top: i * EngineLines.rowHeight,
                    left: 0,
                    right: 0,
                    height: EngineLines.rowHeight,
                    child: _LineRow(
                      line: lines[i],
                      selected: c.previewLine?.uci.first == lines[i].uci.first && c.previewLine?.startFen == c.fen,
                      onTap: () => c.openPreviewOf(lines[i]),
                    ),
                  ),
              ],
            ),
          ),
        ),
        if (lines.isEmpty && c.analysing)
          const Padding(
            padding: EdgeInsets.symmetric(horizontal: 14, vertical: 12),
            child: LinearProgressIndicator(minHeight: 3),
          ),
        Row(
          children: [
            const SizedBox(width: 14),
            if (_frozen != null)
              Padding(
                padding: const EdgeInsets.only(right: 8),
                child: ActionChip(
                  key: const Key('lines-frozen'),
                  avatar: const Icon(Icons.pause, size: 18),
                  label: const Text('Заморожено'),
                  visualDensity: VisualDensity.compact,
                  onPressed: () => _toggleFreeze(lines),
                ),
              )
            else if (c.analysing)
              const Padding(
                padding: EdgeInsets.only(right: 8),
                child: SizedBox(width: 12, height: 12, child: CircularProgressIndicator(strokeWidth: 1.6)),
              ),
            Expanded(
              child: Text(
                status,
                style: t.bodySmall?.copyWith(color: cloud != null ? AppTheme.info : Colors.white54),
                overflow: TextOverflow.ellipsis,
              ),
            ),
            IconButton(
              key: const Key('engine-settings'),
              tooltip: 'Настройки Stockfish',
              iconSize: 24,
              color: Colors.white60,
              icon: const Icon(Icons.tune),
              onPressed: () => EngineSettingsSheet.show(context),
            ),
          ],
        ),
      ],
    );
  }
}

class _LineRow extends StatelessWidget {
  const _LineRow({required this.line, required this.selected, required this.onTap});

  final ValidatedLine line;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      key: Key('line-${line.lineId}'),
      onTap: onTap,
      child: Container(
        color: selected ? AppTheme.accent.withValues(alpha: 0.10) : null,
        padding: const EdgeInsets.fromLTRB(12, 4, 8, 4),
        child: Row(
          children: [
            // Scales down rather than overflow with very large text.
            FittedBox(
              fit: BoxFit.scaleDown,
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  EvalBadge(score: line.score),
                  if (line.wdl != null) ...[
                    const SizedBox(height: 3),
                    WdlBar(wdl: line.wdl!, width: 62, height: 4),
                  ],
                ],
              ),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: Text(
                line.formatted(maxPlies: 14),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: AppTheme.notation,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Evaluation in a white/black/grey box, like an engine window.
class EvalBadge extends StatelessWidget {
  const EvalBadge({super.key, required this.score, this.width = 62});

  final EngineScore score;
  final double width;

  @override
  Widget build(BuildContext context) {
    final cp = score.sortValue;
    final bg = cp > 30 ? const Color(0xFFE8E6E1) : (cp < -30 ? const Color(0xFF15171B) : const Color(0xFF5B616B));
    return Container(
      width: width,
      padding: const EdgeInsets.symmetric(vertical: 3),
      alignment: Alignment.center,
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(6),
        border: Border.all(color: Colors.white12),
      ),
      child: Text(
        score.format(),
        style: TextStyle(
          fontWeight: FontWeight.w700,
          fontSize: 16.5,
          fontFeatures: const [FontFeature.tabularFigures()],
          color: cp > 30 ? Colors.black : Colors.white,
        ),
      ),
    );
  }
}

/// Win / draw / loss chances as a three-part bar (White, draw, Black).
class WdlBar extends StatelessWidget {
  const WdlBar({super.key, required this.wdl, this.width = 120, this.height = 6});

  final Wdl wdl;
  final double width;
  final double height;

  @override
  Widget build(BuildContext context) {
    final (w, d, l) = wdl.percent;
    return ClipRRect(
      borderRadius: BorderRadius.circular(height / 2),
      child: SizedBox(
        width: width,
        height: height,
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (w > 0) Expanded(flex: w, child: const ColoredBox(color: Color(0xFFE8E6E1))),
            if (d > 0) Expanded(flex: d, child: const ColoredBox(color: Color(0xFF7A808A))),
            if (l > 0) Expanded(flex: l, child: const ColoredBox(color: Color(0xFF15171B))),
          ],
        ),
      ),
    );
  }
}
