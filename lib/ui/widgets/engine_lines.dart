import 'dart:async';

import 'package:dartchess/dartchess.dart' show Move;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../core/engine/engine_models.dart';
import '../../core/neural/maia.dart';
import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../screens/search_screen.dart';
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

  static const rowHeight = 70.0;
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
      final kept = [
        for (final m in _order)
          if (byMove.containsKey(m)) m,
      ];
      final fresh = [
        for (final l in lines)
          if (!kept.contains(l.uci.first)) l.uci.first,
      ];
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
    final cfg = context.watch<AppSettings>().engineConfig;
    final on = c.engineOn;
    final live = on ? _arrange(c.engineLines, c.fen) : const <ValidatedLine>[];
    if (_frozen != null && (_frozen!.isEmpty || _frozen!.first.startFen != c.fen)) _frozen = null;
    final lines = on ? (_frozen ?? live) : const <ValidatedLine>[];
    final p = c.progress;
    final cloud = c.cloudDepth;
    final count = lines.length;
    final status = !on
        ? 'Движок выключен'
        : [
            if (count > 0) '$count ${_lines(count)}' else if (c.analysing) 'Stockfish считает' else 'Нет линий',
            if (cloud != null)
              'облако, глубина $cloud'
            else if (p != null)
              'глубина ${p.depth}${cfg.depth != null && p.depth < cfg.depth! ? '/${cfg.depth}' : ''}'
            else if (lines.isNotEmpty)
              'глубина ${lines.first.depth}',
          ].join(' · ');
    final best = lines.isEmpty ? null : lines.first.score;
    final white = c.fen.split(' ')[1] == 'w';

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 6, 6, 4),
          child: Row(
            children: [
              if (on && c.analysing && _frozen == null)
                const Padding(
                  padding: EdgeInsets.only(right: 10),
                  child: SizedBox(width: 14, height: 14, child: CircularProgressIndicator(strokeWidth: 2)),
                ),
              if (on && c.linesFromCache && _frozen == null)
                const Padding(
                  padding: EdgeInsets.only(right: 6),
                  child: Tooltip(
                    message: 'Из кэша позиций: эту позицию Stockfish уже считал',
                    child: Icon(Icons.history, key: Key('lines-cached'), size: 18, color: AppTheme.muted),
                  ),
                ),
              Expanded(
                child: Text(
                  status,
                  key: const Key('lines-status'),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: AppTheme.body(15, color: AppTheme.muted, weight: FontWeight.w700),
                ),
              ),
              if (on)
                IconButton(
                  key: Key(_frozen != null ? 'lines-frozen' : 'lines-lock'),
                  visualDensity: VisualDensity.compact,
                  tooltip: _frozen != null ? 'Разморозить линии' : 'Заморозить порядок линий',
                  onPressed: lines.isEmpty ? null : () => _toggleFreeze(lines),
                  icon: Icon(
                    _frozen != null ? Icons.lock : Icons.lock_open_outlined,
                    color: _frozen != null ? AppTheme.blue : AppTheme.ink,
                  ),
                ),
              if (on)
                IconButton(
                  key: const Key('compare-plans'),
                  visualDensity: VisualDensity.compact,
                  tooltip: 'Сравнить планы',
                  onPressed: lines.isEmpty
                      ? null
                      : () {
                          c.comparePlans();
                          SearchScreen.open(context);
                        },
                  icon: const Icon(Icons.account_tree_outlined),
                ),
              if (on)
                IconButton(
                  key: const Key('hunt-novelty'),
                  visualDensity: VisualDensity.compact,
                  tooltip: 'Найти новинку',
                  onPressed: lines.isEmpty
                      ? null
                      : () {
                          c.huntNovelty();
                          SearchScreen.open(context);
                        },
                  icon: const Icon(Icons.lightbulb_outline),
                ),
              IconButton(
                key: const Key('engine-toggle'),
                visualDensity: VisualDensity.compact,
                tooltip: on ? 'Выключить движок' : 'Включить движок',
                onPressed: () => c.setEngineOn(!on),
                icon: Icon(Icons.power_settings_new, color: on ? AppTheme.blue : AppTheme.faint),
              ),
              IconButton(
                key: const Key('engine-settings'),
                visualDensity: VisualDensity.compact,
                tooltip: 'Настройки Stockfish',
                icon: const Icon(Icons.tune),
                onPressed: () => EngineSettingsSheet.show(context),
              ),
            ],
          ),
        ),
        if (c.whyNotOffer case final offer?)
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
            child: Align(
              alignment: Alignment.centerLeft,
              child: ActionChip(
                key: const Key('why-not-offer'),
                avatar: const Icon(Icons.help_outline, size: 20, color: AppTheme.red),
                label: Text(
                  'Почему ${SanFormatter.moveLabel(offer.node.parent!.fen, 0)} ${offer.node.san} плохо? '
                  '−${AppTheme.pawns(offer.lossCp)}',
                ),
                onPressed: () {
                  c.whyNotNode(offer.node);
                  SearchScreen.open(context);
                },
              ),
            ),
          ),
        if (c.engineError != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 6),
            child: Text(
              c.engineError!,
              style: AppTheme.body(15, color: AppTheme.red, weight: FontWeight.w600),
            ),
          ),
        if (lines.isNotEmpty)
          GestureDetector(
            onLongPress: () => _toggleFreeze(lines),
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
                        best: i == 0,
                        lossCp: best == null ? 0 : (white ? 1 : -1) * (best.sortValue - lines[i].score.sortValue),
                        selected: c.previewLine?.uci.first == lines[i].uci.first && c.previewLine?.startFen == c.fen,
                        onTap: () => c.openPreviewOf(lines[i]),
                      ),
                    ),
                ],
              ),
            ),
          )
        else if (on && c.analysing)
          const Padding(
            padding: EdgeInsets.symmetric(horizontal: 16, vertical: 12),
            child: LinearProgressIndicator(minHeight: 4),
          ),
        if (c.humanMoves case final human?) HumanMovesRow(human: human, onPlay: (uci) => c.playMove(Move.parse(uci)!)),
      ],
    );
  }

  static String _lines(int n) {
    final m10 = n % 10, m100 = n % 100;
    if (m10 == 1 && m100 != 11) return 'линия';
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return 'линии';
    return 'линий';
  }
}

class _LineRow extends StatelessWidget {
  const _LineRow({
    required this.line,
    required this.best,
    required this.lossCp,
    required this.selected,
    required this.onTap,
  });

  final ValidatedLine line;
  final bool best;
  final int lossCp;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
      child: Material(
        color: AppTheme.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(18),
          side: selected ? const BorderSide(color: AppTheme.blue, width: 2.5) : BorderSide.none,
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          key: Key('line-${line.lineId}'),
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(8, 7, 12, 7),
            child: Row(
              children: [
                EvalBadge(
                  score: line.score,
                  kind: best ? BadgeKind.best : (lossCp <= 120 ? BadgeKind.close : BadgeKind.worse),
                ),
                const SizedBox(width: 14),
                Expanded(
                  child: Text(
                    line.formatted(maxPlies: 12),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: AppTheme.notation.copyWith(fontSize: 19),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

enum BadgeKind { best, close, worse }

/// Evaluation pill: blue for the best line, peach for a close second,
/// grey for worse moves.
class EvalBadge extends StatelessWidget {
  const EvalBadge({super.key, required this.score, this.kind = BadgeKind.best, this.width = 84});

  final EngineScore score;
  final BadgeKind kind;
  final double width;

  @override
  Widget build(BuildContext context) {
    final (bg, fg) = switch (kind) {
      BadgeKind.best => (AppTheme.blue, Colors.white),
      BadgeKind.close => (AppTheme.peach, AppTheme.ink),
      BadgeKind.worse => (AppTheme.grey, AppTheme.ink),
    };
    return Container(
      width: width,
      height: double.infinity,
      alignment: Alignment.center,
      padding: const EdgeInsets.symmetric(horizontal: 6),
      decoration: BoxDecoration(color: bg, borderRadius: BorderRadius.circular(12)),
      child: FittedBox(
        fit: BoxFit.scaleDown,
        child: Text(AppTheme.eval(score), style: AppTheme.big(17, color: fg)),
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
            if (w > 0)
              Expanded(
                flex: w,
                child: const ColoredBox(color: Color(0xFFFFFFFF)),
              ),
            if (d > 0)
              Expanded(
                flex: d,
                child: const ColoredBox(color: AppTheme.grey),
              ),
            if (l > 0)
              Expanded(
                flex: l,
                child: const ColoredBox(color: AppTheme.ink),
              ),
          ],
        ),
      ),
    );
  }
}

/// «Люди ~1500: e4 66 % · d4 21 % · e3 3 %» — what the Maia network says
/// people of the chosen rating play here. A tap plays the move.
class HumanMovesRow extends StatelessWidget {
  const HumanMovesRow({super.key, required this.human, required this.onPlay, this.count = 3});

  final HumanMoves human;
  final void Function(String uci) onPlay;
  final int count;

  @override
  Widget build(BuildContext context) {
    final shown = human.moves.take(count).toList();
    return Padding(
      key: const Key('human-moves'),
      padding: const EdgeInsets.fromLTRB(16, 6, 16, 8),
      child: Wrap(
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 8,
        runSpacing: 6,
        children: [
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.people_alt_outlined, size: 20, color: AppTheme.muted),
              const SizedBox(width: 6),
              Text(
                'Люди ~${human.level.rating}:',
                style: AppTheme.body(15, color: AppTheme.muted, weight: FontWeight.w700),
              ),
            ],
          ),
          for (final (i, m) in shown.indexed)
            InkWell(
              key: Key('human-move-$i'),
              borderRadius: BorderRadius.circular(8),
              onTap: () => onPlay(m.$1),
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                decoration: BoxDecoration(
                  color: i == 0 ? AppTheme.peach : AppTheme.grey,
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Text('${m.$2} ${humanPercent(m.$3)}', style: AppTheme.body(15, weight: FontWeight.w700)),
              ),
            ),
        ],
      ),
    );
  }
}
